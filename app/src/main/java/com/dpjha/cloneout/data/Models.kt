package com.dpjha.cloneout.data

enum class FileKind { IMAGE, VIDEO, AUDIO, DOCUMENT, ARCHIVE, APP, OTHER }

data class MediaFile(
    val path: String,
    val name: String,
    val size: Long,
    val kind: FileKind,
    val dateModified: Long,
    val folder: String,
    /** Set for a file in cloud storage; [path] is then only a unique key, not a place on the phone. */
    val remote: RemoteFile? = null
)

/** Where a cloud file lives: the provider and its ID there, a small picture, and its page on the web. */
data class RemoteFile(val provider: String, val id: String, val thumbUrl: String?, val webUrl: String?)

data class DuplicateGroup(
    val size: Long,
    val files: List<MediaFile>
) {
    val reclaimable: Long get() = size * (files.size - 1)

    /** Type of the group, taken from its first file. */
    val kind: FileKind get() = files.first().kind

    /** Nobody knows what these are for: an app or game may need the same file in several places. Never picked for the user. */
    val unknownType: Boolean get() = files.all { it.kind == FileKind.OTHER }

    /**
     * Copies are byte-identical, so a copy without a known extension (WhatsApp's "Sent" folder saves
     * documents as "DOC-…-WA0000." with none) is the same type as the copies that have one.
     */
    fun withSharedKind(): DuplicateGroup {
        val known = files.firstOrNull { it.kind != FileKind.OTHER }?.kind ?: return this
        if (files.none { it.kind == FileKind.OTHER }) return this
        return copy(files = files.map { if (it.kind == FileKind.OTHER) it.copy(kind = known) else it })
    }
}

/**
 * What a scan looks at unless the user says otherwise. Files of an unknown type often belong to an app or a game that
 * needs every copy, so they are left out.
 */
val USUAL_KINDS: Set<FileKind> = FileKind.entries.toSet() - FileKind.OTHER

data class ScanProgress(
    val message: String = "Starting…",
    val done: Long = 0,
    val total: Long = 0,
    /** True when done/total are bytes (shown as sizes), false when they are file counts. */
    val isBytes: Boolean = false
)

/** Said of a group with [DuplicateGroup.unknownType]. */
const val UNKNOWN_TYPE_NOTE = "Unknown file type: nothing is picked for you"

fun kindOfExtension(ext: String): FileKind = when (ext.lowercase()) {
    "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "avif", "jfif" -> FileKind.IMAGE
    "mp4", "mkv", "mov", "avi", "3gp", "webm", "m4v" -> FileKind.VIDEO
    "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr" -> FileKind.AUDIO
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf",
    "odt", "ods", "epub", "md" -> FileKind.DOCUMENT
    "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz" -> FileKind.ARCHIVE
    "apk", "xapk", "apks", "aab" -> FileKind.APP
    else -> FileKind.OTHER
}
