package com.dpjha.cloneout.ui

import com.dpjha.cloneout.CleanType
import android.graphics.Bitmap
import android.os.Environment
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasScrollToNodeAction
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
/** The Home scan button: "Find duplicates" since 1.4.0, "Scan now" before (older code via app_ref). */
internal val SCAN_BUTTON = hasText("Find duplicates") or hasText("Scan now")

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
        // A PDF, and WhatsApp's copy of it as sent: same bytes, saved with no extension.
        val pdf = android.graphics.pdf.PdfDocument()
        val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300, 300, 1).create())
        page.canvas.drawBitmap(bmp, 0f, 0f, null)
        pdf.finishPage(page)
        val pdfBytes = java.io.ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
        pdf.close()
        File(dir, "Docs/E2E_ticket.pdf").apply { parentFile!!.mkdirs(); writeBytes(pdfBytes) }
        File(dir, "WA Sent/DOC-E2E-WA0000.").apply { parentFile!!.mkdirs(); writeBytes(pdfBytes) }

        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario?.close()
        dir.deleteRecursively()
    }

    @Test
    fun scanThenPreviewArrowsSwitchFiles() {
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNode(SCAN_BUTTON).performClick()
        rule.openCard(CleanType.DUPLICATES, 120_000)
        rule.waitUntilAtLeastOneExists(hasContentDescription("E2E_copy.png"), 20_000)
        rule.waitForIdle()

        // On a small screen the first card starts below the fold; performScrollTo alone only moves its row sideways.
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasContentDescription("E2E_copy.png"))
        rule.onAllNodesWithContentDescription("E2E_copy.png")[0].performScrollTo().performClick()
        rule.onNodeWithText("1 of 3", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Next").performClick()
        rule.onNodeWithText("2 of 3", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Next").performClick()
        rule.onNodeWithText("3 of 3", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Previous").performClick()
        rule.onNodeWithText("2 of 3", substring = true).assertIsDisplayed()
    }

    @Test
    fun extensionlessCopyOfPdfPreviewsAsPdf() {
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNode(SCAN_BUTTON).performClick()
        rule.openCard(CleanType.DUPLICATES, 120_000)
        rule.waitUntilAtLeastOneExists(hasContentDescription("E2E_copy.png"), 20_000)
        rule.waitForIdle()
        // The PDF group sits below the photo group: bring it into the lazy list first.
        val row = hasText("DOC-E2E-WA0000.")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(row)
        rule.waitForIdle()

        rule.onNode(row).performClick()
        rule.onNodeWithText("of 2", substring = true).assertIsDisplayed()
        rule.waitForIdle()
        Thread.sleep(1500) // first bytes are read off the main thread
        rule.waitForIdle()
        rule.onNodeWithText("No preview for this type", substring = true).assertDoesNotExist()
    }
}
