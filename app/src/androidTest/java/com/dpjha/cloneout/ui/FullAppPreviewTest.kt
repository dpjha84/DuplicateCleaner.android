package com.dpjha.cloneout.ui

import android.graphics.Bitmap
import android.os.Environment
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.MainActivity
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/**
 * The whole app, as a user runs it: real MainActivity, all-files access, a real scan of duplicate
 * photos on shared storage, then the preview's arrows.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FullAppPreviewTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val pkg = instr.targetContext.packageName
    private val dir = File(Environment.getExternalStorageDirectory(), "Pictures/CloneoutE2E")
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun shell(cmd: String) {
        instr.uiAutomation.executeShellCommand(cmd).close()
        Thread.sleep(300)
    }

    @Before
    fun setUp() {
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        dir.deleteRecursively()
        // One noisy photo, copied into three folders: an exact-copy group.
        val rnd = Random(7)
        val bmp = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        for (y in 0 until 240) for (x in 0 until 320) bmp.setPixel(x, y, (0xFF shl 24) or rnd.nextInt(0xFFFFFF))
        val bytes = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        listOf("Camera", "Download", "Family").forEachIndexed { i, sub ->
            val f = File(dir, "$sub/E2E_copy.png")
            f.parentFile!!.mkdirs()
            f.writeBytes(bytes)
            f.setLastModified(1_700_000_000_000L + i * 60_000L)
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario?.close()
        dir.deleteRecursively()
    }

    @Test
    fun scanThenPreviewArrowsSwitchFiles() {
        rule.waitUntilAtLeastOneExists(hasText("Scan now"), 20_000)
        rule.onNodeWithText("Scan now").performClick()
        rule.waitUntilAtLeastOneExists(hasContentDescription("E2E_copy.png"), 120_000)
        rule.waitForIdle()

        rule.onAllNodesWithContentDescription("E2E_copy.png")[0].performScrollTo().performClick()
        rule.onNodeWithText("1 of 3", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Next").performClick()
        rule.onNodeWithText("2 of 3", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Next").performClick()
        rule.onNodeWithText("3 of 3", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Previous").performClick()
        rule.onNodeWithText("2 of 3", substring = true).assertIsDisplayed()
    }
}
