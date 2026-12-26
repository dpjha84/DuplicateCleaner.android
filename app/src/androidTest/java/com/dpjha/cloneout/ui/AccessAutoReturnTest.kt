package com.dpjha.cloneout.ui

import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/**
 * Turning on All files access in system Settings brings the user straight back (up to Android 13; one Back
 * press after that) and starts the scan. The switch is flipped from the shell, the same change Settings makes.
 *
 * Access starts off, as for a real user, and is only turned on once Settings is in front. With access already
 * on, the app closes Settings half a second after opening it, which a slow phone may never get to show.
 * Taking access away kills the app and the test, so this needs a fresh install: CI runs it on its own first.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AccessAutoReturnTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val pkg = instr.targetContext.packageName

    /** New for each run: Android 11 won't let a reinstalled app write a path its last install used. */
    private val dir = File(Environment.getExternalStorageDirectory(), "Pictures/CloneoutReturn${System.currentTimeMillis()}")
    private var scenario: ActivityScenario<MainActivity>? = null

    /** Every lifecycle step since Settings was asked for, so a short one can't slip between two looks. */
    private val steps = CopyOnWriteArrayList<Lifecycle.Event>()

    private fun shell(cmd: String) {
        instr.uiAutomation.executeShellCommand(cmd).close()
        Thread.sleep(300)
    }

    /** Polls [ok] without touching the UI (Compose can't be queried while another app's page is in front). */
    private fun waitFor(what: String, timeoutMs: Long, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!ok()) {
            check(System.currentTimeMillis() < end) { "Timed out waiting for $what (steps so far: $steps)" }
            Thread.sleep(50)
        }
    }

    /** Asks the activity manager: on a busy emulator an "isn't responding" box can hide Settings from UiAutomation. */
    private fun settingsInFront(): Boolean {
        val out = ParcelFileDescriptor.AutoCloseInputStream(instr.uiAutomation.executeShellCommand("dumpsys activity activities"))
            .bufferedReader().use { it.readText() }
        return out.lineSequence().any { "ResumedActivity" in it && "com.android.settings/" in it }
    }

    private fun isBack() = steps.lastIndexOf(Lifecycle.Event.ON_RESUME) > steps.indexOf(Lifecycle.Event.ON_STOP)

    @Before
    fun setUp() {
        assumeTrue("needs a fresh install", StorageAccessCheck.current(instr.targetContext) == StorageAccess.NONE)
        val rnd = Random(21)
        val bmp = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        for (y in 0 until 240) for (x in 0 until 320) bmp.setPixel(x, y, (0xFF shl 24) or rnd.nextInt(0xFFFFFF))
        val png = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        listOf("One", "Two").map { File(dir, "$it/E2E_return.png") }.forEach { it.parentFile!!.mkdirs(); it.writeBytes(png) }
    }

    @After
    fun tearDown() {
        scenario?.close()
        dir.deleteRecursively()
    }

    @Test
    fun afterAllFilesAccessTheAppReturnsAndTheScanStarts() {
        // Not about the welcome page.
        instr.targetContext.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putBoolean("welcome_seen", true).commit()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)

        scenario!!.onActivity { a ->
            a.lifecycle.addObserver(LifecycleEventObserver { _, e -> steps += e })
            steps.clear() // adding an observer replays the steps up to now
            val open = MainActivity::class.java.getDeclaredMethod("openAllFilesSettings", Boolean::class.javaPrimitiveType)
            open.isAccessible = true
            open.invoke(a, true)
        }
        // The system page opens and covers the app. Nothing closes it: access is still off.
        waitFor("Settings to open", 20_000) {
            Lifecycle.Event.ON_STOP in steps && settingsInFront()
        }
        check(!isBack()) { "Came back before access was on: $steps" }

        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ doesn't let an app close Settings or come back by itself: the user presses Back.
            Thread.sleep(1_500)
            check(!isBack()) { "Settings closed unexpectedly" }
            shell("input keyevent 4")
        }
        // Up to Android 13 the page closes without a Back press. Either way Cloneout is back in front…
        waitFor("Cloneout to come back", 15_000) { isBack() && scenario!!.state == Lifecycle.State.RESUMED }
        // …and the scan has started: Home's button goes away and the two copies turn up.
        rule.waitUntilDoesNotExist(SCAN_BUTTON, 10_000)
        try {
            rule.waitUntilAtLeastOneExists(hasText("can be reclaimed", substring = true), 60_000)
            // Duplicates left on the phone by other tests may be listed above ours: scroll to it.
            val copy = hasContentDescription("E2E_return.png")
            rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(copy)
            rule.onAllNodes(copy).onFirst().assertExists()
        } catch (e: Throwable) { // a wait that times out, or a scroll that finds nothing
            throw AssertionError("The two copies never turned up. Steps: $steps. On screen: ${onScreen()}", e)
        }
    }

    private fun onScreen() = rule.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().flatMap { n ->
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }
}
