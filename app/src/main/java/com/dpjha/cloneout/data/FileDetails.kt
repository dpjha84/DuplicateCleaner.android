package com.dpjha.cloneout.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Extra facts that help decide about a file, read from the file itself (never guessed):
 * how long a video or audio is, how many pages a PDF has (and its first page), and which app an
 * APK installs. Loaded only for rows on screen, two at a time, and remembered.
 */
data class FileDetails(
    val durationMs: Long? = null,
    val pages: Int? = null,
    val appName: String? = null,
    val appVersion: String? = null,
    /** First PDF page, or the APK's icon. */
    val picture: Bitmap? = null
) {
    /** Short text for a row: "1:23", "12 pages", "WhatsApp 2.24.1". Null when there is nothing to add. */
    val summary: String?
        get() = when {
            durationMs != null -> formatDuration(durationMs)
            pages != null -> if (pages == 1) "1 page" else "$pages pages"
            appName != null -> listOfNotNull(appName, appVersion).joinToString(" ")
            else -> null
        }

    companion object {
        val NONE = FileDetails()
    }
}

fun formatDuration(ms: Long): String {
    val s = (ms + 500) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** True when the file starts like a PDF ("%PDF-"), whatever its name says. */
fun looksLikePdf(path: String): Boolean = runCatching {
    File(path).inputStream().use { s ->
        val b = ByteArray(5)
        s.read(b) == 5 && String(b, Charsets.US_ASCII) == "%PDF-"
    }
}.getOrDefault(false)

object FileDetailsLoader {
    /** Pictures are at most [MAX_PX] square (~80 KB), so this stays around 12 MB at worst. */
    private val cache = LruCache<String, FileDetails>(150)
    private const val MAX_PX = 144
    private val gate = Semaphore(2)

    /** Already loaded (no work); used to draw a row without a flash on scroll-back. */
    fun cached(file: MediaFile): FileDetails? = cache.get(key(file))

    suspend fun load(context: Context, file: MediaFile, thumbPx: Int): FileDetails {
        cache.get(key(file))?.let { return it }
        val d = withContext(Dispatchers.IO) {
            gate.withPermit {
                runCatching { read(context, file, thumbPx.coerceIn(32, MAX_PX)) }.getOrDefault(FileDetails.NONE)
            }
        }
        cache.put(key(file), d)
        return d
    }

    private fun key(f: MediaFile) = "${f.path}:${f.size}:${f.dateModified}"

    private fun read(context: Context, file: MediaFile, px: Int): FileDetails = when (file.kind) {
        FileKind.VIDEO, FileKind.AUDIO -> FileDetails(durationMs = duration(file.path))
        FileKind.DOCUMENT -> if (file.name.endsWith(".pdf", true) || looksLikePdf(file.path)) pdf(file.path, px) else FileDetails.NONE
        FileKind.APP -> if (file.name.endsWith(".apk", true)) apk(context, file.path, px) else FileDetails.NONE
        else -> FileDetails.NONE
    }

    private fun duration(path: String): Long? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private fun pdf(path: String, px: Int): FileDetails =
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val pages = renderer.pageCount
                val picture = if (pages > 0) renderer.openPage(0).use { page ->
                    // Fit the page into a px × px square, keeping its shape.
                    val scale = px.toFloat() / maxOf(page.width, page.height)
                    val bmp = Bitmap.createBitmap(
                        maxOf(1, (page.width * scale).toInt()), maxOf(1, (page.height * scale).toInt()), Bitmap.Config.ARGB_8888
                    )
                    Canvas(bmp).drawColor(Color.WHITE) // PDF pages are transparent; paper is white
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                } else null
                FileDetails(pages = pages, picture = picture)
            }
        }

    /** Name, version and icon of the app inside an APK. Says nothing about whether it is installed. */
    private fun apk(context: Context, path: String, px: Int): FileDetails {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(path, 0) ?: return FileDetails.NONE
        val app = info.applicationInfo ?: return FileDetails(appVersion = info.versionName)
        app.sourceDir = path
        app.publicSourceDir = path
        val name = runCatching { app.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() && it != info.packageName }
        val icon = runCatching { app.loadIcon(pm)?.toBitmap(px, px) }.getOrNull()
        return FileDetails(appName = name ?: info.packageName, appVersion = info.versionName, picture = icon)
    }
}
