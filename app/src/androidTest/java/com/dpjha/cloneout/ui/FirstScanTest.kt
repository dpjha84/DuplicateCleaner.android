package com.dpjha.cloneout.ui

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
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
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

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
        val rnd = Random(11)
        val bmp = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        for (y in 0 until 240) for (x in 0 until 320) bmp.setPixel(x, y, (0xFF shl 24) or rnd.nextInt(0xFFFFFF))
        val png = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val photos = listOf("One", "Two").map { File(dir, "$it/E2E_first.png") }
        photos.forEach { it.parentFile!!.mkdirs(); it.writeBytes(png) }
        // Photos mode lists what Android has indexed, as the camera and chat apps make sure of.
        val indexed = CountDownLatch(photos.size)
        MediaScannerConnection.scanFile(instr.targetContext, photos.map { it.path }.toTypedArray(), null) { _, _ -> indexed.countDown() }
        indexed.await(20, TimeUnit.SECONDS)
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
        dir.deleteRecursively()
    }

    /** Presses a button of Android's permission prompt, by its resource name. */
    private fun pressPrompt(vararg ids: String) {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            // Every window: a busy emulator may put an unrelated "isn't responding" box on top.
            val roots = instr.uiAutomation.windows.mapNotNull { it.root }
            for (id in ids) for (root in roots) {
                val node = root.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/$id")?.firstOrNull()
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            }
            Thread.sleep(100)
        }
        error("Android's permission prompt didn't show ${ids.toList()}")
    }

    /** How many of this test's photos Android's index shows the app. */
    private fun photosListed(): Int = instr.targetContext.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
        "${MediaStore.Images.Media.DISPLAY_NAME} = ?", arrayOf("E2E_first.png"), null
    )?.use { it.count } ?: 0

    @Test
    fun firstTapAsksAndroid_noIsNotADeadEnd_allowStartsTheScan() {
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNode(SCAN_BUTTON).performClick()
        // No dialog of ours in between: Android's prompt is the first thing they see.
        pressPrompt("permission_deny_button")
        rule.waitUntilAtLeastOneExists(hasText("needs your photos and videos", substring = true), 10_000)

        // Second try explains, and offers the same prompt again.
        rule.onNode(SCAN_BUTTON).performClick()
        rule.onNodeWithText("All files").assertExists()
        rule.onNodeWithText("Photos & videos").performClick()
        if (Build.VERSION.SDK_INT >= 34) pressPrompt("permission_allow_all_button") else pressPrompt("permission_allow_button")

        rule.waitUntilAtLeastOneExists(hasContentDescription("E2E_first.png"), 120_000)
        // What this mode leaves out is offered now, after the results.
        val banner = hasText("Photos & videos only")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(banner)
        rule.onNode(banner).assertExists()
    }

    /** After two noes Android stops asking. Its settings page is the way back in, and the scan carries on from there. */
    @Test
    fun blockedPrompt_allowedInSettings_startsTheScan() {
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
        // Android's photo index takes a moment to follow a grant made this way, longer than a person needs to come back.
        val listed = System.currentTimeMillis() + 20_000
        while (photosListed() < 2) {
            check(System.currentTimeMillis() < listed) { "Android doesn't list the test photos (${photosListed()} of 2)" }
            Thread.sleep(200)
        }
        instr.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

        rule.waitUntilAtLeastOneExists(hasContentDescription("E2E_first.png"), 60_000)
    }
}
