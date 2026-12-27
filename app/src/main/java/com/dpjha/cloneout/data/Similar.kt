package com.dpjha.cloneout.data

import java.util.Random
import kotlin.math.abs
import kotlin.math.ln

/*
 * Similar-photo detection: pure Kotlin (no Android types) so it can be unit-tested on the JVM.
 *
 * A photo is reduced to a small "signature":
 *  - a 512-bit difference hash (horizontal and vertical brightness gradients of a 17x17 grid),
 *    which survives resizing, recompression, mild edits and small camera movement;
 *  - a coarse 2x2 colour fingerprint, which rejects pictures that share a layout but not colours;
 *  - the upright pixel size, used for the aspect check and for picking the best copy.
 *  - a 24x24 map of what stands out from its surroundings, which is slid over the other photo's to find
 *    shots of one scene taken from a slightly different spot;
 *  - when it was taken: moments apart, a weaker likeness is enough.
 * Copies are found with locality-sensitive hashing and shots of one scene among neighbours in time, so
 * big libraries do not need an all-pairs comparison.
 */

class PhotoSignature(
    /** [PhotoHash.WORDS] longs: 256 horizontal-gradient bits, then 256 vertical-gradient bits. */
    val bits: LongArray,
    /** 2x2 cells x (red, blue) chromaticity, 5 bits each: hue layout, independent of brightness. */
    val color: Long,
    /** Upright (EXIF-corrected) pixel size of the original photo. */
    val width: Int,
    val height: Int,
    /** Detail at a fixed working size (variance of the Laplacian). Higher = sharper; compare within a group only. */
    val sharpness: Float = 0f,
    /** How far from a good exposure: 0 = well exposed, ~1 = very dark, blown out or clipped. */
    val exposure: Float = 0f,
    /** [PhotoHash.FINE] x [PhotoHash.FINE] cells of local contrast, for [PhotoHash.likeness]. Empty when there is hardly any. */
    val detail: ByteArray = NO_DETAIL,
    /** When the camera took it (from the photo itself), or 0. The file's date changes when a photo is copied. */
    val takenAt: Long = 0,
    /** Looks like a page of paper: two pages look alike at this size though they say different things. */
    val page: Boolean = false
) {
    val pixels: Long get() = width.toLong() * height

    /** [detail] at half the size, for a quick first look. */
    internal val coarse: IntArray by lazy(LazyThreadSafetyMode.PUBLICATION) { PhotoHash.halve(detail) }

    /** Only an edge or two in front of nothing much: many such pictures look alike by chance. */
    internal val plain: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) { detail.count { it > 9 || it < -9 } < PhotoHash.FINE * PhotoHash.FINE * 28 / 100 }

    private companion object {
        val NO_DETAIL = ByteArray(0)
    }
}

class SimilarCandidate(val file: MediaFile, val sig: PhotoSignature)

class SimilarPhoto(
    val file: MediaFile,
    val width: Int,
    val height: Int,
    /** Clearly blurrier than the sharpest photo of its group. */
    val blurry: Boolean = false,
    /** Ticked for the user, like every photo but the best. Only photographed documents are not: two pages look alike and say different things. */
    val sure: Boolean = true
) {
    val megapixels: Double get() = width.toDouble() * height / 1_000_000.0
}

/** What kind of look-alikes a group is, for its title. */
enum class SimilarKind { SIMILAR, BURST, FORWARDED }

/** Photos that look alike. [photos] is ordered best first; [bestPath] is the one to keep. */
data class SimilarGroup(
    val photos: List<SimilarPhoto>,
    val reason: String,
    val kind: SimilarKind = SimilarKind.SIMILAR
) {
    val best: SimilarPhoto get() = photos.first()
    val bestPath: String get() = best.file.path
    /** Space freed if everything except the best photo is cleaned. */
    val reclaimable: Long get() = photos.drop(1).sumOf { it.file.size }
    val files: List<MediaFile> get() = photos.map { it.file }
}

object PhotoHash {
    const val GRID = 17
    private const val CELLS = (GRID - 1) * (GRID - 1)      // 256 comparisons per direction
    const val WORDS = CELLS * 2 / 64                        // 8 longs = 512 bits

