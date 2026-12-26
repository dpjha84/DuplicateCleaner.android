package com.dpjha.cloneout.cloud.drive

import com.dpjha.cloneout.cloud.CloudFile
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * What is known of a Drive, finished or not. Kept in a private file on the phone, so the next scan goes on where
 * this one stopped and then only asks for what changed.
 */
internal class DriveListing(
    val account: String,
    val rootId: String,
    /** Drive's place in its list of changes: everything after it still has to be applied. */
    var bookmark: String,
    /** When [bookmark] was taken (ms). */
    var syncedAt: Long
) {
    class Folder(val name: String, val parent: String?)
    /** [file] has no folder name yet: that depends on folders that may still come. */
    class Entry(val file: CloudFile, val parent: String?)

    val files = LinkedHashMap<String, Entry>()
    val folders = HashMap<String, Folder>()
    /** Where listing goes on; null at the start and when [complete]. */
    var nextPage: String? = null
    var complete = false
    /** Everything looked at, also what can't be cleaned. */
    var checked = 0

    fun toFiles(): List<CloudFile> = toFiles(files.values)

    /**
     * While listing: the files that are certain to be the user's own in My Drive. Folders come in any order, and until
     * all of a file's are known it could be synced from a computer. Empty once complete: the result is about to come.
     */
    fun soFar(): List<CloudFile> {
        if (complete) return emptyList()
        val known = HashMap<String, Boolean>()
        return toFiles(files.values.filter { e -> e.parent == null || known.getOrPut(e.parent) { inMyDrive(e.parent) } })
    }

    private fun inMyDrive(folder: String): Boolean {
        var at = folder
        repeat(MAX_DEPTH) {
            if (at == rootId) return true
            at = folders[at]?.parent ?: return false
        }
        return false
    }

    private fun toFiles(from: Collection<Entry>): List<CloudFile> {
        val names = HashMap<String, String>()
        val synced = HashMap<String, Boolean>()
        return from.map { e ->
            e.file.copy(file = e.file.file.copy(folder = folderName(e.parent, names)), synced = e.parent != null && synced.getOrPut(e.parent) { fromComputer(e.parent) })
        }
    }

    /**
     * Drive's "Computers" section isn't part of My Drive: each computer is a folder of the user's own without a
     * parent. Drive for desktop keeps what is in it the same on both sides.
     */
    private fun fromComputer(folder: String): Boolean {
        var at = folder
        repeat(MAX_DEPTH) {
            if (at == rootId) return false
            val f = folders[at] ?: return false
            at = f.parent ?: return true
        }
        return false
    }

    /** "My Drive/Trips/Goa". Folders the user doesn't own aren't listed, so a path may start further down. */
    private fun folderName(id: String?, known: HashMap<String, String>, depth: Int = 0): String {
        if (id == rootId) return "My Drive"
        if (id == null) return "Google Drive"
        known[id]?.let { return it }
        val f = folders[id] ?: return "Shared folder"
        // Folder loops can't happen in Drive; the depth limit is there so a surprise can't hang the scan.
        val name = if (depth > MAX_DEPTH) f.name else folderName(f.parent, known, depth + 1) + "/" + f.name.replace('/', '-')
        known[id] = name
        return name
    }

    /** Folders went to the trash or were deleted, and everything in them went along. Drive only reports the folder. */
    fun dropFolders(gone: Set<String>) {
        if (gone.isEmpty()) return
        fun inside(id: String?): Boolean {
            var at = id
            repeat(MAX_DEPTH) {
                if (at == null) return false
                if (at in gone) return true
                at = folders[at]?.parent
            }
            return false
        }
        files.values.removeAll { inside(it.parent) }
        folders.keys.filter { inside(it) }.forEach { folders.remove(it) }
    }

    /** Replaces the file in one go, so a crash halfway leaves the old one. */
    fun write(to: File) {
        val tmp = File(to.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered(1 shl 16)).use { o ->
            fun text(s: String?) { o.writeBoolean(s != null); if (s != null) s.toByteArray().let { b -> o.writeInt(b.size); o.write(b) } }
            o.writeInt(VERSION)
            text(account); text(rootId); text(bookmark); o.writeLong(syncedAt)
            text(nextPage); o.writeBoolean(complete); o.writeInt(checked)
            o.writeInt(folders.size)
            folders.forEach { (id, f) -> text(id); text(f.name); text(f.parent) }
            o.writeInt(files.size)
            files.values.forEach { e ->
                val f = e.file.file
                text(e.file.id); text(f.name); o.writeLong(f.size); text(f.kind.name); o.writeLong(f.dateModified)
                text(f.remote!!.thumbUrl); text(f.remote.webUrl); text(e.file.hash)
                o.writeBoolean(e.file.shared); o.writeLong(e.file.created); text(e.parent)
            }
        }
        if (!tmp.renameTo(to)) {
            to.delete()
            if (!tmp.renameTo(to)) { tmp.delete(); throw IOException("can't save the list") }
        }
    }

    companion object {
        private const val VERSION = 1
        private const val MAX_DEPTH = 100

        /** The saved list of [account]; null when there is none, or it can't be used. */
        fun read(from: File, account: String): DriveListing? = try {
            if (!from.exists()) null else DataInputStream(from.inputStream().buffered(1 shl 16)).use { i -> read(i, account) }
        } catch (e: Exception) {
            null // Damaged: listing again puts it right.
        }

        private fun read(i: DataInputStream, account: String): DriveListing? {
            fun maybe(): String? = if (i.readBoolean()) {
                val n = i.readInt()
                if (n !in 0..(1 shl 20)) throw IOException("damaged")
                String(ByteArray(n).also { i.readFully(it) })
            } else null
            fun text(): String = maybe() ?: throw IOException("damaged")
            if (i.readInt() != VERSION || text() != account) return null
            val l = DriveListing(account, text(), text(), i.readLong())
            l.nextPage = maybe(); l.complete = i.readBoolean(); l.checked = i.readInt()
            repeat(i.readInt()) { l.folders[text()] = Folder(text(), maybe()) }
            repeat(i.readInt()) {
                val id = text()
                val file = MediaFile(
                    path = pathOf(id), name = text(), size = i.readLong(), kind = FileKind.valueOf(text()),
                    dateModified = i.readLong(), folder = "", remote = RemoteFile(DriveProvider.ID, id, maybe(), maybe())
                )
                l.files[id] = Entry(CloudFile(file, hash = maybe(), shared = i.readBoolean(), created = i.readLong()), maybe())
            }
            return l
        }

        fun pathOf(id: String) = "cloud:${DriveProvider.ID}:$id"
    }
}
