package com.dpjha.cloneout.ui

import com.dpjha.cloneout.CleanType
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.MainActivity
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.StorageAccessCheck
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A new user's first scan on Android 11+: "Find duplicates" goes straight to Android's photos & videos prompt,
 * and Allow starts the scan. Saying no first is not a dead end.
 *
 * Each test needs a fresh install (taking access away again would kill the app and the test), so CI runs each
 * on its own first; in the full run they are skipped once another test got access.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FirstScanTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val dir = File(Environment.getExternalStorageDirectory(), "Pictures/CloneoutFirst")
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        assumeTrue("needs a fresh install", StorageAccessCheck.current(instr.targetContext) == StorageAccess.NONE)
        // Made by the shell, not by the app: Android shows an app the photos it wrote itself without any access,
        // and a new user's photos all come from other apps.
        val photos = listOf("One", "Two").map { File(dir, "$it/E2E_first.png").path }
        shell("rm -rf $dir")
        shell("mkdir -p $dir/One $dir/Two")
        shell("screencap -p ${photos[0]}")
        shell("cp ${photos[0]} ${photos[1]}")
        // Photos mode lists what Android has indexed, as the camera and chat apps make sure of.
        photos.forEach { shell("content call --uri content://media --method scan_file --arg $it") }
        val end = System.currentTimeMillis() + 20_000
        while (indexed().size < 2) {
            check(System.currentTimeMillis() < end) { "Android didn't index the test photos: ${indexed()}" }
            Thread.sleep(200)
        }
        assertEquals("the app sees no photo before it has access", 0, photosListed())
        // Without this flag UiAutomation leaves out the resource names pressPrompt() looks for.
        instr.uiAutomation.serviceInfo = instr.uiAutomation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario?.close()
        shell("rm -rf $dir")
    }

    private fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instr.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }

    /** This test's photos in Android's index, as the shell sees them: size, owner and path. */
    private fun indexed(): List<String> =
        shell("content query --uri content://media/external/images/media --projection _size:owner_package_name:_data")
            .lines().filter { "CloneoutFirst" in it }

    /** Waits for the photos in the results; if they don't show, says what Android had and what it showed the app. */
    private fun waitForResults(timeoutMs: Long) {
        try {
            rule.openCard(CleanType.DUPLICATES, timeoutMs)
            rule.waitUntilAtLeastOneExists(hasContentDescription("E2E_first.png"), 20_000)
        } catch (e: ComposeTimeoutException) {
            // The log's scan_complete line has what the scan listed, and how often it asked.
            throw AssertionError(
                "No results. Access: ${StorageAccessCheck.current(instr.targetContext)}, the app now sees ${photosListed()} of 2, index: ${indexed()}", e
            )
        }
    }

    /**
     * Presses a button of Android's permission prompt, by its resource name. Never repeats the tap that asked for it: a
     * prompt that is slow on a cold emulator still comes, one that was never asked for doesn't.
     */
    private fun pressPrompt(vararg ids: String) {
        val from = System.currentTimeMillis()
        while (System.currentTimeMillis() < from + 60_000) {
            // Every window: a busy emulator may put an unrelated "isn't responding" box on top.
            val roots = instr.uiAutomation.windows.mapNotNull { it.root }
            for (id in ids) for (root in roots) {
                val node = root.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/$id")?.firstOrNull()
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    println("Android's prompt was pressed after ${System.currentTimeMillis() - from} ms")
                    return
                }
            }
            // The box can also hide the prompt altogether: let the launcher carry on. Never for the app itself, that would be a bug.
            instr.uiAutomation.windows.filter { w -> w.title?.toString().orEmpty().let { "isn't responding" in it && "Cloneout" !in it } }.forEach { w ->
                w.root?.findAccessibilityNodeInfosByViewId("android:id/aerr_wait")?.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            Thread.sleep(100)
        }
        val windows = instr.uiAutomation.windows.map { "${it.title} (${it.root?.packageName})" }
        error("Android's permission prompt didn't show ${ids.toList()}. On screen: $windows. In front: ${shell("dumpsys activity activities").lines().filter { "ResumedActivity" in it }}")
    }

    /** How many of this test's photos Android's index shows the app. */
    private fun photosListed(): Int = instr.targetContext.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
        "${MediaStore.Images.Media.DISPLAY_NAME} = ?", arrayOf("E2E_first.png"), null
    )?.use { it.count } ?: 0

    @Test
    fun firstTapAsksAndroid_noIsNotADeadEnd_allowStartsTheScan() {
        // The welcome story: one button to the scan on every slide, and this phone's real storage on the last one.
        rule.waitUntilAtLeastOneExists(hasText("Scan my device"), 20_000)
        repeat(3) {
            rule.onNodeWithText("Scan my device").assertIsDisplayed()
            val next = rule.onAllNodesWithContentDescription("Next slide").fetchSemanticsNodes()
            if (next.isNotEmpty()) rule.onNodeWithContentDescription("Next slide").performClick()
        }
        if (Build.VERSION.SDK_INT >= 34) rule.onNodeWithText("tap \"Allow all\"", substring = true).assertExists()
        rule.onNodeWithText("used on this device", substring = true).assertExists()
        rule.onNodeWithText("Scan my device").assertIsDisplayed().performClick()
        // No dialog of ours in between: Android's prompt is the first thing they see.
        pressPrompt("permission_deny_button")
        rule.waitUntilAtLeastOneExists(hasText("needs your photos and videos", substring = true), 10_000)

        // Second try, now from Home (the welcome page is shown once), explains and offers the same prompt again.
        rule.onNode(SCAN_BUTTON).performClick()
        rule.onNodeWithText("All files").assertExists()
        rule.onNodeWithText("Photos & videos").performClick()
        if (Build.VERSION.SDK_INT >= 34) pressPrompt("permission_allow_all_button") else pressPrompt("permission_allow_button")

        waitForResults(120_000)
        // What this mode leaves out is offered now, after the results.
        val banner = hasText("Photos & videos only")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(banner)
        rule.onNode(banner).assertExists()
    }

    /** Android 14+: the photos they chose are enough to work with. Nothing asks again by itself; one banner offers more. */
    @Test
    fun onlyChosenPhotos_areScannedWithoutAskingAgain() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        rule.waitUntilAtLeastOneExists(hasText("Skip"), 20_000)
        rule.onNodeWithText("Skip").performClick()
        // What "Select photos" leaves the app with. (The photo picker itself differs per Android version.)
        shell("pm grant ${instr.targetContext.packageName} android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNode(SCAN_BUTTON).performClick()
        // Only what they chose was looked at (here nothing), so it must not say the device is tidy.
        rule.waitUntilAtLeastOneExists(hasText("Nothing to clean in the photos you chose"), 60_000)
        rule.onAllNodesWithText("All tidy", substring = true).assertCountEquals(0)
        rule.onNodeWithText("Allow all photos").performClick()
        pressPrompt("permission_allow_all_button")
        waitForResults(120_000)
        rule.waitOnPage("Photos & videos only")
    }

    /** After two noes Android stops asking. Its settings page is the way back in, and the scan carries on from there. */
    @Test
    fun blockedPrompt_allowedInSettings_startsTheScan() {
        rule.waitUntilAtLeastOneExists(hasText("Skip"), 20_000)
        rule.onNodeWithText("Skip").performClick()
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNode(SCAN_BUTTON).performClick()
        pressPrompt("permission_deny_button")
        rule.waitUntilAtLeastOneExists(hasText("needs your photos and videos", substring = true), 10_000)
        rule.onNode(SCAN_BUTTON).performClick()
        rule.onNodeWithText("Photos & videos").performClick()
        pressPrompt("permission_deny_and_dont_ask_again_button", "permission_deny_button")

        // Third try: no prompt can show any more, so the app's page in Android's settings opens.
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 10_000)
        rule.onNode(SCAN_BUTTON).performClick()
        rule.onNodeWithText("Photos & videos").performClick()
        val end = System.currentTimeMillis() + 20_000
        while (instr.uiAutomation.windows.none { it.root?.packageName == "com.android.settings" }) {
            check(System.currentTimeMillis() < end) { "Android's settings didn't open" }
            Thread.sleep(200)
        }
        Thread.sleep(1_000)

        // Allow there (the switches differ per Android version, so grant directly) and come back.
        val wanted = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        wanted.forEach { instr.uiAutomation.grantRuntimePermission(instr.targetContext.packageName, it) }
        instr.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

        waitForResults(60_000)
    }
}
