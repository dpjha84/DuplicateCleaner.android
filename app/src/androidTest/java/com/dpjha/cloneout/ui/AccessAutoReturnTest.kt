package com.dpjha.cloneout.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.MainActivity
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Turning on All files access in system Settings brings the user straight back and starts the scan,
 * without pressing Back. The switch is flipped from the shell, the same change Settings makes.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AccessAutoReturnTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val pkg = instr.targetContext.packageName
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun shell(cmd: String) {
        instr.uiAutomation.executeShellCommand(cmd).close()
        Thread.sleep(300)
    }

    /** Polls [ok] without touching the UI (Compose can't be queried while another app's page is in front). */
    private fun waitFor(what: String, timeoutMs: Long, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!ok()) {
            check(System.currentTimeMillis() < end) { "Timed out waiting for $what" }
            Thread.sleep(50)
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
    }

    /**
     * Revoking All files access from the shell kills the app (and this test with it), so access stays
     * granted and the app's own "open All files access settings" step is called directly: the
     * watcher sees access on, closes the system page, and the scan starts.
     */
    @Test
    fun afterAllFilesAccessTheAppReturnsAndTheScanStarts() {
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)

        scenario!!.onActivity { a ->
            val open = MainActivity::class.java.getDeclaredMethod("openAllFilesSettings", Boolean::class.javaPrimitiveType)
            open.isAccessible = true
            open.invoke(a, true)
        }
        // The system page opens over the app (Cloneout leaves the foreground)…
        waitFor("Settings to open", 5_000) { scenario!!.state != Lifecycle.State.RESUMED }
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            // Android 14+ doesn't let an app close Settings or come back by itself: the user presses Back.
            Thread.sleep(1_500)
            check(scenario!!.state != Lifecycle.State.RESUMED) { "Settings closed unexpectedly" }
            shell("input keyevent 4")
        }
        // Up to Android 13 the page closes without a Back press. Either way Cloneout is back in front…
        waitFor("Cloneout to come back", 15_000) { scenario!!.state == Lifecycle.State.RESUMED }
        // …and the scan has started (Home's button goes away).
        rule.waitUntilDoesNotExist(SCAN_BUTTON, 10_000)
    }
}
