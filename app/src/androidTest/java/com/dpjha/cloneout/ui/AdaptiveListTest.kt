package com.dpjha.cloneout.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dpjha.cloneout.MainViewModel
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

/** The same list with a few files and with thousands: bulk choices, quick scrolling and folding. */
@RunWith(AndroidJUnit4::class)
class AdaptiveListTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: MainViewModel

    @Before
    fun setUp() {
        rule.runOnUiThread { vm = MainViewModel(app) }
        val pro = ProActions({}, {}, {}, {}, {}, {})
        rule.setContent {
            val state by vm.state.collectAsState()
            AppTheme(state.themeMode, state.dynamicColor) {
                Box(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        MainScreen(state, vm, onScan = {}, pro = pro)
                    }
                }
            }
        }
    }

    private fun group(n: Int, copies: Int = 2) = DuplicateGroup(1000L + n, (1..copies).map { c ->
        MediaFile("/none/f$c/report$n.pdf", "report$n.pdf", 1000L + n, FileKind.DOCUMENT, 1_700_000_000_000L + c, "/none/f$c")
    })

    private fun show(vararg groups: DuplicateGroup) {
        rule.runOnIdle { vm.showResultsForTest(groups.toList()) }
        rule.waitForIdle()
    }

    private fun showMany(n: Int) = show(*(1..n).map { group(it) }.toTypedArray())

    private fun scrollTo(text: String) =
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))

    private fun selected() = vm.state.value.selected

    @Test
    fun aFewFilesStayPlain() {
        showMany(2)
        rule.onNodeWithText("of 2 selected", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Scroll quickly").assertDoesNotExist()
    }

    @Test
    fun oneTapClearsThousands_theNextSelectsThemAgain() {
        showMany(2_000)
        val picks = selected()
        assertEquals(2_000, picks.size)
        scrollTo("Clear")
        rule.onNodeWithText("2,000 of 2,000 selected").assertExists()
        rule.onNodeWithText("Clear").performClick()
        rule.runOnIdle { assertTrue(selected().isEmpty()) }
        rule.onNodeWithText("Nothing selected").assertIsDisplayed()
        rule.onNodeWithText("Select all").performClick()
        rule.runOnIdle { assertEquals("one copy of each still stays", picks, selected()) }
    }

    @Test
    fun theHandleIsThereOnlyWhileTheListScrolls() {
        showMany(2_000)
        val handle = rule.onNodeWithContentDescription("Scroll quickly")
        handle.assertDoesNotExist()
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeUp() }
        handle.assertExists()
        rule.mainClock.advanceTimeBy(3_000)
        handle.assertDoesNotExist()
    }

    @Test
    fun draggingTheHandleReachesTheEnd() {
        showMany(2_000)
        // The handle goes when the list has been still for a moment, and waiting for a busy page takes longer than that.
        rule.mainClock.autoAdvance = false
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToIndex(12)
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithContentDescription("Scroll quickly").performTouchInput {
            swipe(center, center.copy(y = center.y + 10_000f), 500)
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        val list = rule.onAllNodes(hasScrollToNodeAction()).onFirst().fetchSemanticsNode()
        val texts = vm.state.value.groups.takeLast(5).map { it.files.first().name }
        assertTrue("one of the last groups is on screen: $list", texts.any { t ->
            rule.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
        })
    }

    @Test
    fun onlySelected_showsThoseFew_andKeepsThemWhenUnticked() {
        showMany(100)
        scrollTo("Clear")
        rule.onNodeWithText("Clear").performClick()
        val file = vm.state.value.groups[80].files[1]
        rule.runOnIdle { vm.toggle(file) }
        rule.onNodeWithContentDescription("Show only selected").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("report1.pdf")).assertCountEquals(0)
        scrollTo(file.name)
        rule.runOnIdle { vm.toggle(file) }
        rule.onAllNodes(hasText(file.name)).onFirst().assertExists()
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasContentDescription("Show all files"))
        // Other files, as after a clean: never stuck in a filtered, empty list.
        showMany(5)
        scrollTo("Clear")
        scrollTo("report5.pdf")
    }

    @Test
    fun aGroupWithManyCopiesIsFolded() {
        show(group(1, copies = 50))
        scrollTo("Show 45 more")
        assertEquals("all extras are selected, also the folded ones", 49, selected().size)
        rule.onNodeWithText("Show 45 more").performClick()
        scrollTo("Show fewer")
    }
}
