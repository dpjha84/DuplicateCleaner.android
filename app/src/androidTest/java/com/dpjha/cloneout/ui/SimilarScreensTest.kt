package com.dpjha.cloneout.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.SimilarGrouper
import com.dpjha.cloneout.data.SimilarPhotoScanner
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Screens that show the same are ticked, screens that only look the same are not: read from real picture files. */
class SimilarScreensTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.filesDir, "screens").apply { deleteRecursively(); mkdirs() }

    @After fun clean() { dir.deleteRecursively() }

    /** A payment page as on a 1080 px phone, in small print. */
    private fun screen(name: String, clock: String, account: String, dark: Boolean = false): MediaFile {
        val b = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(if (dark) 0xFF12121A.toInt() else Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0xFFC8C5D4.toInt() else 0xFF47464F.toInt(); textSize = 30f }
        c.drawText(clock, 60f, 70f, p)
        listOf("Bank details", "Name", "A. Sample", "Account number", account, "IFSC", "BANK0001234", "Branch", "Main Street").forEachIndexed { i, s ->
            c.drawText(s, 60f, 320f + i * 90, p)
        }
        p.color = 0xFF4F46E5.toInt()
        c.drawRect(60f, 1500f, 1020f, 1660f, p)
        val f = File(dir, name)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        return MediaFile(f.path, name, f.length(), FileKind.IMAGE, 1_700_000_000_000L, "Pictures/Screenshots")
    }

    /** null: not even shown together. */
    private fun ticked(a: MediaFile, b: MediaFile): Boolean? = runBlocking {
        val scanner = SimilarPhotoScanner(context)
        val sigs = scanner.signatures(listOf(a, b)) { _, _, _ -> }
        scanner.confirm(SimilarGrouper.group(sigs)).singleOrNull()?.photos?.get(1)?.sure
    }

    @Test fun theSameScreenAMinuteLater() {
        assertEquals(true, ticked(screen("Screenshot_1.png", "10:41", "50100123456789"), screen("Screenshot_2.png", "10:42", "50100123456789")))
        assertEquals(true, ticked(screen("Screenshot_3.png", "10:41", "50100123456789", dark = true), screen("Screenshot_4.png", "11:59", "50100123456789", dark = true)))
    }

    @Test fun anotherAccountNumber() {
        assertEquals("one digit", false, ticked(screen("Screenshot_1.png", "10:41", "50100123456789"), screen("Screenshot_2.png", "10:41", "50100123456788")))
        assertEquals("3 or 8", false, ticked(screen("Screenshot_3.png", "10:41", "50100123456783"), screen("Screenshot_4.png", "10:41", "50100123456788")))
        assertEquals("1 or 7, dark", false, ticked(screen("Screenshot_5.png", "10:41", "50100123456781", dark = true), screen("Screenshot_6.png", "10:41", "50100123456787", dark = true)))
    }
}