    /**
     * Pictures with almost no visible brightness steps (blank pages, solid colours) cannot be
     * hashed reliably, so they are left out of similar-photo matching. Out of 512 comparisons.
     */
    @JvmField var minInfo = 16
    /** Brightness difference (0..255) that counts as a visible step rather than noise. */
    private const val STEP = 4

    /**
     * Builds the signature from decoded ARGB [pixels] ([w] x [h], any size >= 17x17).
     * [orientation] is the EXIF orientation (1..8) so rotated copies of a photo still match.
     * [fullWidth]/[fullHeight] are the original file's raw pixel size (before the EXIF turn).
     */
    fun signature(
        pixels: IntArray, w: Int, h: Int,
        orientation: Int, fullWidth: Int, fullHeight: Int, takenAt: Long = 0
    ): PhotoSignature? {
        if (w <= 0 || h <= 0 || pixels.size < w * h) return null
        val turned = orientation in 5..8
        val upW = if (turned) fullHeight else fullWidth
        val upH = if (turned) fullWidth else fullHeight

        val o = orient(pixels, w, h, orientation)
        if (o.w < GRID || o.h < GRID) return null
        val p = o.pixels
        val ow = o.w
        val oh = o.h

        // 17x17 grid of average brightness.
        val grid = IntArray(GRID * GRID)
        for (gy in 0 until GRID) {
            val y0 = gy * oh / GRID
            val y1 = maxOf(y0 + 1, (gy + 1) * oh / GRID)
            for (gx in 0 until GRID) {
                val x0 = gx * ow / GRID
                val x1 = maxOf(x0 + 1, (gx + 1) * ow / GRID)
                var sum = 0L
                for (y in y0 until y1) {
                    val row = y * ow
                    for (x in x0 until x1) sum += gray(p[row + x])
                }
                grid[gy * GRID + gx] = (sum / ((y1 - y0) * (x1 - x0))).toInt()
            }
        }

        val bits = LongArray(WORDS)
        var info = 0
        var i = 0
        for (y in 0 until GRID - 1) {
            for (x in 0 until GRID - 1) {
                val g = grid[y * GRID + x]
                val right = grid[y * GRID + x + 1]
                val below = grid[(y + 1) * GRID + x]
                if (g < right) bits[i shr 6] = bits[i shr 6] or (1L shl (i and 63))
                val j = CELLS + i
                if (g < below) bits[j shr 6] = bits[j shr 6] or (1L shl (j and 63))
                if (abs(g - right) >= STEP) info++
                if (abs(g - below) >= STEP) info++
                i++
            }
        }
        if (info < minInfo) return null

        // 2x2 hue fingerprint: red and blue share of each quadrant (gain-independent).
        var color = 0L
        for (cy in 0..1) {
            val y0 = cy * oh / 2
            val y1 = (cy + 1) * oh / 2
            for (cx in 0..1) {
                val x0 = cx * ow / 2
                val x1 = (cx + 1) * ow / 2
                var r = 0L; var g = 0L; var b = 0L
                for (y in y0 until y1) {
                    val row = y * ow
                    for (x in x0 until x1) {
                        val c = flatten(p[row + x])
                        r += (c shr 16) and 0xFF
                        g += (c shr 8) and 0xFF
                        b += c and 0xFF
                    }
                }
                val total = r + g + b
                // Near-black quadrants have no reliable hue: treat them as neutral.
                val cr = if (total < 3 * 24L * ((y1 - y0) * (x1 - x0)).coerceAtLeast(1)) 10L else minOf(31L, r * 32 / total)
                val cb = if (total < 3 * 24L * ((y1 - y0) * (x1 - x0)).coerceAtLeast(1)) 10L else minOf(31L, b * 32 / total)
                val shift = (cy * 2 + cx) * 10
                color = color or (cr shl shift) or (cb shl (shift + 5))
            }
        }
        val (sharp, expo) = quality(p, ow, oh)
        return PhotoSignature(bits, color, upW, upH, sharp, expo, detail(p, ow, oh), takenAt, isPage(p, ow, oh))
    }

