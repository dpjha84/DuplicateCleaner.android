package com.dpjha.cloneout.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * Turns photos into [PhotoSignature]s. Photos seen before come straight from [HashCache];
 * the rest are decoded as tiny thumbnails (the decoder skips most of the pixels), a few at a time.
 * Progress is saved as it goes, so a cancelled scan resumes instead of starting over.
 */
class SimilarPhotoScanner(
    context: Context,
    private val parallelism: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
) {
    private val cache = HashCache(context)

    /**
     * [read] makes the signature of a photo that isn't a file on this device; null means it can't be compared, and what
     * it throws ends the check (what is done stays saved). [onProgress] also gets a way to look at what is there so far.
     * [wholeLibrary]: [images] are all photos of the device, so what is remembered of others can go.
     */
    suspend fun signatures(
        images: List<MediaFile>,
        wholeLibrary: Boolean = false,
        read: (suspend (MediaFile) -> PhotoSignature?)? = null,
        onProgress: (done: Int, total: Int, soFar: () -> List<SimilarCandidate>) -> Unit
    ): List<SimilarCandidate> = withContext(Dispatchers.IO) {
        val total = images.size
        if (total == 0) return@withContext emptyList()

        val stored = cache.loadAll()
        val results = AtomicReferenceArray<SimilarCandidate>(total)
        val soFar = { (0 until total).mapNotNull { results.get(it) } }
        val todo = ArrayList<Int>()
        for ((i, f) in images.withIndex()) {
            val e = stored[f.path]
            if (e != null && e.size == f.size && e.modified == f.dateModified) {
                e.signature?.let { results.set(i, SimilarCandidate(f, it)) }
            } else {
                todo += i
            }
        }

        val done = AtomicInteger(total - todo.size)
        val lastEmit = AtomicLong(0)
        fun report(force: Boolean = false) {
            val now = System.nanoTime() / 1_000_000
            val prev = lastEmit.get()
            if (force || (now - prev >= 200 && lastEmit.compareAndSet(prev, now))) onProgress(done.get(), total, soFar)
        }
        report(force = true)

        val pending = ArrayList<Pair<String, HashCache.Entry>>()
        fun flush(all: Boolean) {
            val batch = synchronized(pending) {
                if (!all && pending.size < FLUSH_EVERY) return
                pending.toList().also { pending.clear() }
            }
            cache.putAll(batch)
        }

        try {
            val next = AtomicInteger(0)
            coroutineScope {
                repeat(if (read == null) parallelism else PARALLEL_READS) {
                    launch(Dispatchers.IO) {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val k = next.getAndIncrement()
                            if (k >= todo.size) break
                            val i = todo[k]
                            val f = images[i]
                            val sig = if (read == null) decode(f) else read(f)
                            if (sig != null) results.set(i, SimilarCandidate(f, sig))
                            // A picture that couldn't be fetched may be there next time; a file that can't be read won't change.
                            if (sig != null || read == null) {
                                synchronized(pending) { pending += f.path to HashCache.Entry(f.size, f.dateModified, sig) }
                            }
                            flush(all = false)
                            done.incrementAndGet()
                            report()
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) { flush(all = true) }
        }
        report(force = true)

        // Keep the cache from growing forever when many photos were deleted.
        if (wholeLibrary && stored.size > total * 2 + 2000) {
            val keep = images.mapTo(HashSet()) { it.path }
            // Cloud photos are forgotten when their account is.
            stored.keys.filterTo(keep) { it.startsWith("cloud:") }
            cache.retainOnly(keep)
        }
        soFar()
    }

    /** Forgets the photos whose path starts with [prefix]. */
    fun forget(prefix: String) = cache.removeAll(prefix)

    /** Decodes a ~190-380 px thumbnail and hashes it. Returns null for anything unusable. */
    private fun decode(file: MediaFile): PhotoSignature? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val rw = bounds.outWidth
            val rh = bounds.outHeight
            if (rw <= 0 || rh <= 0) return null
            if (minOf(rw, rh) < MIN_SIDE || rw.toLong() * rh > MAX_PIXELS) return null

            var sample = 1
            while (minOf(rw, rh) / (sample * 2) >= TARGET_SIDE) sample *= 2

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(file.path, opts) ?: return null
            val (turn, taken) = exifOf(file.path)
            return signatureOf(bmp, turn, rw, rh, taken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        } catch (e: OutOfMemoryError) {
            return null
        }
    }

    /** Which way up the photo is, and when it was taken (0 = it doesn't say). */
    private fun exifOf(path: String): Pair<Int, Long> = try {
        val exif = ExifInterface(path)
        val taken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
            // Not thread-safe, so never shared.
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it, ParsePosition(0))?.time
        } ?: 0L
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) to taken
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL to 0L
    }

    companion object {
        /** The signature of a decoded picture, which is given up. [fullWidth] x [fullHeight] is the photo's own size. */
        fun signatureOf(bmp: Bitmap, orientation: Int, fullWidth: Int, fullHeight: Int, takenAt: Long = 0): PhotoSignature? = try {
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            PhotoHash.signature(px, w, h, orientation, fullWidth, fullHeight, takenAt)
        } finally {
            bmp.recycle()
        }

        /** Small pictures fetched from a cloud provider at the same time: mostly waiting, not work. */
        private const val PARALLEL_READS = 8
        /** Photos smaller than this (icons, stickers, thumbnails) are not worth comparing. */
        const val MIN_BYTES = 20L * 1024
        private const val MIN_SIDE = 64
        /** Big enough to judge sharpness and exposure, still a fast thumbnail decode. */
        private const val TARGET_SIDE = 192
        private const val MAX_PIXELS = 200_000_000L
        private const val FLUSH_EVERY = 200
    }
}
