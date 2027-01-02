package com.dpjha.cloneout.cloud.drive

import com.dpjha.cloneout.cloud.CloudAccount
import com.dpjha.cloneout.cloud.CloudException
import com.dpjha.cloneout.cloud.CloudFile
import com.dpjha.cloneout.cloud.CloudResult
import com.dpjha.cloneout.cloud.ScanProgress
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import com.dpjha.cloneout.data.kindOfExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Hands out access tokens; the Drive calls don't care where they come from. */
interface TokenSource {
    /** Throws [CloudException.NeedsSignIn] when the user has to agree (again). */
    suspend fun token(): String
    /** Google turned this one down: don't hand it out again. */
    suspend fun reject(token: String)
}

/** The few Google Drive v3 calls the app makes. Content is never downloaded: Drive's own checksums are compared. */
class DriveApi(
    private val http: OkHttpClient,
    private val tokens: TokenSource,
    private val base: HttpUrl = "https://www.googleapis.com/drive/v3/".toHttpUrl(),
    private val backoffMs: Long = 1_000
) {
    suspend fun account(): CloudAccount {
        val o = call("about", mapOf("fields" to "user(emailAddress),storageQuota"))
        val q = o.optJSONObject("storageQuota") ?: JSONObject()
        return CloudAccount(
            email = o.optJSONObject("user")?.optString("emailAddress").orEmpty(),
            used = q.optLong("usage"),
            total = if (q.has("limit")) q.optLong("limit") else null,
            trashed = q.optLong("usageInDriveTrash")
        )
    }

    /**
     * Every file the user owns outside the trash. With [saved], what was listed for [account] before is kept there:
     * an interrupted listing goes on where it stopped, and a finished one only needs Drive's list of changes.
     * [fresh] lists everything again.
     */
    suspend fun listFiles(saved: File? = null, account: String = "", fresh: Boolean = false, onProgress: ScanProgress): List<CloudFile> {
        val before = if (fresh || saved == null) null else withContext(Dispatchers.IO) { DriveListing.read(saved, account) }
        if (before != null) {
            try {
                return bringUpToDate(before, saved, onProgress)
            } catch (e: StartOver) {
                // Changes can't tell the whole story this time.
            } catch (e: CloudException.Refused) {
                if (e.code !in EXPIRED) throw e // Drive doesn't know the saved place any more
            }
        }
        // The bookmark comes first, so what changes while listing is caught too.
        val bookmark = call("changes/startPageToken", mapOf("fields" to "startPageToken")).getString("startPageToken")
        val now = System.currentTimeMillis()
        val rootId = call("files/root", mapOf("fields" to "id")).optString("id")
        return bringUpToDate(DriveListing(account, rootId, bookmark, now), saved, onProgress)
    }

    private class StartOver : Exception()

    private suspend fun bringUpToDate(l: DriveListing, saved: File?, onProgress: ScanProgress): List<CloudFile> {
        val finishedBefore = l.complete
        if (l.checked > 0) onProgress(l.checked) { l.soFar() }
        try {
            // Side by side: a computer's folders alone can take a minute.
            coroutineScope {
                if (!l.foldersListed) launch { listFolders(l) }
                listRest(l, saved, onProgress)
            }
            applyChanges(l, finishedBefore)
        } catch (e: StartOver) {
            throw e
        } catch (e: CloudException.Refused) {
            throw e
        } catch (e: Exception) {
            // Cancelled or offline: what is there so far is good, the next scan goes on from here.
            save(l, saved)
            throw e
        }
        save(l, saved)
        return withContext(Dispatchers.Default) { l.toFiles() }
    }

    private suspend fun save(l: DriveListing, saved: File?) {
        if (saved == null) return
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                l.write(saved)
            } catch (e: IOException) {
                saved.delete() // Out of space, say. The scan itself is fine; the next one starts over.
            }
        }
    }

    /** All folders: without them nobody can tell where a file is, or whether a computer is synced with it. */
    private suspend fun listFolders(l: DriveListing) {
        // Not in the listing until all are there: it may be being saved right now.
        val all = HashMap<String, DriveListing.Folder>()
        var page: String? = null
        do {
            val o = call(
                "files",
                buildMap {
                    put("q", "'me' in owners and trashed = false and mimeType = '$FOLDER'")
                    put("spaces", "drive")
                    put("pageSize", "1000")
                    put("fields", "nextPageToken,files(id,name,parents)")
                    page?.let { put("pageToken", it) }
                }
            )
            val found = o.optJSONArray("files")
            for (i in 0 until (found?.length() ?: 0)) {
                val f = found!!.getJSONObject(i)
                all[f.getString("id")] = DriveListing.Folder(f.optString("name"), parentOf(f))
            }
            page = o.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        l.folders.putAll(all)
        l.foldersListed = true
    }

    private suspend fun listRest(l: DriveListing, saved: File?, onProgress: ScanProgress) {
        var pages = 0
        while (!l.complete) {
            val o = call(
                "files",
                buildMap {
                    put("q", "'me' in owners and trashed = false and mimeType != '$FOLDER'")
                    // The biggest wins show first, and identical files come together.
                    put("orderBy", "quotaBytesUsed desc")
                    put("spaces", "drive")
                    put("pageSize", "1000")
                    put("fields", "nextPageToken,files($FILE_FIELDS)")
                    l.nextPage?.let { put("pageToken", it) }
                }
            )
            val files = o.optJSONArray("files")
            for (i in 0 until (files?.length() ?: 0)) {
                val f = files!!.getJSONObject(i)
                l.checked++
                toCloudFile(f)?.let { l.files[it.id] = DriveListing.Entry(it, parentOf(f)) }
            }
            l.nextPage = o.optString("nextPageToken").ifEmpty { null }
            l.complete = l.nextPage == null
            onProgress(l.checked) { l.soFar() }
            // Android may end the app at any time.
            if (!l.complete && ++pages >= SAVE_EVERY && l.foldersListed) { pages = 0; save(l, saved) }
        }
    }

    private suspend fun applyChanges(l: DriveListing, finishedBefore: Boolean) {
        val now = System.currentTimeMillis()
        while (true) {
            val o = call(
                "changes",
                mapOf(
                    "pageToken" to l.bookmark,
                    "spaces" to "drive",
                    "pageSize" to "1000",
                    "fields" to "nextPageToken,newStartPageToken,changes(changeType,removed,fileId,file($FILE_FIELDS,trashed,ownedByMe))"
                )
            )
            val changes = o.optJSONArray("changes")
            val goneFolders = HashSet<String>()
            for (i in 0 until (changes?.length() ?: 0)) {
                val c = changes!!.getJSONObject(i)
                val id = c.optString("fileId")
                if (id.isEmpty()) continue // about a shared drive, not a file
                val f = c.optJSONObject("file")
                val live = f != null && !c.optBoolean("removed") && !f.optBoolean("trashed") && f.optBoolean("ownedByMe", true)
                when {
                    !live -> {
                        l.files.remove(id)
                        if (id in l.folders) goneFolders += id
                    }
                    f!!.optString("mimeType") == FOLDER -> {
                        // An older folder that wasn't there: back from the trash, with files Drive doesn't report.
                        if (finishedBefore && id !in l.folders && time(f.optString("createdTime")) < l.syncedAt) throw StartOver()
                        l.folders[id] = DriveListing.Folder(f.optString("name"), parentOf(f))
                    }
                    else -> {
                        val file = toCloudFile(f)
                        if (file == null) l.files.remove(id) else l.files[id] = DriveListing.Entry(file, parentOf(f))
                    }
                }
            }
            l.dropFolders(goneFolders)
            val next = o.optString("nextPageToken")
            if (next.isEmpty()) {
                o.optString("newStartPageToken").ifEmpty { null }?.let { l.bookmark = it }
                l.syncedAt = now
                return
            }
            l.bookmark = next
        }
    }

    /** A new address for a file's small picture: they stop working after some hours. */
    suspend fun thumbnail(id: String): String? =
        call("files/$id", mapOf("fields" to "thumbnailLink")).optString("thumbnailLink").ifEmpty { null }

    /** A small picture; null when its address doesn't work (any more). */
    suspend fun picture(url: String, headers: Map<String, String>): ByteArray? {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        var tries = 0
        while (true) {
            val (code, bytes) = try {
                send(request) { it.bytes() }
            } catch (e: IOException) {
                if (++tries >= MAX_TRIES_OFFLINE) throw CloudException.Offline(e)
                delay(backoffMs * tries)
                continue
            }
            when {
                code in 200..299 -> return bytes
                code == 429 || code >= 500 -> {
                    if (++tries >= MAX_TRIES) throw CloudException.Busy(code)
                    delay((backoffMs shl (tries - 1)) + (0..backoffMs).random())
                }
                else -> return null
            }
        }
    }

    suspend fun setTrashed(ids: Collection<String>, trashed: Boolean): CloudResult {
        val done = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val body = JSONObject().put("trashed", trashed).toString()
        eachOf(ids) { id ->
            try {
                call("files/$id", mapOf("fields" to "id,trashed"), patch = body)
                done += id
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                // Counted below: the others may still work, and what did move has to be reported.
            }
        }
        return CloudResult(HashSet(done), ids.size - done.size)
    }

    suspend fun liveHashes(ids: Collection<String>): Map<String, String?> {
        val live = java.util.concurrent.ConcurrentHashMap<String, String>()
        eachOf(ids) { id ->
            try {
                val o = call("files/$id", mapOf("fields" to "id,trashed,md5Checksum"))
                if (!o.optBoolean("trashed")) live[id] = o.optString("md5Checksum")
            } catch (e: CloudException.Refused) {
                if (e.code != 404) throw e // 404: gone for good, so not live
            }
        }
        return live.mapValues { it.value.ifEmpty { null } }
    }

    private suspend fun eachOf(ids: Collection<String>, block: suspend (String) -> Unit) = coroutineScope {
        val gate = Semaphore(PARALLEL)
        ids.map { id -> async { gate.withPermit { block(id) } } }.awaitAll()
        Unit
    }

    // ---- Reading Drive's answers ----

    private fun parentOf(o: JSONObject): String? = o.optJSONArray("parents")?.optString(0)?.ifEmpty { null }

    private fun toCloudFile(o: JSONObject): CloudFile? {
        val size = o.optString("size").toLongOrNull() ?: 0L
        // Nothing to win: folders and online documents without a size, and files that don't count towards the quota.
        if (size <= 0 || o.optString("quotaBytesUsed").toLongOrNull() == 0L) return null
        if (o.optJSONObject("capabilities")?.optBoolean("canTrash", true) == false) return null
        val id = o.getString("id")
        val name = o.optString("name")
        val modified = time(o.optString("modifiedTime"))
        return CloudFile(
            file = MediaFile(
                path = DriveListing.pathOf(id),
                name = name,
                size = size,
                kind = kind(o.optString("mimeType"), name),
                dateModified = modified,
                folder = "", // named once all folders are known
                remote = RemoteFile(
                    DriveProvider.ID, id,
                    o.optString("thumbnailLink").ifEmpty { null },
                    o.optString("webViewLink").ifEmpty { null }
                )
            ),
            hash = o.optString("md5Checksum").ifEmpty { null },
            shared = o.optBoolean("shared"),
            created = time(o.optString("createdTime")).takeIf { it > 0 } ?: modified,
            width = o.optJSONObject("imageMediaMetadata")?.optInt("width") ?: 0,
            height = o.optJSONObject("imageMediaMetadata")?.optInt("height") ?: 0
        )
    }

    private fun time(s: String): Long = try {
        if (s.isEmpty()) 0L else Instant.parse(s).toEpochMilli()
    } catch (e: Exception) {
        0L
    }

    private fun kind(mime: String, name: String): FileKind = when {
        mime.startsWith("image/") -> FileKind.IMAGE
        mime.startsWith("video/") -> FileKind.VIDEO
        mime.startsWith("audio/") -> FileKind.AUDIO
        mime == "application/pdf" || mime.startsWith("text/") -> FileKind.DOCUMENT
        else -> kindOfExtension(name.substringAfterLast('.', ""))
    }

    // ---- Requests ----

    /**
     * One request, tried again when that can help: a fresh token after 401, and growing pauses when Drive is
     * limiting or in trouble (its documented advice) or the connection dropped.
     */
    private suspend fun call(path: String, query: Map<String, String>, patch: String? = null): JSONObject {
        val url = base.newBuilder().addPathSegments(path).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        var renewed = false
        var tries = 0
        while (true) {
            val token = tokens.token()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .apply { if (patch != null) patch(patch.toRequestBody(JSON)) }
                .build()
            val (code, body) = try {
                send(request) { it.string() }.let { (code, body) -> code to body.orEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (++tries >= MAX_TRIES_OFFLINE) throw CloudException.Offline(e)
                delay(backoffMs * tries)
                continue
            }
            if (code in 200..299) {
                return try {
                    JSONObject(body)
                } catch (e: JSONException) {
                    throw CloudException.Busy(code)
                }
            }
            val reason = reasonOf(body)
            when {
                code == 401 -> {
                    tokens.reject(token)
                    if (renewed) throw CloudException.NeedsSignIn()
                    renewed = true
                }
                code == 429 || code >= 500 || (code == 403 && reason in LIMIT_REASONS) -> {
                    if (++tries >= MAX_TRIES) throw CloudException.Busy(code)
                    delay((backoffMs shl (tries - 1)) + (0..backoffMs).random())
                }
                code == 403 && reason in SCOPE_REASONS -> throw CloudException.NeedsSignIn()
                else -> throw CloudException.Refused(code, reason)
            }
        }
    }

    private suspend fun <T : Any> send(request: Request, read: (ResponseBody) -> T): Pair<Int, T?> = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val answer = response.use { it.code to it.body?.let(read) }
                    if (cont.isActive) cont.resume(answer)
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }

    /** Google's short code for an error, e.g. "userRateLimitExceeded". */
    private fun reasonOf(body: String): String = try {
        JSONObject(body).getJSONObject("error").getJSONArray("errors").getJSONObject(0).getString("reason")
    } catch (e: JSONException) {
        "unknown"
    }

    private companion object {
        const val FOLDER = "application/vnd.google-apps.folder"
        const val FILE_FIELDS = "id,name,mimeType,size,quotaBytesUsed,md5Checksum,modifiedTime,createdTime,parents,shared," +
            "capabilities(canTrash),thumbnailLink,webViewLink,imageMediaMetadata(width,height)"
        /** Pages of 1000 files between two saves of an unfinished list. */
        const val SAVE_EVERY = 10
        /** What Drive answers to a page token it no longer accepts. */
        val EXPIRED = setOf(400, 404, 410)
        const val PARALLEL = 6
        const val MAX_TRIES = 6
        const val MAX_TRIES_OFFLINE = 3
        val JSON = "application/json; charset=utf-8".toMediaType()
        val LIMIT_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded")
        val SCOPE_REASONS = setOf("insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT")
    }
}