    /** Cells per side of [PhotoSignature.detail]. */
    const val FINE = 24
    /** How far two shots may be moved against each other, in cells: an eighth of the picture. */
    private const val SHIFT = 3
    /** Less local contrast than this (of 255) is noise, not a scene. */
    private const val MIN_CONTRAST = 1.5f

    /**
     * What stands out from its surroundings, cell by cell: edges and objects, not the overall light. That is what stays
     * when the light, the exposure or the compression changes, and what tells two bright-sky-over-dark-ground pictures apart.
     */
    private fun detail(p: IntArray, w: Int, h: Int): ByteArray {
        val g = FloatArray(FINE * FINE)
        for (cy in 0 until FINE) {
            val y0 = cy * h / FINE
            val y1 = maxOf(y0 + 1, (cy + 1) * h / FINE)
            for (cx in 0 until FINE) {
                val x0 = cx * w / FINE
                val x1 = maxOf(x0 + 1, (cx + 1) * w / FINE)
                var sum = 0L
                for (y in y0 until minOf(y1, h)) for (x in x0 until minOf(x1, w)) sum += gray(p[y * w + x])
                g[cy * FINE + cx] = sum.toFloat() / ((y1 - y0) * (x1 - x0))
            }
        }
        val d = FloatArray(g.size)
        var power = 0.0
        for (cy in 0 until FINE) for (cx in 0 until FINE) {
            var sum = 0f
            var n = 0
            for (y in maxOf(0, cy - 2)..minOf(FINE - 1, cy + 2)) for (x in maxOf(0, cx - 2)..minOf(FINE - 1, cx + 2)) { sum += g[y * FINE + x]; n++ }
            val v = g[cy * FINE + cx] - sum / n
            d[cy * FINE + cx] = v
            power += v * v
        }
        val spread = kotlin.math.sqrt(power / d.size).toFloat()
        if (spread < MIN_CONTRAST) return ByteArray(0)
        return ByteArray(d.size) { (d[it] / spread * 32f).coerceIn(-127f, 127f).toInt().toByte() }
    }

    /** Writing: this much of the bright part changes this much from one pixel to the next. A white wall or a bright sky is smooth. */
    private const val WRITING_STEP = 10
    private const val WRITING_SHARE = 0.03f

    /** Half of the picture or more is bright and without colour, and there is something written on it. */
    private fun isPage(p: IntArray, w: Int, h: Int): Boolean {
        var paper = 0
        var writing = 0
        for (y in 0 until h - 1) for (x in 0 until w - 1) {
            val c = flatten(p[y * w + x])
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val hi = maxOf(r, g, b)
            if (hi > 140 && hi - minOf(r, g, b) < hi / 5) {
                paper++
                val v = gray(c)
                if (abs(v - gray(p[y * w + x + 1])) >= WRITING_STEP || abs(v - gray(p[(y + 1) * w + x])) >= WRITING_STEP) writing++
            }
        }
        return paper * 2 >= w * h && writing >= paper * WRITING_SHARE
    }

    private const val HALF = FINE / 2

    internal fun halve(d: ByteArray): IntArray {
        if (d.size != FINE * FINE) return IntArray(0)
        return IntArray(HALF * HALF) {
            val i = it / HALF * 2 * FINE + it % HALF * 2
            d[i] + d[i + 1] + d[i + FINE] + d[i + FINE + 1]
        }
    }

    /** Below this at half size, the full comparison never ends in a match. */
    private const val COARSE_MIN = 0.35f

