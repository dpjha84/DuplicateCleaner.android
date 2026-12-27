package com.dpjha.cloneout.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * How much of shared storage the app can see.
 *  - FULL: every file ("All files access" on Android 11+, classic storage permission below).
 *  - MEDIA: photos and videos only, through Android's normal permission prompt (Android 11+). What new users
 *    are asked for first; All files access is offered later, where it adds something.
 *  - NONE: nothing yet.
 */
enum class StorageAccess { NONE, MEDIA, FULL }

object StorageAccessCheck {

    fun current(context: Context): StorageAccess = when {
        hasFull(context) -> StorageAccess.FULL
        hasMedia(context) -> StorageAccess.MEDIA
        else -> StorageAccess.NONE
    }

    fun hasFull(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            granted(context, Manifest.permission.READ_EXTERNAL_STORAGE) &&
                granted(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

    /** Media-only mode exists on Android 11+ (below that, the classic permission already gives everything). */
    val mediaModeSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /**
     * The runtime permissions behind media-only mode: one Android prompt. Audio is left out on 13+, where it
     * would be a second prompt in front of the first scan (music needs All files access there).
     */
    fun mediaPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /**
     * Photos or videos readable, also when the user chose which ones (Android 14+): that is their decision, and the app
     * works with it. It says so on screen (see [onlySelectedPhotos]) instead of asking again.
     */
    private fun hasMedia(context: Context): Boolean = hasAllMedia(context) || onlySelectedPhotos(context)

    private fun hasAllMedia(context: Context): Boolean {
        if (!mediaModeSupported) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(context, Manifest.permission.READ_MEDIA_IMAGES) || granted(context, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    /** Android 14+: the user picked "Select photos" instead of allowing all of them. */
    fun onlySelectedPhotos(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !hasFull(context) && !hasAllMedia(context) &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

/** What the scan and the lists read from Android's media index. Tests stand in for it. */
interface MediaIndex {
    /** Photos & videos mode: the files a duplicate scan compares. */
    suspend fun scanFiles(minBytes: Long, kinds: Set<FileKind>): List<MediaFile>
    /** The files of a list that is read from the index. */
    suspend fun toolFiles(tool: Tool): List<MediaFile>
    /** True when Android shows the app no photo or video at all, whatever the list. */
    suspend fun isEmpty(): Boolean
}

class AndroidMediaIndex(private val context: Context) : MediaIndex {
    override suspend fun scanFiles(minBytes: Long, kinds: Set<FileKind>) =
        MediaLister.list(context, minBytes, kinds = kinds).map { it.file }

    override suspend fun toolFiles(tool: Tool) = when (tool) {
        Tool.LARGE -> FileFinder.findLargeMedia(context)
        Tool.WHATSAPP -> FileFinder.findWhatsAppMedia(context)
        Tool.SCREENSHOTS -> FileFinder.findScreenshots(context)
    }

    override suspend fun isEmpty() = !MediaLister.hasPhotosOrVideos(context)
}

/**
 * Lists files through MediaStore instead of walking folders. Used in media-only mode (where walking
 * folders shows nothing useful) and by the weekly background check (one fast query instead of a walk).
 * With All files access MediaStore also returns documents, downloads and other files.
 */
object MediaLister {

    class Row(val file: MediaFile, val dateAdded: Long)

    private val filesUri: Uri get() = MediaStore.Files.getContentUri("external")

    /**
     * Files on internal storage of at least [minBytes]. The same folders the folder walk skips are
     * skipped here (hidden folders, /Android, our Trash), unless [includeAndroidMedia] is set: WhatsApp
     * keeps its media under Android/media on newer phones.
     */
    suspend fun list(
        context: Context,
        minBytes: Long,
        kinds: Set<FileKind>? = null,
        includeAndroidMedia: Boolean = false,
        pathContains: String? = null
    ): List<Row> = withContext(Dispatchers.IO) {
        val root = Environment.getExternalStorageDirectory().absolutePath
        val projection = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.DATE_ADDED
        )
        val where = StringBuilder("${MediaStore.Files.FileColumns.SIZE} >= ?")
        val args = mutableListOf(minBytes.toString())
        if (pathContains != null) {
            where.append(" AND ${MediaStore.Files.FileColumns.DATA} LIKE ?")
            args += "%$pathContains%"
        }
        val out = ArrayList<Row>()
        context.contentResolver.query(filesUri, projection, where.toString(), args.toTypedArray(), null)?.use { c ->
            val iData = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val iMod = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            var n = 0
            while (c.moveToNext()) {
                if (++n % 512 == 0) currentCoroutineContext().ensureActive()
                val path = c.getString(iData) ?: continue
                if (!path.startsWith("$root/")) continue
                val rel = path.substring(root.length + 1)
                if (skip(rel, includeAndroidMedia)) continue
                val name = rel.substringAfterLast('/')
                val kind = kindOfExtension(name.substringAfterLast('.', ""))
                if (kinds != null && !DuplicateScanner.wanted(kind, name, kinds)) continue
                val size = c.getLong(iSize)
                if (size < minBytes) continue
                out += Row(
                    MediaFile(
                        path = path,
                        name = name,
                        size = size,
                        kind = kind,
                        // MediaStore keeps seconds; files on disk use milliseconds.
                        dateModified = c.getLong(iMod) * 1000L,
                        folder = rel.substringBeforeLast('/', "")
                    ),
                    c.getLong(iAdded)
                )
            }
        }
        out
    }

    /** Whether the index shows the app any photo or video. */
    suspend fun hasPhotosOrVideos(context: Context): Boolean = withContext(Dispatchers.IO) {
        listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).any { uri ->
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true
        }
    }

    /**
     * Hidden files and folders, app data under /Android (WhatsApp's media is kept; all of Android/media
     * when asked), our Trash, and WhatsApp's chat backups.
     */
    private fun skip(rel: String, includeAndroidMedia: Boolean): Boolean {
        if (rel.startsWith(".") || rel.contains("/.")) return true
        if (rel.startsWith("${Trash.DIR_NAME}/")) return true
        if (rel.contains("/Databases/") && rel.contains("WhatsApp")) return true
        if (rel.contains("/Backups/") && rel.contains("WhatsApp")) return true
        if (rel.startsWith("Android/")) {
            if (rel.startsWith("Android/media/com.whatsapp/") || rel.startsWith("Android/media/com.whatsapp.w4b/")) return false
            return !(includeAndroidMedia && rel.startsWith("Android/media/"))
        }
        return false
    }

    /**
     * MediaStore items for the given paths, for the system's trash / delete confirmation (media-only mode,
     * where the app cannot move other apps' files itself). Paths MediaStore doesn't know are left out.
     */
    suspend fun urisFor(context: Context, paths: Collection<String>): Map<String, Uri> = withContext(Dispatchers.IO) {
        val out = HashMap<String, Uri>()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.MEDIA_TYPE
        )
        for (chunk in paths.chunked(200)) {
            val where = "${MediaStore.Files.FileColumns.DATA} IN (${chunk.joinToString(",") { "?" }})"
            context.contentResolver.query(filesUri, projection, where, chunk.toTypedArray(), null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val iData = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                while (c.moveToNext()) {
                    val path = c.getString(iData) ?: continue
                    val base = when (c.getInt(iType)) {
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> filesUri
                    }
                    out[path] = ContentUris.withAppendedId(base, c.getLong(iId))
                }
            }
        }
        out
    }
}
