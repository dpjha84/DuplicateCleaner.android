package com.dpjha.cloneout.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.dpjha.cloneout.ui.whyNotTicked
import java.util.Random

/** Which photos count as similar, and which of them are ticked for the user. */
class SimilarTest {
    private val w = 320
    private val h = 240

    /** A made-up scene of shapes, seen from [dx], [dy] pixels to the side, in more or less light, with camera noise. */
    private fun scene(seed: Long, dx: Int = 0, dy: Int = 0, light: Double = 1.0, noise: Int = 3): IntArray {
        val r = Random(seed)
        val px = IntArray(w * h) { i -> rgb(90 + (i / w) / 4, 110 + (i / w) / 5, 130) }
        repeat(40) {
            val x = r.nextInt(w + 120) - 60 + dx
            val y = r.nextInt(h + 120) - 60 + dy
            val bw = 15 + r.nextInt(60)
            val bh = 15 + r.nextInt(60)
            val c = rgb(30 + r.nextInt(200), 30 + r.nextInt(200), 30 + r.nextInt(200))
            for (yy in maxOf(0, y) until minOf(h, y + bh)) for (xx in maxOf(0, x) until minOf(w, x + bw)) px[yy * w + xx] = c
        }
        return camera(px, seed * 31 + dx, light, noise)
    }

    private fun camera(px: IntArray, seed: Long, light: Double, noise: Int): IntArray {
        val n = Random(seed)
        return IntArray(px.size) { i ->
            val d = n.nextInt(noise * 2 + 1) - noise
            fun f(s: Int) = (((px[i] shr s) and 0xFF) * light + d).toInt().coerceIn(0, 255)
            rgb(f(16), f(8), f(0))
        }
    }

    /** Lines of "text" on white paper. */
    private fun page(seed: Long): IntArray {
        val r = Random(seed)
        val px = IntArray(w * h) { rgb(235, 235, 232) }
        for (line in 0 until 14) {
            val end = 60 + r.nextInt(230)
            for (y in 20 + line * 15 until 26 + line * 15) for (x in 20 until end) if ((x / 3 + line) % 3 != 0) px[y * w + x] = rgb(40, 40, 40)
        }
        return camera(px, seed, 1.0, 3)
    }

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun photo(name: String, px: IntArray, at: Long, folder: String = "DCIM/Camera", taken: Long = 0, size: Long = 1_000_000) =
        SimilarCandidate(MediaFile("/$folder/$name", name, size, FileKind.IMAGE, at, folder), PhotoHash.signature(px, w, h, 1, w, h, taken)!!)

    private fun groups(vararg p: SimilarCandidate) = SimilarGrouper.group(p.toList())

    private val day = 86_400_000L

    @Test fun aCopyIsFoundWheneverItWasSaved_andTicked() {
        for (seed in 1L..20L) {
            val g = groups(photo("a", scene(seed), day), photo("b", scene(seed, light = 1.15, noise = 6), 400 * day))
            assertEquals("scene $seed", 1, g.size)
            assertTrue("scene $seed", g[0].photos.all { it.sure })
        }
    }

    @Test fun theCameraMovedALittle() {
        for (seed in 1L..20L) {
            val g = groups(photo("a", scene(seed), day), photo("b", scene(seed, dx = 14, dy = 8), day + 20_000))
            assertEquals("scene $seed", 1, g.size)
            assertTrue("scene $seed: all but the best are ticked", g[0].photos.all { it.sure })
        }
    }

    @Test fun aShotWithSomeoneMissingIsTickedToo() {
        // Like the best one, except for a person at the side.
        for (seed in 1L..20L) {
            val b = scene(seed)
            for (y in 90 until 240) for (x in 200 until 250) b[y * w + x] = rgb(200, 60, 60)
            val g = groups(photo("a", scene(seed), day), photo("b", b, day + 10_000))
            g.forEach { assertTrue("scene $seed", it.photos.all { p -> p.sure }) }
        }
    }

    @Test fun aWhiteWallIsNoPage() {
        val wall = IntArray(w * h) { i -> (225 - (i % w) / 12).let { rgb(it, it, it - 4) } }
        for (y in 60 until h) for (x in 120 until 200) wall[y * w + x] = if (y < 110) rgb(200, 150, 120) else rgb(40, 60, 120)
        assertFalse(PhotoHash.signature(camera(wall, 1, 1.0, 3), w, h, 1, w, h)!!.page)
        for (seed in 1L..20L) assertTrue(PhotoHash.signature(page(seed), w, h, 1, w, h)!!.page)
    }

