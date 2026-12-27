package com.dpjha.cloneout.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Similar photos that need Pro are a blur, also when the same photo was on screen in full before. */
class LockedPhotoTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "locked.jpg")
    private var locked by mutableStateOf(false)
    /** A new tile, like in another list. */
    private var shown by mutableStateOf(true)

    @After fun clean() { file.delete() }

    /** Red stripes on the left, blue ones on the right. */
    private fun start(firstLocked: Boolean) {
        val b = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        for (x in 0 until 800 step 40) {
            p.color = if (x < 400) Color.RED else Color.BLUE
            c.drawRect(x.toFloat(), 0f, x + 20f, 800f, p)
        }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
        locked = firstLocked
        val media = MediaFile(file.path, file.name, file.length(), FileKind.IMAGE, file.lastModified(), "DCIM/Camera")
        rule.setContent {
            val loader = rememberImageLoader()
            Box(Modifier.size(140.dp).testTag("tile")) {
                if (shown) MediaTile(media, "", false, loader, {}, {}, badge = null, locked = locked)
            }
        }
    }

    private fun showAgain(asLocked: Boolean) {
        rule.runOnIdle { shown = false }
        rule.waitForIdle()
        rule.runOnIdle { locked = asLocked; shown = true }
    }

    /** The hardest edge in a line across the top, away from the lock and the texts. Null until the picture is there. */
    private fun edge(): Int? {
        val b = rule.onNodeWithTag("tile").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        val y = b.height / 5
        val px = IntArray(b.width) { b.getPixel(it, y) }
        val left = px.slice(b.width / 10 until b.width / 2 - b.width / 10)
        val right = px.slice(b.width / 2 + b.width / 10 until b.width * 9 / 10)
        val there = left.sumOf { Color.red(it) - Color.blue(it) } > left.size * 20 && right.sumOf { Color.blue(it) - Color.red(it) } > right.size * 20
        if (!there) return null
        return (left.zipWithNext { u, v -> abs(Color.red(u) - Color.red(v)) } + right.zipWithNext { u, v -> abs(Color.blue(u) - Color.blue(v)) }).max()
    }

    private fun loadedEdge(): Int {
        rule.waitUntil(10_000) { edge() != null }
        // Past the fade.
        Thread.sleep(400)
        rule.waitForIdle()
        return edge()!!
    }

    @Test fun lockedStaysABlur_afterItWasShownInFull() {
        start(firstLocked = false)
        val sharp = loadedEdge()
        assertTrue("shown in full: $sharp", sharp > 60)
        showAgain(asLocked = true)
        val blurred = loadedEdge()
        assertTrue("locked: $blurred, in full: $sharp", blurred < 30)
    }

    @Test fun unlockedIsSharp_afterTheBlur() {
        start(firstLocked = true)
        val blurred = loadedEdge()
        assertTrue("locked: $blurred", blurred < 30)
        showAgain(asLocked = false)
        val sharp = loadedEdge()
        assertTrue("shown in full: $sharp", sharp > 60)
    }
}
