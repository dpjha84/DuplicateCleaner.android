package com.dpjha.cloneout.cloud.drive

import com.dpjha.cloneout.cloud.CloudAccount
import com.dpjha.cloneout.cloud.CloudException
import com.dpjha.cloneout.cloud.CloudFile
import com.dpjha.cloneout.cloud.CloudResult
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import com.dpjha.cloneout.data.kindOfExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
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

    suspend fun listFiles(onProgress: (Int) -> Unit): List<CloudFile> {
        val rootId = call("files/root", mapOf("fields" to "id")).optString("id")
        val items = ArrayList<JSONObject>()
        val folders = HashMap<String, Folder>()
        var page: String? = null
        do {
            val o = call(
                "files",
                buildMap {
                    put("q", "'me' in owners and trashed = false")
                    put("spaces", "drive")
                    put("pageSize", "1000")
                    put("fields", "nextPageToken,files($FILE_FIELDS)")
                    page?.let { put("pageToken", it) }
                }
            )
            val files = o.optJSONArray("files")
            for (i in 0 until (files?.length() ?: 0)) {
                val f = files!!.getJSONObject(i)
                if (f.optString("mimeType") == FOLDER) {
                    folders[f.getString("id")] = Folder(f.optString("name"), parentOf(f))
                } else {
                    items += f
                }
            }
            onProgress(items.size)
            page = o.optString("nextPageToken").ifEmpty { null }
        } while (page != null)

        val names = HashMap<String, String>()
        return items.mapNotNull { toCloudFile(it, folderName(parentOf(it), rootId, folders, names)) }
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

    private class Folder(val name: String, val parent: String?)

    private fun parentOf(o: JSONObject): String? = o.optJSONArray("parents")?.optString(0)?.ifEmpty { null }

    /** "My Drive/Trips/Goa". Folders the user doesn't own aren't listed, so a path may start further down. */
    private fun folderName(id: String?, root: String, folders: Map<String, Folder>, known: HashMap<String, String>, depth: Int = 0): String {
        if (id == root) return "My Drive"
        if (id == null) return "Google Drive"
        known[id]?.let { return it }
        val f = folders[id] ?: return "Shared folder"
        // Folder loops can't happen in Drive; the depth limit is there so a surprise can't hang the scan.
        val name = if (depth > 30) f.name else folderName(f.parent, root, folders, known, depth + 1) + "/" + f.name.replace('/', '-')
        known[id] = name
        return name
    }

    private fun toCloudFile(o: JSONObject, folder: String): CloudFile? {
        val size = o.optString("size").toLongOrNull() ?: 0L
        // Nothing to win: folders and online documents without a size, and files that don't count towards the quota.
        if (size <= 0 || o.optString("quotaBytesUsed").toLongOrNull() == 0L) return null
        if (o.optJSONObject("capabilities")?.optBoolean("canTrash", true) == false) return null
        val id = o.getString("id")
        val name = o.optString("name")
        val modified = time(o.optString("modifiedTime"))
        return CloudFile(
            file = MediaFile(
                path = "cloud:${DriveProvider.ID}:$id",
                name = name,
                size = size,
                kind = kind(o.optString("mimeType"), name),
                dateModified = modified,
                folder = folder,
                remote = RemoteFile(
                    DriveProvider.ID, id,
                    o.optString("thumbnailLink").ifEmpty { null },
                    o.optString("webViewLink").ifEmpty { null }
                )
            ),
            hash = o.optString("md5Checksum").ifEmpty { null },
            shared = o.optBoolean("shared"),
            created = time(o.optString("createdTime")).takeIf { it > 0 } ?: modified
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
                send(request)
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

    private suspend fun send(request: Request): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val answer = response.use { it.code to it.body?.string().orEmpty() }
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
            "capabilities(canTrash),thumbnailLink,webViewLink"
        const val PARALLEL = 6
        const val MAX_TRIES = 6
        const val MAX_TRIES_OFFLINE = 3
        val JSON = "application/json; charset=utf-8".toMediaType()
        val LIMIT_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded")
        val SCOPE_REASONS = setOf("insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT")
    }
}