    /**
     * How alike two photos are, 0..1, at the best fit when one is moved over the other a little: nobody holds the
     * camera at exactly the same spot twice. 0 when they are clearly different, or have too little in them to say.
     */
    fun likeness(a: PhotoSignature, b: PhotoSignature): Float {
        val p = a.coarse
        val q = b.coarse
        if (p.isEmpty() || q.isEmpty()) return 0f
        var best = 0f
        var bx = 0
        var by = 0
        for (dy in -2..2) for (dx in -2..2) {
            val v = fit(HALF, dx, dy) { i, j -> p[i] to2 q[j] }
            if (v > best) { best = v; bx = dx * 2; by = dy * 2 }
        }
        if (best < COARSE_MIN) return 0f
        best = 0f
        val u = a.detail
        val v = b.detail
        for (dy in maxOf(-SHIFT, by - 1)..minOf(SHIFT, by + 1)) for (dx in maxOf(-SHIFT, bx - 1)..minOf(SHIFT, bx + 1)) {
            best = maxOf(best, fit(FINE, dx, dy) { i, j -> u[i].toInt() to2 v[j].toInt() })
        }
        return best
    }

    /** Two ints in one long, so the inner loop below makes no objects. */
    @Suppress("NOTHING_TO_INLINE")
    private inline infix fun Int.to2(o: Int): Long = (toLong() shl 32) or (o.toLong() and 0xFFFFFFFFL)

    /** Correlation of two maps of [n] x [n] where they overlap when one is moved by [dx], [dy]. */
    private inline fun fit(n: Int, dx: Int, dy: Int, at: (Int, Int) -> Long): Float {
        var pq = 0L
        var pp = 0L
        var qq = 0L
        for (y in maxOf(0, -dy) until minOf(n, n - dy)) {
            val i = y * n
            val j = (y + dy) * n + dx
            for (x in maxOf(0, -dx) until minOf(n, n - dx)) {
                val two = at(i + x, j + x)
                val u = (two shr 32).toInt()
                val v = two.toInt()
                pq += u * v
                pp += u * u
                qq += v * v
            }
        }
        return if (pq <= 0 || pp == 0L || qq == 0L) 0f else (pq / kotlin.math.sqrt(pp.toDouble() * qq)).toFloat()
    }

    /** Side of the square the picture is pooled to before measuring detail, so sizes compare fairly. */
    private const val Q = 160