    @Test fun whenItWasTakenCounts_notWhenItWasCopied() {
        // Two shots of a scene, copied to this phone months apart.
        val a = photo("a", scene(3), 100 * day, taken = day)
        val b = photo("b", scene(3, dx = 30), 300 * day, taken = day + 15_000)
        assertTrue("a likeness that is only enough for shots of one moment", PhotoHash.likeness(a.sig, b.sig) > 0.5f)
        assertEquals(1, groups(a, b).size)
    }

    @Test fun differentScenesAreNot_evenInARow() {
        val all = (1L..150L).map { photo("p$it", scene(it), day + it * 5_000) }
        assertEquals(0, SimilarGrouper.group(all).size)
    }

    @Test fun pagesAndScreensNeedACloserLook() {
        for (seed in 1L..10L) {
            groups(photo("a", page(seed), day), photo("b", page(seed + 50), day + 5_000)).forEach { g -> assertFalse(g.photos[1].sure) }
        }
        val shots = listOf(
            photo("Screenshot_1.png", scene(5), day, "Pictures/Screenshots"),
            photo("Screenshot_2.png", scene(5, noise = 1), day + 5_000, "Pictures/Screenshots"),
            photo("Screenshot_3.png", scene(5, noise = 2), day + 9_000, "Pictures/Screenshots")
        )
        assertEquals("not known to say the same", 0, SimilarGrouper.group(shots).size)
        val g = SimilarGrouper.group(shots, object : CloseLook {
            override fun same(a: MediaFile, b: MediaFile) = "2" !in a.name && "2" !in b.name
        }).single()
        assertEquals(setOf("Screenshot_1.png", "Screenshot_3.png"), g.files.map { it.name }.toSet())
        assertTrue("shown, so ticked", g.photos.all { it.sure })
    }

    @Test fun theCloserLook() {
        val a = page(1)
        assertTrue("compression noise", PhotoHash.samePicture(camera(a, 1, 1.0, 3), camera(a, 2, 1.0, 3), w, h, false))
        val digit = a.copyOf().also { for (y in 100 until 106) for (x in 200 until 204) it[y * w + x] = it[y * w + x] xor 0xB0B0B0 }
        assertFalse("one character", PhotoHash.samePicture(a, digit, w, h, false))
        // Upright, with another time in the status bar.
        val clock = a.copyOf().also { for (y in 2 until 10) for (x in 20 until 40) it[y * h + x] = rgb(0, 0, 0) }
        assertTrue(PhotoHash.samePicture(a, clock, h, w, true))
        assertFalse("only screens have one", PhotoHash.samePicture(a, clock, h, w, false))
    }

    @Test fun aMissingTickIsExplained() {
        fun p(n: String, sure: Boolean = true) = SimilarPhoto(MediaFile("/$n", n, 1, FileKind.IMAGE, 1, ""), 1, 1, sure = sure)
        val g = SimilarGroup(listOf(p("best"), p("same"), p("other", false)), "Sharpest shot")
        assertEquals("Documents: check the text first", whyNotTicked(g, setOf("/same"), emptySet()))
        assertEquals("ticked by hand: nothing to explain", null, whyNotTicked(g, setOf("/same", "/other"), emptySet()))
        assertEquals("unticked by hand", null, whyNotTicked(SimilarGroup(g.photos.take(2), ""), emptySet(), emptySet()))
    }

    @Test fun nothingInThePicture_isNothingToGoBy() {
        // Two plain walls, lit from different sides.
        val wall = { seed: Long ->
            camera(IntArray(w * h) { i -> (20 + (if (seed == 1L) i % w + i / w else (i % w) * 7 / 4) * 2 / 5).let { rgb(it, it, it) } }, seed, 1.0, 3)
        }
        groups(photo("a", wall(1), day), photo("b", wall(2), 9 * day)).forEach { g -> assertFalse(g.photos[1].sure) }
    }

    @Test fun aBigLibraryIsQuick() {
        val some = (1L..400L).map { PhotoHash.signature(scene(it), w, h, 1, w, h)!! }
        val r = Random(1)
        val all = List(20_000) { i ->
            val s = some[r.nextInt(some.size)]
            // Every photo its own: a tenth of the hash and the map of another one are mixed in.
            val bits = LongArray(s.bits.size) { s.bits[it] xor (r.nextLong() and r.nextLong()) }
            val detail = ByteArray(s.detail.size) { (r.nextInt(120) - 60).toByte() }
            SimilarCandidate(
                MediaFile("/$i", "$i", 1_000_000, FileKind.IMAGE, i * 60_000L, "DCIM"),
                PhotoSignature(bits, s.color, w, h, detail = detail)
            )
        }
        val from = System.nanoTime()
        SimilarGrouper.group(all)
        val ms = (System.nanoTime() - from) / 1_000_000
        println("20,000 photos grouped in $ms ms")
        assertTrue("$ms ms", ms < 15_000)
    }
}
