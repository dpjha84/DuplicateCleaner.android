package com.dpjha.cloneout.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createEmptyComposeRule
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
    fun allFilesAccessPageClosesByItselfAndTheScanStarts() {
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)

        scenario!!.onActivity { a ->
            val open = MainActivity::class.java.getDeclaredMethod("openAllFilesSettings", Boolean::class.javaPrimitiveType)
            open.isAccessible = true
            open.invoke(a, true)
        }
        // The system page opened over the app…
        Thread.sleep(300)
        // …and closes without a Back press; the app resumes and starts the scan (Home's button goes away).
        rule.waitUntilDoesNotExist(SCAN_BUTTON, 15_000)
        var resumed = false
        scenario!!.onActivity { a -> resumed = a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
        check(resumed) { "Cloneout is not in front" }
    }
}