    /**
     * Sharpness (variance of the Laplacian) and exposure penalty, measured on the picture pooled to
     * [Q]x[Q] (or smaller when the thumbnail is smaller). Used only to rank photos inside one group.
     */
    private fun quality(p: IntArray, w: Int, h: Int): Pair<Float, Float> {
        val qw = minOf(Q, w)
        val qh = minOf(Q, h)
        val g = FloatArray(qw * qh)
        for (qy in 0 until qh) {
            val y0 = qy * h / qh
            val y1 = maxOf(y0 + 1, (qy + 1) * h / qh)
            for (qx in 0 until qw) {
                val x0 = qx * w / qw
                val x1 = maxOf(x0 + 1, (qx + 1) * w / qw)
                var sum = 0L
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) sum += gray(p[row + x])
                }
                g[qy * qw + qx] = sum.toFloat() / ((y1 - y0) * (x1 - x0))
            }
        }
        var mean = 0.0
        var clipped = 0
        for (v in g) {
            mean += v
            if (v < 8f || v > 247f) clipped++
        }
        mean /= g.size
        val exposure = (abs(mean - 118.0) / 118.0 * 0.7 + clipped.toDouble() / g.size * 1.5).toFloat()

        if (qw < 3 || qh < 3) return 0f to exposure
        var s = 0.0
        var s2 = 0.0
        var n = 0
        for (y in 1 until qh - 1) {
            for (x in 1 until qw - 1) {
                val i = y * qw + x
                val lap = 4 * g[i] - g[i - 1] - g[i + 1] - g[i - qw] - g[i + qw]
                s += lap
                s2 += lap * lap
                n++
            }
        }
        val m = s / n
        return (s2 / n - m * m).toFloat() to exposure
    }

    /** Side of the squares two pictures are compared by, and how much one may differ (of 255): compression does, a digit does more. */
    const val PATCH = 8
    const val PATCH_DIFF = 3
    /** The part of a screen with the clock and the battery, of its height. */
    private const val STATUS_BAR = 0.05f

    /** Where comparing starts. */
    internal fun top(w: Int, h: Int, screen: Boolean): Int = if (screen && h > w) (h * STATUS_BAR).toInt() else 0

    /** How bright one square is. */
    internal fun mean(p: IntArray, w: Int, x: Int, y: Int): Int {
        var sum = 0
        for (yy in y until y + PATCH) for (i in yy * w + x until yy * w + x + PATCH) sum += gray(p[i])
        return sum / (PATCH * PATCH)
    }

    /**
     * Whether two decoded pictures of [w] x [h] show the same everywhere, down to a digit in a line of text. For screens the
     * status bar doesn't count ([screen]): the clock is what differs when the same page was captured twice.
     */
    fun samePicture(a: IntArray, b: IntArray, w: Int, h: Int, screen: Boolean): Boolean {
        if (w < PATCH || h < PATCH || a.size < w * h || b.size < w * h) return false
        // Half a patch apart, so nothing can hide on the edge between two.
        val step = PATCH / 2
        var y = top(w, h, screen)
        while (y + PATCH <= h) {
            var x = 0
            while (x + PATCH <= w) {
                var diff = 0
                for (yy in y until y + PATCH) for (i in yy * w + x until yy * w + x + PATCH) {
                    val p = flatten(a[i])
                    val q = flatten(b[i])
                    diff += abs(((p shr 16) and 0xFF) - ((q shr 16) and 0xFF)) + abs(((p shr 8) and 0xFF) - ((q shr 8) and 0xFF)) + abs((p and 0xFF) - (q and 0xFF))
                }
                if (diff > PATCH_DIFF * PATCH * PATCH * 3) return false
                x += step
            }
            y += step
        }
        return true
    }

    fun hamming(a: PhotoSignature, b: PhotoSignature): Int {
        var d = 0
        for (i in 0 until WORDS) d += java.lang.Long.bitCount(a.bits[i] xor b.bits[i])
        return d
    }

    /** Sum of differences of the 2x2 hue fingerprint (0 = same hues). */
    fun colorDistance(a: Long, b: Long): Int {
        var d = 0
        for (i in 0 until 8) {
            val sh = i * 5
            d += abs(((a shr sh) and 31L).toInt() - ((b shr sh) and 31L).toInt())
        }
        return d
    }

    /** Same shape and about the same colours. Without that, no likeness counts. */
    fun comparable(a: PhotoSignature, b: PhotoSignature, colours: Int = 10): Boolean =
        colorDistance(a.color, b.color) <= colours &&
            abs(ln(a.width.toDouble() / a.height / (b.width.toDouble() / b.height))) <= MAX_ASPECT

    private const val MAX_ASPECT = 0.10

    private fun gray(argb: Int): Int {
        val c = flatten(argb)
        return (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
    }

    /** Transparent pixels are shown over white, like a gallery would. */
    private fun flatten(argb: Int): Int {
        val a = argb ushr 24
        if (a == 255) return argb
        val r = ((argb shr 16) and 0xFF) * a / 255 + (255 - a)
        val g = ((argb shr 8) and 0xFF) * a / 255 + (255 - a)
        val b = (argb and 0xFF) * a / 255 + (255 - a)
        return (r shl 16) or (g shl 8) or b
    }

    private class Oriented(val pixels: IntArray, val w: Int, val h: Int)

    /** Rotates/flips so the picture is upright, following the EXIF orientation values. */
    private fun orient(src: IntArray, w: Int, h: Int, orientation: Int): Oriented {
        if (orientation !in 2..8) return Oriented(src, w, h)
        val swap = orientation >= 5
        val nw = if (swap) h else w
        val nh = if (swap) w else h
        val out = IntArray(nw * nh)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx: Int
                val dy: Int
                when (orientation) {
                    2 -> { dx = w - 1 - x; dy = y }
                    3 -> { dx = w - 1 - x; dy = h - 1 - y }
                    4 -> { dx = x; dy = h - 1 - y }
                    5 -> { dx = y; dy = x }
                    6 -> { dx = h - 1 - y; dy = x }
                    7 -> { dx = h - 1 - y; dy = w - 1 - x }
                    else -> { dx = y; dy = w - 1 - x }
                }
                out[dy * nw + dx] = src[y * w + x]
            }
        }
        return Oriented(out, nw, nh)
    }
}

