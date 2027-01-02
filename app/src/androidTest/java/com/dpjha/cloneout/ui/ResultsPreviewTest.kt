package com.dpjha.cloneout.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.ResultsTab
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.SimilarPhoto
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The real results screen (MainScreen + ResultsScreen + MainViewModel, wrapped like MainActivity) with
 * real image files: open a file, then Previous / Next must switch the file shown, on both tabs.
 */
@RunWith(AndroidJUnit4::class)
class ResultsPreviewTest {
    @get:Rule val rule = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: MainViewModel
    private lateinit var exact: List<MediaFile>
    private lateinit var similar: List<MediaFile>

    private fun image(dir: String, name: String, color: Int, time: Long): MediaFile {
        val folder = File(app.cacheDir, "preview-test/$dir").apply { mkdirs() }
        val f = File(folder, name)
        val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        f.setLastModified(time)
        return MediaFile(f.absolutePath, name, f.length(), FileKind.IMAGE, time, folder.absolutePath)
    }

    @Before
    fun setUp() {
        val t = 1_700_000_000_000L
        // Same bytes in three folders: one exact-copy group.
        exact = listOf("Camera", "Download", "WhatsApp").mapIndexed { i, d -> image(d, "IMG_copy.png", Color.RED, t + i * 1000) }
        similar = listOf("shot_a.png", "shot_b.png", "shot_c.png").mapIndexed { i, n -> image("Burst", n, Color.rgb(0, 80 + i * 40, 200), t + i * 2000) }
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
        rule.runOnIdle {
            vm.showResultsForTest(
                listOf(DuplicateGroup(exact[0].size, exact)),
                listOf(SimilarGroup(similar.map { SimilarPhoto(it, 64, 48) }, "Taken together"))
            )
        }
        rule.waitForIdle()
    }

    private fun position(text: String) = rule.onNodeWithText(text, substring = true).assertIsDisplayed()

    private fun flipThrough(n: Int) {
        position("1 of $n")
        rule.onNodeWithContentDescription("Next").performClick()
        position("2 of $n")
        rule.onNodeWithContentDescription("Next").performClick()
        position("3 of $n")
        rule.onNodeWithContentDescription("Next").performClick()
        position("1 of $n")
        rule.onNodeWithContentDescription("Previous").performClick()
        position("3 of $n")
    }

    @Test
    fun exactTab_arrowsSwitchFiles() {
        // All three copies share a name; the tiles are in date order, so the first tile is copy 1.
        rule.onAllNodesWithContentDescription("IMG_copy.png")[0].performScrollTo().performClick()
        flipThrough(3)
    }

    /** Free users see a banner ad in the bottom bar, right under the preview's arrows. */
    @Test
    fun exactTab_withBannerAd_arrowsSwitchFiles() {
        rule.runOnIdle { vm.startAds() }
        Thread.sleep(8000) // let the test banner load
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("IMG_copy.png")[0].performScrollTo().performClick()
        flipThrough(3)
    }

    /**
     * The banner turns up after the results do. If it pushes the list up, a tap meant for a file lands on the
     * ad (seen on the Android 14 emulator), so its space has to be there from the start.
     */
    @Test
    fun bannerAdArriving_movesNothing() {
        fun listBottom() = rule.onAllNodes(hasScrollToNodeAction()).onFirst().fetchSemanticsNode().boundsInRoot.bottom
        val before = listBottom()
        rule.runOnIdle { vm.startAds() }
        rule.waitForIdle()
        assertEquals("the list when the banner is added", before, listBottom(), 0.5f)
        Thread.sleep(8000) // let the test banner load
        rule.waitForIdle()
        assertEquals("the list when the banner has loaded", before, listBottom(), 0.5f)
    }

    @Test
    fun twoCopies_arrowsSwitchBothWays() {
        rule.runOnIdle { vm.showResultsForTest(listOf(DuplicateGroup(exact[0].size, exact.take(2)))) }
        rule.onAllNodesWithContentDescription("IMG_copy.png")[0].performScrollTo().performClick()
        position("1 of 2")
        rule.onNodeWithContentDescription("Next").performClick()
        position("2 of 2")
        rule.onNodeWithContentDescription("Next").performClick()
        position("1 of 2")
        rule.onNodeWithContentDescription("Previous").performClick()
        position("2 of 2")
    }

    @Test
    fun swipingAPictureSwitchesFiles_inSimilarAndDuplicates() {
        fun swipeThrough() {
            position("1 of 3")
            rule.onAllNodes(isRoot()).onFirst().performTouchInput { swipeLeft(right * 0.9f, right * 0.1f) }
            rule.waitForIdle()
            position("2 of 3")
            rule.onAllNodes(isRoot()).onFirst().performTouchInput { swipeRight(right * 0.1f, right * 0.9f) }
            rule.waitForIdle()
            position("1 of 3")
            rule.onNodeWithContentDescription("Close").performClick()
        }
        rule.onAllNodesWithContentDescription("IMG_copy.png")[0].performScrollTo().performClick()
        swipeThrough()
        rule.runOnIdle { vm.setResultsTab(ResultsTab.SIMILAR) }
        rule.onNodeWithContentDescription("shot_a.png").performScrollTo().performClick()
        swipeThrough()
    }

    @Test
    fun similarTab_arrowsSwitchFiles() {
        rule.runOnIdle { vm.setResultsTab(ResultsTab.SIMILAR) }
        rule.onNodeWithContentDescription("shot_a.png").performScrollTo().performClick()
        flipThrough(3)
    }
}
