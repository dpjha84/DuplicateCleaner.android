package com.dpjha.cloneout.ui

import com.dpjha.cloneout.CleanType
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Environment
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createEmptyComposeRule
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * 1.4 Home and quick cleanups, in the real app: the storage meter, the WhatsApp list with its
 * extra copies pre-selected, the quick-select chips, and the Screenshots list.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class QuickCleanupsTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private val pkg = ctx.packageName
    private val root = Environment.getExternalStorageDirectory()
    private val waImages = File(root, "WhatsApp/Media/WhatsApp Images")
    private val shots = listOf(1, 2).map { File(root, "Pictures/Screenshots/Screenshot_E2E_$it.png") }
    private var createdWa = false
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun shell(cmd: String) {
        instr.uiAutomation.executeShellCommand(cmd).close()
        Thread.sleep(300)
    }

    private fun noisePng(seed: Int): ByteArray {
        val rnd = Random(seed)
        val bmp = Bitmap.createBitmap(200, 150, Bitmap.Config.ARGB_8888)
        for (y in 0 until 150) for (x in 0 until 200) bmp.setPixel(x, y, (0xFF shl 24) or rnd.nextInt(0xFFFFFF))
        return java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Makes MediaStore see (or forget) [file] before the app queries it. */
    private fun mediaScan(file: File) {
        val done = CountDownLatch(1)
        MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), null) { _, _ -> done.countDown() }
        done.await(20, TimeUnit.SECONDS)
    }

    @Before
    fun setUp() {
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        createdWa = !File(root, "WhatsApp").exists()
        // The same photo arrived in two chats (two identical files), plus two old, different ones.
        waImages.mkdirs()
        val forwarded = noisePng(1)
        File(waImages, "IMG-E2E-WA0001.jpg").writeBytes(forwarded)
        File(waImages, "IMG-E2E-WA0002.jpg").writeBytes(forwarded)
        listOf("IMG-E2E-WA0003.jpg", "IMG-E2E-WA0004.jpg").forEachIndexed { i, name ->
            File(waImages, name).apply {
                writeBytes(noisePng(4 + i))
                setLastModified(1_600_000_000_000L) // 2020: "older than 3 months"
            }
        }
        // Two: a list of one file has nothing to pick from or sort.
        shots.forEachIndexed { i, f ->
            f.parentFile!!.mkdirs()
            f.writeBytes(noisePng(2 + i))
            f.setLastModified(1_600_000_000_000L)
            mediaScan(f)
        }

        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario?.close()
        if (createdWa) File(root, "WhatsApp").deleteRecursively()
        else listOf("IMG-E2E-WA0001.jpg", "IMG-E2E-WA0002.jpg", "IMG-E2E-WA0003.jpg", "IMG-E2E-WA0004.jpg").forEach { File(waImages, it).delete() }
        shots.forEach { it.delete(); mediaScan(it) }
    }

    private fun waitOnPage(text: String, part: Boolean = false) = rule.waitOnPage(text, part)

    @Test
    fun homeShowsFreeSpaceAndQuickCleanups() {
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNodeWithText("Device storage").assertIsDisplayed()
        rule.onNodeWithText(" free", substring = true).assertIsDisplayed()
        rule.onNodeWithText("used", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Screenshots").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Large files").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Also clean").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("WhatsApp").performScrollTo().assertIsDisplayed()
        // All WhatsApp stores isn't what a clean frees: the size says which it is.
        rule.waitUntilAtLeastOneExists(hasText("Uses ", substring = true), 20_000)
    }

    @Test
    fun whatsAppExtraCopyIsPreselectedAndQuickSelectWorks() {
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNodeWithText("WhatsApp").performScrollTo().performClick()

        // The two identical files are a group like any other, with one of them picked.
        rule.openCard(CleanType.DUPLICATES, 60_000)
        rule.waitUntilAtLeastOneExists(hasText("1 file selected"), 5_000)
        rule.onNodeWithContentDescription("Back").performClick()

        // Old and sent files has the photos from 2020; nothing is picked until asked.
        rule.openCard(CleanType.OLD_SENT)
        waitOnPage("0 of 2 selected")
        waitOnPage("Older than 3 months", part = true)
        rule.onNodeWithText("Older than 3 months", substring = true).performScrollTo().performClick()
        waitOnPage("2 of 2 selected")
        waitOnPage("Older than 3 months", part = true)
        rule.onNodeWithText("Older than 3 months", substring = true).performScrollTo().performClick()
        waitOnPage("0 of 2 selected")

        // Back on the duplicates the choice is as it was.
        rule.onNodeWithContentDescription("Back").performClick()
        rule.openCard(CleanType.DUPLICATES)
        rule.waitUntilAtLeastOneExists(hasText("1 file selected"), 5_000)
    }

    @Test
    fun screenshotsAreListedAndOldOnesSelectInOneTap() {
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNodeWithText("Screenshots").performScrollTo().performClick()

        rule.waitUntil(30_000) {
            runCatching { rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasContentDescription("Screenshot_E2E_1.png")) }.isSuccess
        }
        // Nothing is selected until the user picks: screenshots are often the only copy.
        waitOnPage("0 of", part = true)
        waitOnPage("Older than 30 days", part = true)
        rule.onNodeWithText("Older than 30 days", substring = true).performScrollTo().performClick()
        val picked = hasText(" of ", substring = true) and hasText("selected", substring = true) and !hasText("0 of", substring = true)
        rule.waitUntilAtLeastOneExists(picked, 5_000)
    }
}