/** A look at two screens or pages big enough to read them: small, they all look alike. */
interface CloseLook {
    /** These are going to be compared. */
    fun prepare(files: List<MediaFile>) {}
    fun same(a: MediaFile, b: MediaFile): Boolean
}

object SimilarGrouper {

    private const val TABLES = 24
    private const val KEY_BITS = 12
    /** Buckets bigger than this (flat, near-identical-hash images) are compared in a sliding window. */
    private const val BUCKET_CAP = 300

    /** Bit positions (0 until 512) sampled by each LSH table. Fixed seed, so results are repeatable. */
    private val tablePositions: Array<IntArray> by lazy {
        val rnd = Random(20240607L)
        Array(TABLES) {
            val all = IntArray(PhotoHash.WORDS * 64) { i -> i }
            for (i in all.indices.reversed()) {
                val j = rnd.nextInt(i + 1)
                val t = all[i]; all[i] = all[j]; all[j] = t
            }
            all.copyOf(KEY_BITS)
        }
    }

    /** Likeness that makes two photos similar: whenever they were taken, within the hour, and moments apart. */
    private const val ANY_TIME = 0.85f
    private const val SAME_HOUR = 0.70f
    private const val SAME_MOMENT = 0.60f
    /** Two captures of one screen differ by the clock, if at all. */
    private const val SAME_SCREEN = 0.97f
    /** Pages share their layout whatever they say. */
    private const val SAME_LAYOUT = 0.92f
    /** Hardly anything in the picture to compare: the plain hash has to be this close, of 512. */
    private const val PLAIN_BITS = 32
    private const val PLAIN_COLOURS = 4
    /** Noise in plain areas (sky, walls) flips many bits between two copies of one photo. */
    private const val COPY_BITS = 150
    private const val MOMENT_MS = 60_000L
    private const val HOUR_MS = 3_600_000L
    /** Shots after this many others are a different scene. */
    private const val NEIGHBOURS = 30

    private fun time(c: SimilarCandidate) = if (c.sig.takenAt > 0) c.sig.takenAt else c.file.dateModified

    internal fun isScreen(f: MediaFile) = f.name.startsWith("Screenshot", true) || FileFinder.isScreenshot(f)
    private fun screen(c: SimilarCandidate) = isScreen(c.file)

    /** How alike two photos are if that is enough to call them similar, otherwise 0. */
    internal fun match(a: SimilarCandidate, b: SimilarCandidate): Float {
        if (a.sig.plain || b.sig.plain) {
            return if (PhotoHash.comparable(a.sig, b.sig, PLAIN_COLOURS) && PhotoHash.hamming(a.sig, b.sig) <= PLAIN_BITS &&
                (a.sig.detail.isEmpty() && b.sig.detail.isEmpty() || PhotoHash.likeness(a.sig, b.sig) >= SAME_LAYOUT)) 1f else 0f
        }
        val apart = abs(time(a) - time(b))
        // The light can change between two shots; two copies have the same.
        if (!PhotoHash.comparable(a.sig, b.sig, if (apart <= MOMENT_MS) 14 else 10)) return 0f
        val need = when {
            screen(a) || screen(b) -> SAME_SCREEN
            a.sig.page && b.sig.page -> SAME_LAYOUT
            apart <= MOMENT_MS -> SAME_MOMENT
            apart <= HOUR_MS -> SAME_HOUR
            else -> ANY_TIME
        }
        val v = PhotoHash.likeness(a.sig, b.sig)
        return if (v >= need) v else 0f
    }

