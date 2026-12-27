package com.dpjha.cloneout.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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

    /** What was read of screens and pages: groups are made again as photos come in, and after each clean and Undo. */
    private val prints = ConcurrentHashMap<String, Print>()
    private val looked = ConcurrentHashMap<String, Boolean>()

    /** The mean of each little square, enough to tell most apart without opening the pictures again. */
    private class Print(val w: Int, val h: Int, val means: ByteArray)
    private class Readable(val pixels: IntArray, val w: Int, val h: Int)

    /** The groups of [sigs]. Screens and pages in them are read first, on this device only. */
    suspend fun group(sigs: List<SimilarCandidate>): List<SimilarGroup> = withContext(Dispatchers.Default) {
        val job = coroutineContext[Job]!!
        SimilarGrouper.group(sigs, object : CloseLook {
            override fun prepare(files: List<MediaFile>) {
                val todo = files.filter { it.remote == null && !prints.containsKey(key(it)) }
                if (todo.isEmpty()) return
                val next = AtomicInteger(0)
                // Under this job, so leaving the page stops it.
                runBlocking(Dispatchers.IO + job) {
                    repeat(parallelism) {
                        launch {
                            while (true) {
                                ensureActive()
                                val f = todo.getOrNull(next.getAndIncrement()) ?: break
                                prints[key(f)] = open(f)?.let { print(it) } ?: NOT_READ
                            }
                        }
                    }
                }
            }

            override fun same(a: MediaFile, b: MediaFile): Boolean {
                val p = prints[key(a)] ?: return false
                val q = prints[key(b)] ?: return false
                val screens = SimilarGrouper.isScreen(a) && SimilarGrouper.isScreen(b)
                if (p === NOT_READ || q === NOT_READ || !near(p, q, screens)) return false
                job.ensureActive()
                return looked.getOrPut(key(a) + "|" + key(b)) {
                    val u = open(a)
                    val v = open(b)
                    u != null && v != null && u.w == v.w && u.h == v.h && PhotoHash.samePicture(u.pixels, v.pixels, u.w, u.h, screens)
                }
            }
        })
    }

    private fun key(f: MediaFile) = "${f.path}|${f.size}|${f.dateModified}"

    private fun print(r: Readable): Print {
        val cw = r.w / PhotoHash.PATCH
        val ch = r.h / PhotoHash.PATCH
        return Print(r.w, r.h, ByteArray(cw * ch) { i -> PhotoHash.mean(r.pixels, r.w, i % cw * PhotoHash.PATCH, i / cw * PhotoHash.PATCH).toByte() })
    }

    /** No square differs by more than [PhotoHash.samePicture] would let pass. */
    private fun near(a: Print, b: Print, screens: Boolean): Boolean {
        if (a.w != b.w || a.h != b.h) return false
        val cw = a.w / PhotoHash.PATCH
        val from = PhotoHash.top(a.w, a.h, screens)
        for (i in a.means.indices) {
            if (i / cw * PhotoHash.PATCH < from) continue
            if (kotlin.math.abs((a.means[i].toInt() and 0xFF) - (b.means[i].toInt() and 0xFF)) > PhotoHash.PATCH_DIFF * 2) return false
        }
        return true
    }

    private fun open(f: MediaFile): Readable? = try {
        readable(f.path)?.let { b -> Readable(pixels(b), b.width, b.height).also { b.recycle() } }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    /** Small, but text can still be told apart. */
    private fun readable(path: String): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        val side = minOf(o.outWidth, o.outHeight)
        if (side <= 0) return null
        var sample = 1
        while (side / (sample * 2) >= READABLE_SIDE) sample *= 2
        // A very long one (a scrolling screenshot) would take too much memory twice.
        if (o.outWidth.toLong() / sample * (o.outHeight / sample) > READABLE_MAX) return null
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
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
        private val NOT_READ = Print(0, 0, ByteArray(0))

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
        private const val READABLE_SIDE = 480
        private const val READABLE_MAX = 6_000_000L
        private const val MIN_SIDE = 64
        /** Big enough to judge sharpness and exposure, still a fast thumbnail decode. */
        private const val TARGET_SIDE = 192
        private const val MAX_PIXELS = 200_000_000L
        private const val FLUSH_EVERY = 200
    }
}
