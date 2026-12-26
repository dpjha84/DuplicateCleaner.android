package com.dpjha.cloneout.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Tab
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The whole app in windows of every kind of device, on whatever emulator runs it. */
@RunWith(AndroidJUnit4::class)
class WindowSizesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val restore = StateRestorationTester(rule)

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: MainViewModel
    private var window by mutableStateOf(PHONE)
    private var density = 1f

    @Before
    fun setUp() {
        rule.runOnUiThread { vm = MainViewModel(app) }
        val pro = ProActions({}, {}, {}, {}, {}, {})
        restore.setContent {
            InWindow {
                val state by vm.state.collectAsState()
                AppTheme(state.themeMode, state.dynamicColor) {
                    Surface(color = MaterialTheme.colorScheme.background) { MainScreen(state, vm, onScan = {}, pro = pro) }
                }
            }
        }
        rule.runOnIdle { vm.leaveWelcome("skip", "photos") }
    }

    /** Scales the emulator's screen so that [window] fits it. */
    @Composable
    private fun InWindow(content: @Composable () -> Unit) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
            density = minOf(constraints.maxWidth / window.width.value, constraints.maxHeight / window.height.value)
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                // The bars of the real screen would be far too big in this scale.
                Box(Modifier.requiredSize(window).consumeWindowInsets(WindowInsets.safeDrawing)) { content() }
            }
        }
    }

    private fun size(s: DpSize) {
        rule.runOnIdle { window = s }
        rule.waitForIdle()
    }

    private fun showGroups(n: Int) {
        rule.runOnIdle {
            vm.showResultsForTest((1..n).map { i ->
                DuplicateGroup(1000L + i, (1..2).map { c ->
                    MediaFile("/none/f$c/report$i.pdf", "report$i.pdf", 1000L + i, FileKind.DOCUMENT, 1_700_000_000_000L + c, "/none/f$c")
                })
            })
        }
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.box(): Rect = fetchSemanticsNode().boundsInWindow
    private fun file(i: Int) = rule.onAllNodes(hasText("report$i.pdf")).onFirst()
    private fun preview() = rule.onNodeWithContentDescription("Close")
    private fun scrollTo(i: Int) = rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("report$i.pdf"))

    @Test
    fun navigationIsAtTheBottomOnAPhone_andOnTheSideOfAWideWindow() {
        size(PHONE)
        val (home, trash) = rule.onNodeWithText("Home").box() to rule.onNodeWithText("Trash").box()
        assertEquals("in one row", home.top, trash.top, 2f)
        for (wide in listOf(PHONE_ON_ITS_SIDE, FOLDABLE, TABLET_UPRIGHT, TABLET, DESKTOP)) {
            size(wide)
            val (h, t) = rule.onNodeWithText("Home").box() to rule.onNodeWithText("Trash").box()
            assertTrue("one above the other in $wide", t.top > h.bottom)
            rule.onNodeWithText("Settings").assertIsDisplayed()
        }
        rule.onNodeWithText("Trash").performClick()
        rule.runOnIdle { assertEquals(Tab.TRASH, vm.state.value.tab) }
    }

    @Test
    fun homeUsesTheWidth() {
        for ((s, beside) in listOf(PHONE to false, FOLDABLE to false, TABLET_UPRIGHT to false, PHONE_ON_ITS_SIDE to true, TABLET to true)) {
            size(s)
            val scan = rule.onNodeWithText("Find duplicates").box()
            val quick = rule.onNodeWithText("Quick cleanups").box()
            assertEquals("cleanups beside the scan in $s", beside, quick.left > scan.right)
        }
    }

    @Test
    fun groupsFillTheWidth() {
        showGroups(40)
        for ((s, columns) in listOf(PHONE to 1, FOLDABLE to 1, TABLET_UPRIGHT to 2, TABLET to 3)) {
            size(s)
            scrollTo(1)
            val tops = (1..3).count { i ->
                rule.onAllNodes(hasText("report$i.pdf")).fetchSemanticsNodes().firstOrNull()?.let { n: SemanticsNode ->
                    kotlin.math.abs(n.boundsInWindow.top - file(1).box().top) < 3f
                } ?: false
            }
            assertEquals("cards next to each other in $s", columns, tops)
        }
    }

    @Test
    fun previewOpensBesideTheList_andTheListFollows() {
        size(TABLET)
        showGroups(40)
        scrollTo(20)
        file(20).performClick()
        rule.waitForIdle()
        val pane = preview().box()
        assertTrue("the preview is on the right", pane.left >= TABLET.width.value * density / 2 - 1)
        assertTrue("its file is still in the list", file(20).box().run { right < pane.left && height > 0 })
        file(20).assertIsDisplayed()
        // The list stays usable: another file opens in the same place.
        scrollTo(30)
        file(30).performClick()
        rule.waitForIdle()
        assertEquals(1, rule.onAllNodes(hasText("1 of 2", substring = true)).fetchSemanticsNodes().size)
        file(30).assertIsDisplayed()
        preview().performClick()
        preview().assertDoesNotExist()
    }

    @Test
    fun previewStaysOpenWhenTheWindowChanges() {
        size(PHONE)
        showGroups(3)
        file(2).performClick()
        rule.onNodeWithContentDescription("Next").performClick()
        val open = { rule.onAllNodes(hasText("2 of 2", substring = true)).fetchSemanticsNodes().size }
        assertEquals(1, open())
        // Unfold, turn, fold again.
        for (s in listOf(TABLET, FOLDABLE, PHONE_ON_ITS_SIDE, PHONE)) {
            size(s)
            assertEquals("in $s", 1, open())
        }
        // Android makes a new activity for it.
        restore.emulateSavedInstanceStateRestore()
        assertEquals("after a restart", 1, open())
    }

    @Test
    fun aPhoneOnItsSideLeavesRoomForThePictureAndTheList() {
        size(PHONE_ON_ITS_SIDE)
        showGroups(20)
        val high = PHONE_ON_ITS_SIDE.height.value * density
        val list = rule.onAllNodes(hasScrollToNodeAction()).onFirst().box()
        assertTrue("list is ${list.height} of $high", list.height > high * 0.45f)
        rule.onNodeWithText("Clean up").assertIsDisplayed()
        scrollTo(1)
        file(1).performClick()
        rule.waitForIdle()
        assertTrue("the buttons are beside the picture", rule.onNodeWithContentDescription("Previous").box().left > PHONE_ON_ITS_SIDE.width.value * density / 2)
        rule.onNodeWithContentDescription("Next").assertIsDisplayed()
    }

    private companion object {
        val PHONE = DpSize(400.dp, 850.dp)
        val PHONE_ON_ITS_SIDE = DpSize(880.dp, 400.dp)
        val FOLDABLE = DpSize(670.dp, 840.dp)
        val TABLET_UPRIGHT = DpSize(820.dp, 1200.dp)
        val TABLET = DpSize(1280.dp, 800.dp)
        val DESKTOP = DpSize(1600.dp, 1000.dp)
    }
}
