package com.dpjha.cloneout.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    @Test
    fun grantingAllFilesAccessReturnsAndStartsTheScan() {
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE deny")
        // Media permissions are never granted to the test install (revoking them would kill this process).
        scenario = ActivityScenario.launch(MainActivity::class.java)

        rule.waitUntilAtLeastOneExists(SCAN_BUTTON, 20_000)
        rule.onNode(SCAN_BUTTON).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Allow full access"), 10_000)
        rule.onNodeWithText("Allow full access").performClick()

        // System Settings is now in front. The user turns the switch on…
        Thread.sleep(3_000)
        shell("appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow")

        // …and, with no Back press, the app returns and the scan starts (Home's button goes away).
        rule.waitUntilDoesNotExist(SCAN_BUTTON, 15_000)
        scenario!!.onActivity { a -> check(a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) }
    }
}