    /** Without a [look], screens are left out: what they say can't be compared. */
    fun group(candidates: List<SimilarCandidate>, look: CloseLook? = null): List<SimilarGroup> {
        val n = candidates.size
        if (n < 2) return emptyList()
        val sigs = Array(n) { candidates[it].sig }
        val uf = IntArray(n) { it }

        fun find(x: Int): Int {
            var r = x
            while (uf[r] != r) r = uf[r]
            var c = x
            while (uf[c] != r) { val nx = uf[c]; uf[c] = r; c = nx }
            return r
        }

        fun tryJoin(a: Int, b: Int) {
            if (find(a) != find(b) && match(candidates[a], candidates[b]) > 0f) uf[find(a)] = find(b)
        }

        // Candidate pairs: photos that agree on all sampled bits of at least one table.
        val keys = IntArray(n)
        val counts = IntArray((1 shl KEY_BITS) + 1)
        for (positions in tablePositions) {
            java.util.Arrays.fill(counts, 0)
            for (i in 0 until n) {
                var key = 0
                val s = sigs[i]
                for (k in 0 until KEY_BITS) {
                    val pos = positions[k]
                    val bit = (s.bits[pos shr 6] ushr (pos and 63)) and 1L
                    key = (key shl 1) or bit.toInt()
                }
                keys[i] = key
                counts[key + 1]++
            }
            for (k in 1 until counts.size) counts[k] += counts[k - 1]
            val start = counts.copyOf()
            val order = IntArray(n)
            val fill = counts.copyOf()
            for (i in 0 until n) order[fill[keys[i]]++] = i

            for (bucket in 0 until (1 shl KEY_BITS)) {
                val from = start[bucket]
                val to = start[bucket + 1]
                val m = to - from
                if (m < 2) continue
                for (a in from until to) {
                    val last = if (m <= BUCKET_CAP) to else minOf(to, a + 1 + BUCKET_CAP)
                    for (b in a + 1 until last) {
                        // A shared key is often chance: a glance at the whole hash settles most of those.
                        if (PhotoHash.hamming(sigs[order[a]], sigs[order[b]]) <= COPY_BITS) tryJoin(order[a], order[b])
                    }
                }
            }
        }

        // Shots of one scene: moved too far for the hash, but near each other in time.
        val byTime = (0 until n).sortedBy { time(candidates[it]) }
        for (x in byTime.indices) {
            val a = byTime[x]
            for (y in x + 1 until minOf(n, x + 1 + NEIGHBOURS)) {
                val b = byTime[y]
                if (time(candidates[b]) - time(candidates[a]) > HOUR_MS) break
                tryJoin(a, b)
            }
        }

        // Components -> groups. In a chain (A~B, B~C but A!~C) every member must resemble the best photo, as all but that
        // one are ticked. One that only resembles another member is left out.
        val components = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) components.getOrPut(find(i)) { ArrayList() }.add(i)

        look?.prepare(components.values.filter { it.size > 1 }.flatten().map { candidates[it] }.filter { readFirst(it) }.map { it.file })
        fun same(a: Int, b: Int) = look?.same(candidates[a].file, candidates[b].file) == true
        /** Nothing to go by, or screens: only when a close look finds no difference. */
        fun alike(a: Int, b: Int) = match(candidates[a], candidates[b]) > 0f &&
            (!(screen(candidates[a]) || screen(candidates[b]) || blank(candidates[a]) || blank(candidates[b])) || same(a, b))

