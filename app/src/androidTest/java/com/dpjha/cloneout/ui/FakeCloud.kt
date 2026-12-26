package com.dpjha.cloneout.ui

import android.app.PendingIntent
import android.content.Intent
import com.dpjha.cloneout.cloud.CloudAccount
import com.dpjha.cloneout.cloud.CloudException
import com.dpjha.cloneout.cloud.CloudFile
import com.dpjha.cloneout.cloud.CloudInfo
import com.dpjha.cloneout.cloud.CloudProvider
import com.dpjha.cloneout.cloud.CloudResult
import com.dpjha.cloneout.cloud.ConnectStep
import com.dpjha.cloneout.cloud.ScanProgress
import kotlinx.coroutines.CompletableDeferred
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import java.io.File
import java.security.MessageDigest

/** Stands in for a storage provider: files live in memory. */
class FakeCloud(override val info: CloudInfo = CloudInfo("fake", "Test Drive", 30, "https://example.com/trash")) : CloudProvider {
    val files = LinkedHashMap<String, CloudFile>()
    val trashed = HashSet<String>()
    /** Files that vanish between the scan and the clean, as if removed on another device. */
    val goneElsewhere = HashSet<String>()
    var offline = false
    /** Trash size the account reports. Like the real thing, it does not follow [trash] and [restore] by itself: it lags. */
    var reportedTrash = 0L
    /** Set: a scan shows the files there are, then waits for this before it finishes with all there are by then. */
    var rest: CompletableDeferred<Unit>? = null
    var next: ConnectStep = ConnectStep.Connected
    var disconnected = false
    /** For each scan, whether it was asked to start over. */
    val scans = ArrayList<Boolean>()

    fun add(
        id: String, name: String, mb: Long, hash: String, folder: String = "My Drive", kind: FileKind = FileKind.DOCUMENT,
        shared: Boolean = false, bytes: Long = mb shl 20, synced: Boolean = false
    ) {
        files[id] = CloudFile(
            MediaFile("cloud:${info.id}:$id", name, bytes, kind, 1_700_000_000_000L + files.size, folder, RemoteFile(info.id, id, null, null)),
            hash, shared, synced = synced
        )
    }

    private fun online() { if (offline) throw CloudException.Offline() }

    override suspend fun connect(email: String?): ConnectStep { online(); return next }
    override suspend fun finishConnect(data: Intent?): ConnectStep = if (data == null) ConnectStep.Refused else ConnectStep.Connected
    override suspend fun disconnect(email: String) { disconnected = true }
    override suspend fun account(): CloudAccount { online(); return CloudAccount("someone@example.com", 12L shl 30, 15L shl 30, reportedTrash) }
    override suspend fun listFiles(fresh: Boolean, onProgress: ScanProgress): List<CloudFile> {
        online()
        scans += fresh
        rest?.let { gate ->
            val now = files.values.toList()
            onProgress(30_000) { now }
            gate.await()
        }
        return files.values.filter { it.id !in trashed }
    }
    override suspend fun trash(ids: Collection<String>): CloudResult { online(); trashed += ids; return CloudResult(ids.toSet(), 0) }
    override suspend fun restore(ids: Collection<String>): CloudResult { trashed -= ids.toSet(); return CloudResult(ids.toSet(), 0) }
    override suspend fun liveHashes(ids: Collection<String>): Map<String, String?> {
        online()
        return ids.filter { it in files && it !in trashed && it !in goneElsewhere }.associateWith { files.getValue(it).hash }
    }
    override fun localHash(file: File) = md5(file.readBytes())
    override fun imageHeaders(url: String) = emptyMap<String, String>()
    override fun sizedImage(url: String, px: Int) = url
    override suspend fun freshPicture(id: String): String? = null

    companion object {
        fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    }
}
