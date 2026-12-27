package com.dpjha.cloneout.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.dpjha.cloneout.HomeCounts
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.cloud.CloudAccount
import com.dpjha.cloneout.cloud.CloudCard
import com.dpjha.cloneout.data.AndroidMediaIndex
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Home's banner with the device and a cloud: whole words, and the device's buttons with the device's space. */
class HomeBannerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val size = mutableStateOf(360 to 1f)

    private fun gb(n: Double) = (n * (1L shl 30)).toLong()

    private fun show() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val drive = FakeCloud()
        lateinit var vm: MainViewModel
        rule.runOnUiThread { vm = MainViewModel(app, FakeStore(), AndroidMediaIndex(app), listOf(drive)) }
        val s = vm.state.value
        val state = s.copy(
            access = StorageAccess.FULL, storage = StorageInfo(gb(100.4), gb(14.9)),
            homeCounts = HomeCounts(gb(1.4), 900, gb(0.276), 300, gb(8.8)),
            cloud = s.cloud.copy(cards = listOf(CloudCard(drive.info, CloudAccount("a@example.com", gb(50.9), gb(100.0), 0), gb(0.063))))
        )
        rule.setContent {
            AppTheme(s.themeMode, s.dynamicColor) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, size.value.second)) {
                    Box(androidx.compose.ui.Modifier.requiredWidth(size.value.first.dp)) { HomeScreen(state, vm, {}) }
                }
            }
        }
    }

    @Test fun shortcutNamesAreNeverCut() {
        show()
        val cut = mutableListOf<String>()
        for (width in listOf(320, 360, 412)) for (font in listOf(1f, 1.15f, 1.3f, 1.5f, 2f)) {
            rule.runOnIdle { size.value = width to font }
            for (name in listOf("Screenshots", "Large files")) {
                val found = mutableListOf<TextLayoutResult>()
                val node = rule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
                node.config[SemanticsActions.GetTextLayoutResult].action!!(found)
                // The room it got against the room the whole name takes.
                val needs = found.single().multiParagraph.intrinsics.maxIntrinsicWidth
                if (node.size.width + 1 < needs) cut += "$name at $width dp, font $font: ${node.size.width} of $needs"
            }
        }
        assertEquals("Cut off", emptyList<String>(), cut)
    }

    @Test fun cloudSpaceComesAfterEverythingAboutTheDevice() {
        show()
        fun top(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        val cloud = top("50.9 GB of 100.0 GB used")
        listOf("85.5 GB of 100.4 GB used", "Find duplicates", "8.8 GB").forEach { assertTrue("$it is below the cloud's space", top(it) < cloud) }
        assertTrue("The cloud left the banner", cloud < top("Also clean"))
    }
}
