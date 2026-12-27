package com.dpjha.cloneout.data

import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Walks shared storage and finds byte-identical files of any type, using a small pool of
 * parallel workers so large libraries scan quickly without overheating the phone.
 *
 * Pipeline (each stage only keeps what the previous stage could not rule out):
 *  1. List files in parallel (one worker per top-level folder at a time).
 *  2. Group by exact size.
 *  3. Hash 3 samples (start, middle, end) of every same-size file, in parallel.
 *  4. Full SHA-256 only for files whose samples still match, with byte-based progress.
 *
 * Requires all-files access (MANAGE_EXTERNAL_STORAGE on Android 11+,
 * READ/WRITE_EXTERNAL_STORAGE below).
 */
class DuplicateScanner(
    /** Remembers hashes between scans, so files that haven't changed are not read again. */
    private val cache: FileHashCache? = null,
    private val parallelism: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
) {

    // Filters for the scan in progress (set at the start of scan()).
    @Volatile private var kinds: Set<FileKind> = FileKind.entries.toSet()
    @Volatile private var minBytes: Long = 1024L

    /**
     * @param kinds which file types to include
     * @param minBytes ignore files smaller than this
     * @param lister lists the files instead of walking folders (media-only mode uses MediaStore)
     */
    suspend fun scan(
        kinds: Set<FileKind>,
        minBytes: Long,
        lister: (suspend () -> List<MediaFile>)? = null,
        onProgress: (ScanProgress) -> Unit
    ): ScanResult =
        withContext(Dispatchers.IO) {
            this@DuplicateScanner.kinds = kinds
            this@DuplicateScanner.minBytes = minBytes
            val root = Environment.getExternalStorageDirectory()

            // Stage 1: list files.
            onProgress(ScanProgress("Listing files…"))
            val all = lister?.invoke() ?: listFiles(root)
            onProgress(ScanProgress("Found ${all.size} files"))
            val images = all.filter { it.kind == FileKind.IMAGE }
            val known = cache?.let { c -> runCatching { c.loadAll() }.getOrDefault(HashMap()) } ?: HashMap()
            val groups = findDuplicates(all, known, verify = true, onProgress = onProgress).filter { it.kind in kinds }
            if (cache != null && lister == null && kinds.containsAll(USUAL_KINDS)) {
                // Only a full scan of everything knows which remembered files are gone.
                cache.pruneMissing(known.keys, all.mapTo(HashSet()) { it.path })
            }
            ScanResult(groups, images)
        }

    /**
     * Stages 2-4 on an existing list. With [verify] = false the sampled hash decides (used by the weekly
     * background check, which only needs a good estimate and must not read whole videos).
     */
    suspend fun findDuplicates(
        all: List<MediaFile>,
        known: Map<String, FileHashCache.Entry>,
        verify: Boolean,
        onProgress: (ScanProgress) -> Unit = {}
    ): List<DuplicateGroup> =
        withContext(Dispatchers.IO) {
            // Stage 2: only files with exactly the same size can be duplicates.
            val candidates = all.groupBy { it.size }.filter { it.value.size > 1 }.values.flatten()
            if (candidates.isEmpty()) return@withContext emptyList()

            val fresh = java.util.concurrent.ConcurrentHashMap<String, FileHashCache.Entry>()
            fun cached(f: MediaFile): FileHashCache.Entry? =
                known[f.path]?.takeIf { it.size == f.size && it.modifiedSec == FileHashCache.sec(f.dateModified) }

            // Stage 3: sampled hashes in parallel (remembered ones are not read again).
            val sampleProgress = Reporter("Comparing files…", candidates.size.toLong(), false, onProgress)
            val samples = parallelMap(candidates) { file ->
                val hit = cached(file)
                val s = if (hit != null) Sample(hit.sample, hit.complete) else sampleHash(File(file.path), file.size)?.also {
                    fresh[file.path] = FileHashCache.Entry(
                        file.size, FileHashCache.sec(file.dateModified), it.hash, it.complete, if (it.complete) it.hash else null
                    )
                }
                sampleProgress.add(1)
                s
            }
            sampleProgress.finish()

            val confirmed = mutableListOf<DuplicateGroup>()
            val needFullCheck = mutableListOf<List<MediaFile>>()

            candidates.indices
                .filter { samples[it] != null }
                .groupBy { "${candidates[it].size}:${samples[it]!!.hash}" }
                .values
                .forEach { idxs ->
                    if (idxs.size < 2) return@forEach
                    val files = idxs.map { candidates[it] }
                    // Small files were hashed completely already, so the match is final.
                    if (samples[idxs.first()]!!.complete) {
                        confirmed += DuplicateGroup(files.first().size, files)
                    } else {
                        needFullCheck += files
                    }
                }

            // Without verification the sampled match is taken as it is.
            if (!verify) {
                needFullCheck.forEach { confirmed += DuplicateGroup(it.first().size, it) }
                needFullCheck.clear()
            }

            // Stage 4: full hash for the remaining matches, progress measured in bytes.
            if (needFullCheck.isNotEmpty()) {
                val toVerify = needFullCheck.flatten()
                val fullProgress = Reporter(
                    "Verifying matches…", toVerify.sumOf { it.size }, true, onProgress
                )
                val hashes = parallelMap(toVerify) { file ->
                    val hit = cached(file)?.full
                    if (hit != null) {
                        fullProgress.add(file.size)
                        hit
                    } else {
                        fullHash(File(file.path)) { fullProgress.add(it.toLong()) }?.also { h ->
                            val base = fresh[file.path] ?: cached(file)
                            if (base != null) fresh[file.path] = FileHashCache.Entry(base.size, base.modifiedSec, base.sample, base.complete, h)
                        }
                    }
                }
                fullProgress.finish()

                val hashByPath = toVerify.indices
                    .associate { toVerify[it].path to hashes[it] }
                for (group in needFullCheck) {
                    group.filter { hashByPath[it.path] != null }
                        .groupBy { hashByPath[it.path] }
                        .values
                        .forEach { same ->
                            if (same.size >= 2) confirmed += DuplicateGroup(same.first().size, same)
                        }
                }
            }

            cache?.putAll(fresh.entries.map { it.key to it.value })
            // What can go comes first; groups with nothing picked follow, like in the cloud.
            confirmed.map { it.withSharedKind() }
                .sortedWith(compareBy<DuplicateGroup> { it.unknownType }.thenByDescending { it.reclaimable })
        }

    /** Exact-duplicate groups, plus every photo that was listed (reused for similar-photo matching). */
    class ScanResult(val groups: List<DuplicateGroup>, val images: List<MediaFile>)

    // ---- Listing ----

    private suspend fun listFiles(root: File): List<MediaFile> {
        val rootPath = root.absolutePath
        val children = root.listFiles()?.toList() ?: return emptyList()
        // /Android is skipped, except WhatsApp's media, which newer phones keep under Android/media:
        // forwarded photos and videos are among the most common duplicates.
        val whatsApp = WHATSAPP_ANDROID_MEDIA.map { File(root, it) }.filter { it.isDirectory }
        // Each top-level entry is a unit of work, so big folders (DCIM, Download…) run side by side.
        return parallelMap(children + whatsApp) { child -> walk(child, rootPath) }.flatten()
    }

    private suspend fun walk(child: File, rootPath: String): List<MediaFile> {
        if (child.isFile) return listOfNotNull(toMediaFile(child, rootPath))
        if (!shouldEnter(child, rootPath)) return emptyList()

        val out = mutableListOf<MediaFile>()
        var visited = 0
        child.walkTopDown()
            .onEnter { shouldEnter(it, rootPath) }
            .forEach { f ->
                if (++visited % 256 == 0) currentCoroutineContext().ensureActive()
                if (f.isFile) toMediaFile(f, rootPath)?.let { out += it }
            }
        return out
    }

    /** Skips hidden folders, app-private data under /Android, our own trash, and WhatsApp's chat backups. */
    private fun shouldEnter(dir: File, rootPath: String): Boolean =
        !dir.name.startsWith(".") &&
            dir.absolutePath != "$rootPath/Android" &&
            dir.absolutePath != "$rootPath/${Trash.DIR_NAME}" &&
            !isChatBackupDir(dir)

    private fun toMediaFile(f: File, rootPath: String): MediaFile? {
        if (f.name.startsWith(".")) return null
        val kind = kindOf(f.extension)
        if (!wanted(kind, f.name, kinds)) return null
        val size = f.length()
        if (size < minBytes) return null
        return MediaFile(
            path = f.absolutePath,
            name = f.name,
            size = size,
            kind = kind,
            dateModified = f.lastModified(),
            folder = f.parentFile?.absolutePath?.removePrefix(rootPath)?.trimStart('/') ?: ""
        )
    }

    // ---- Hashing ----

    private data class Sample(val hash: String, val complete: Boolean)

    /** Hash of start + middle + end. For small files this is a full hash (complete = true). */
    private suspend fun sampleHash(file: File, size: Long): Sample? {
        if (size <= 3 * SAMPLE_BYTES) {
            return fullHash(file, null)?.let { Sample(it, true) }
        }
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(SAMPLE_BYTES.toInt())
                val offsets = longArrayOf(0, size / 2 - SAMPLE_BYTES / 2, size - SAMPLE_BYTES)
                for (offset in offsets) {
                    currentCoroutineContext().ensureActive()
                    raf.seek(offset)
                    raf.readFully(buf)
                    digest.update(buf)
                }
            }
            Sample(digest.digest().toHex(), false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun fullHash(file: File, onBytes: ((Int) -> Unit)?): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
                onBytes?.invoke(n)
            }
        }
        digest.digest().toHex()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    // ---- Parallelism ----

    /**
     * Runs [transform] over [items] with a fixed number of workers pulling from a shared
     * counter. Memory stays flat (no coroutine per item) and slow items don't block others.
     */
    private suspend fun <T, R> parallelMap(items: List<T>, transform: suspend (T) -> R): List<R> {
        val results = arrayOfNulls<Any?>(items.size)
        val next = AtomicInteger(0)
        coroutineScope {
            repeat(parallelism) {
                launch(Dispatchers.IO) {
                    while (true) {
                        val i = next.getAndIncrement()
                        if (i >= items.size) break
                        results[i] = transform(items[i])
                    }
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return results.toList() as List<R>
    }

    /** Thread-safe progress counter that publishes at most ~5 updates per second. */
    private class Reporter(
        private val message: String,
        private val total: Long,
        private val isBytes: Boolean,
        private val sink: (ScanProgress) -> Unit
    ) {
        private val done = AtomicLong(0)
        private val lastEmit = AtomicLong(0)

        fun add(amount: Long) {
            val d = done.addAndGet(amount)
            val now = System.nanoTime() / 1_000_000
            val prev = lastEmit.get()
            if (now - prev >= 200 && lastEmit.compareAndSet(prev, now)) {
                sink(ScanProgress(message, d, total, isBytes))
            }
        }

        fun finish() = sink(ScanProgress(message, total, total, isBytes))
    }

    private fun kindOf(ext: String): FileKind = kindOfExtension(ext)

    companion object {
        /**
         * A file without an extension may be a document WhatsApp saved that way. It is compared, and shown only when it
         * is a copy of a file of a wanted type.
         */
        fun wanted(kind: FileKind, name: String, kinds: Set<FileKind>): Boolean =
            kind in kinds || kind == FileKind.OTHER && FileKind.DOCUMENT in kinds && name.substringAfterLast('.', "").isEmpty()

        const val SAMPLE_BYTES = 64L * 1024
        val WHATSAPP_ANDROID_MEDIA = listOf("Android/media/com.whatsapp", "Android/media/com.whatsapp.w4b")

        /** WhatsApp's Databases / Backups folders hold chat backups: never offer them for cleaning. */
        fun isChatBackupDir(dir: File): Boolean =
            (dir.name == "Databases" || dir.name == "Backups") && dir.absolutePath.contains("/WhatsApp")
    }
}
