package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoader
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The preview's Previous / Next arrows and its Keep / Clean button, hosted the way the app hosts them:
 * an [OverlayRoot] around a Scaffold, with the screen that owns the preview inside the Scaffold body.
 */
@RunWith(AndroidJUnit4::class)
class PreviewArrowsTest {
    @get:Rule val rule = createComposeRule()

    private val files = listOf("alpha.zip", "bravo.zip", "charlie.zip").mapIndexed { i, n ->
        MediaFile("/sdcard/Test/$n", n, 1000L + i, FileKind.ARCHIVE, 1_700_000_000_000L + i, "/sdcard/Test")
    }

    /** Same shape as ResultsScreen: preview state lives in the screen, the preview reads it. */
    private fun setUpScreen() {
        rule.setContent {
            MaterialTheme {
                OverlayRoot {
                    Scaffold(bottomBar = {
                        NavigationBar { NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Rounded.Home, null) }, label = { Text("Home") }) }
                    }) { padding ->
                        Box(Modifier.fillMaxSize().padding(padding)) {
                            val context = LocalContext.current
                            val imageLoader = remember { ImageLoader(context) }
                            var previewPath by remember { mutableStateOf<String?>(null) }
                            var selected by remember { mutableStateOf(setOf<String>()) }
                            Column {
                                files.forEach { f -> TextButton(onClick = { previewPath = f.path }) { Text("open ${f.name}") } }
                            }
                            previewPath?.let { path ->
                                val idx = files.indexOfFirst { it.path == path }
                                val remove = files[idx].path in selected
                                PreviewDialog(
                                    files = files,
                                    index = idx,
                                    imageLoader = imageLoader,
                                    statusText = if (remove) "Will be cleaned" else "Keep",
                                    statusIsWarning = remove,
                                    actionLabel = if (remove) "Keep this" else "Clean this",
                                    actionIcon = if (remove) Icons.Rounded.Check else Icons.Rounded.Delete,
                                    actionEnabled = true,
                                    onIndex = { previewPath = files[it].path },
                                    onAction = { val p = files[idx].path; selected = if (p in selected) selected - p else selected + p },
                                    onClose = { previewPath = null }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun assertShowing(name: String, position: String) {
        rule.onNodeWithText(name).assertIsDisplayed()
        rule.onNodeWithText(position, substring = true).assertIsDisplayed()
    }

    @Test
    fun nextAndPreviousSwitchFiles() {
        setUpScreen()
        rule.onNodeWithText("open alpha.zip").performClick()
        assertShowing("alpha.zip", "1 of 3")

        rule.onNodeWithContentDescription("Next").performClick()
        assertShowing("bravo.zip", "2 of 3")

        rule.onNodeWithContentDescription("Next").performClick()
        assertShowing("charlie.zip", "3 of 3")

        rule.onNodeWithContentDescription("Next").performClick()
        assertShowing("alpha.zip", "1 of 3")

        rule.onNodeWithContentDescription("Previous").performClick()
        assertShowing("charlie.zip", "3 of 3")

        rule.onNodeWithContentDescription("Previous").performClick()
        assertShowing("bravo.zip", "2 of 3")
    }

    private fun swipe(left: Boolean) {
        rule.onRoot().performTouchInput { if (left) swipeLeft(right * 0.9f, right * 0.1f) else swipeRight(right * 0.1f, right * 0.9f) }
        rule.waitForIdle()
    }

    @Test
    fun swipingSwitchesFiles_andTheButtonFollows() {
        setUpScreen()
        rule.onNodeWithText("open alpha.zip").performClick()
        rule.onNodeWithText("Clean this").performClick()
        swipe(left = true)
        assertShowing("bravo.zip", "2 of 3")
        rule.onNodeWithText("Clean this").assertIsDisplayed()
        swipe(left = true)
        assertShowing("charlie.zip", "3 of 3")
        // The end is the end; the arrows still go round, and swiping goes on from there.
        swipe(left = true)
        assertShowing("charlie.zip", "3 of 3")
        rule.onNodeWithContentDescription("Next").performClick()
        assertShowing("alpha.zip", "1 of 3")
        rule.onNodeWithText("Keep this").assertIsDisplayed()
        swipe(left = true)
        assertShowing("bravo.zip", "2 of 3")
        swipe(left = false)
        assertShowing("alpha.zip", "1 of 3")
    }

    @Test
    fun aShortSlowSwipeIsEnough() {
        setUpScreen()
        rule.onNodeWithText("open alpha.zip").performClick()
        rule.onRoot().performTouchInput { swipeLeft(right * 0.7f, right * 0.4f, 1_500) }
        rule.waitForIdle()
        assertShowing("bravo.zip", "2 of 3")
        rule.onRoot().performTouchInput { swipeRight(right * 0.4f, right * 0.7f, 1_500) }
        rule.waitForIdle()
        assertShowing("alpha.zip", "1 of 3")
    }

    @Test
    fun cleanButtonUpdatesAndFollowsTheShownFile() {
        setUpScreen()
        rule.onNodeWithText("open alpha.zip").performClick()
        rule.onNodeWithText("Clean this").performClick()
        rule.onNodeWithText("Keep this").assertIsDisplayed()
        rule.onNodeWithText("Will be cleaned").assertIsDisplayed()

        // The next file is still kept, so the button must say "Clean this" again.
        rule.onNodeWithContentDescription("Next").performClick()
        assertShowing("bravo.zip", "2 of 3")
        rule.onNodeWithText("Clean this").assertIsDisplayed()
    }

    @Test
    fun closeHidesThePreview() {
        setUpScreen()
        rule.onNodeWithText("open bravo.zip").performClick()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("2 of 3", substring = true).assertDoesNotExist()
    }
}