        val groups = ArrayList<SimilarGroup>()
        for (members in components.values) {
            if (members.size < 2) continue
            var remaining: List<Int> = members.sortedWith(bestFirst(candidates))
            while (remaining.isNotEmpty()) {
                val anchor = remaining.first()
                val (taken, rest) = remaining.partition { it == anchor || alike(anchor, it) }
                if (taken.size >= 2) groups += build(taken.map { candidates[it] }) { a, b -> look?.same(a, b) == true }
                remaining = rest
            }
        }
        return groups.sortedByDescending { it.reclaimable }
    }

    private const val BURST_SPAN_MS = 60_000L

    private fun bestFirst(c: List<SimilarCandidate>): Comparator<Int> =
        Comparator { a, b -> compareBest(c[a], c[b]) }

    /** Higher resolution, then bigger file (less compressed), then older (more likely the original). */
    private fun compareBest(a: SimilarCandidate, b: SimilarCandidate): Int {
        var r = b.sig.pixels.compareTo(a.sig.pixels)
        if (r != 0) return r
        r = b.file.size.compareTo(a.file.size)
        if (r != 0) return r
        r = a.file.dateModified.compareTo(b.file.dateModified)
        if (r != 0) return r
        return a.file.path.compareTo(b.file.path)
    }

    private fun blank(c: SimilarCandidate) = c.sig.detail.isEmpty()
    private fun readFirst(c: SimilarCandidate) = screen(c) || c.sig.page || blank(c)

    /** Where a photo lives: camera originals beat chat downloads, forwards and screenshots. */
    private fun origin(f: MediaFile): Double {
        val p = f.folder.lowercase()
        return when {
            p.startsWith("dcim/camera") || p == "dcim" || p.startsWith("dcim/100") -> 1.0
            p.contains("whatsapp") || p.contains("telegram") || p.contains("download") ||
                p.contains("screenshot") || p.contains("/sent") -> 0.0
            else -> 0.5
        }
    }

    private fun isChat(f: MediaFile): Boolean {
        val p = f.folder.lowercase()
        return p.contains("whatsapp") || p.contains("telegram")
    }

    /**
     * Picks the photo to keep by overall quality, relative to the rest of the group:
     * full resolution first, then sharpness (no motion blur or missed focus), exposure, where it lives
     * (camera beats chat copies) and least compression. Ties go to the oldest copy.
     */
    private fun build(members: List<SimilarCandidate>, same: (MediaFile, MediaFile) -> Boolean): SimilarGroup {
        val maxPix = members.maxOf { it.sig.pixels }.coerceAtLeast(1L)
        val maxSharp = members.maxOf { it.sig.sharpness }
        val maxSize = members.maxOf { it.file.size }.coerceAtLeast(1L)
        fun score(c: SimilarCandidate): Double {
            val res = if (c.sig.pixels >= maxPix * 0.9) 1.0 else c.sig.pixels.toDouble() / maxPix
            val sharp = if (maxSharp <= 0f) 1.0 else (c.sig.sharpness / maxSharp).toDouble()
            val expo = 1.0 - minOf(1.0, c.sig.exposure.toDouble())
            return res * 3.0 + sharp * 2.0 + expo * 1.0 + origin(c.file) * 0.5 + c.file.size.toDouble() / maxSize * 0.5
        }
        val scores = members.associateWith { score(it) }
        val sorted = members.sortedWith { a, b ->
            val r = scores.getValue(b).compareTo(scores.getValue(a))
            if (r != 0) r else compareBest(a, b)
        }
        val best = sorted.first()
        val rest = sorted.drop(1)
        val reason = when {
            best.sig.pixels > rest.maxOf { it.sig.pixels } * 1.05 ->
                "Highest resolution · ${best.sig.width}×${best.sig.height}"
            maxSharp > 0f && best.sig.sharpness >= rest.maxOf { it.sig.sharpness } * 1.15f -> "Sharpest shot"
            best.sig.exposure + 0.1f < rest.minOf { it.sig.exposure } -> "Best exposure"
            origin(best.file) > rest.maxOf { origin(it.file) } -> "Original from your camera"
            best.file.size > rest.maxOf { it.file.size } -> "Best quality · least compressed"
            else -> "Oldest · likely the original"
        }
        val times = members.map { time(it) }
        val kind = when {
            members.any { isChat(it.file) } && members.any { !isChat(it.file) } -> SimilarKind.FORWARDED
            members.all { isChat(it.file) } && members.map { it.file.folder }.distinct().size > 1 -> SimilarKind.FORWARDED
            members.size >= 3 && members.map { it.file.folder }.distinct().size == 1 &&
                times.max() - times.min() <= BURST_SPAN_MS -> SimilarKind.BURST
            else -> SimilarKind.SIMILAR
        }
        return SimilarGroup(
            sorted.map {
                SimilarPhoto(
                    it.file, it.sig.width, it.sig.height,
                    blurry = maxSharp > 0f && it.sig.sharpness < maxSharp * 0.5f,
                    sure = it === best || !(best.sig.page && it.sig.page) || same(best.file, it.file)
                )
            },
            reason,
            kind
        )
    }
}
