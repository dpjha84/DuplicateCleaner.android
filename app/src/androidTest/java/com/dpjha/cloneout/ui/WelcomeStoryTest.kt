package com.dpjha.cloneout.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dpjha.cloneout.cloud.CloudCard
import com.dpjha.cloneout.cloud.CloudInfo
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The welcome story: moves by itself, by tap and by swipe, pauses, stands still when asked, and always offers the scan. */
@RunWith(AndroidJUnit4::class)
class WelcomeStoryTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val left = mutableListOf<String>()
    private val drive = CloudCard(CloudInfo("gdrive", "Google Drive", 30, ""))

    private fun open(still: Boolean, clouds: List<CloudCard> = listOf(drive), fontScale: Float = 1f) {
        if (!still) rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AppTheme(com.dpjha.cloneout.data.ThemeMode.LIGHT, false, onGradient = true) {
                    WelcomeScreen(
                        storage = StorageInfo(total = 128_000_000_000, free = 28_000_000_000), clouds = clouds,
                        onScan = { left += "scan:$it" }, onCloud = { id, s -> left += "$id:$s" },
                        onSkip = { left += "skip:$it" }, onBack = { left += "back:$it" }, still = still
                    )
                }
            }
        }
        if (!still) rule.mainClock.advanceTimeByFrame()
    }

    private fun onSlide(title: String) {
        rule.onNodeWithText(title).assertIsDisplayed()
        rule.onNodeWithText("Scan my device").assertIsDisplayed()
    }

    @Test
    fun movesOnByItself_andStopsAtTheLastSlide() {
        open(still = false)
        val titles = listOf(PHOTOS, WHATSAPP, CLOUD, CONTROL)
        titles.forEach {
            onSlide(it)
            rule.mainClock.advanceTimeBy(4_200)
        }
        rule.mainClock.advanceTimeBy(20_000)
        onSlide(CONTROL)
        assertEquals("nothing starts without a tap", emptyList<String>(), left)
    }

    @Test
    fun holdingPauses_lettingGoCarriesOnFromThere() {
        open(still = false)
        val picture = rule.onNodeWithContentDescription("Next slide")
        rule.mainClock.advanceTimeBy(2_000)
        picture.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(10_000)
        onSlide(PHOTOS)
        picture.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(500)
        onSlide(PHOTOS)
        rule.mainClock.advanceTimeBy(2_000)
        onSlide(WHATSAPP)
    }

    @Test
    fun standsStill_tapsAndSwipesMove() {
        open(still = true)
        rule.mainClock.advanceTimeBy(20_000)
        onSlide(PHOTOS)
        rule.onNodeWithContentDescription("Previous slide").assertDoesNotExist()
        rule.onNodeWithContentDescription("Next slide").performClick()
        onSlide(WHATSAPP)
        rule.onNodeWithContentDescription("Previous slide").performClick()
        onSlide(PHOTOS)
        rule.onNodeWithText(PHOTOS).performTouchInput { swipeLeft() }
        onSlide(WHATSAPP)
        rule.onNodeWithText(WHATSAPP).performTouchInput { swipeRight() }
        onSlide(PHOTOS)
    }

    @Test
    fun everyWayOutNamesItsSlide_andDriveIsOnTheCloudAndLastSlide() {
        open(still = true)
        rule.onNodeWithText("Scan my device").performClick()
        rule.onNodeWithText("Scan Google Drive").assertDoesNotExist()
        repeat(2) { rule.onNodeWithContentDescription("Next slide").performClick() }
        onSlide(CLOUD)
        rule.onNodeWithText("Scan Google Drive").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("Next slide").performClick()
        rule.onNodeWithText("used on this device", substring = true).assertIsDisplayed()
        // The story stops here, so every choice is here.
        rule.onNodeWithText("Scan Google Drive").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("Next slide").assertDoesNotExist()
        rule.onNodeWithText("Skip").performClick()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(listOf("scan:photos", "gdrive:cloud", "gdrive:control", "skip:control", "back:control"), left) }
    }

    @Test
    fun hugeFont_keepsEveryButtonOnScreen() {
        open(still = true, fontScale = 2f)
        repeat(4) { i ->
            rule.onNodeWithText("Skip").assertIsDisplayed()
            rule.onNodeWithText("Scan my device").assertIsDisplayed()
            if (i > 1) rule.onNodeWithText("Scan Google Drive").assertIsDisplayed()
            if (i < 3) rule.onNodeWithContentDescription("Next slide").performClick()
        }
        rule.onRoot().assertIsDisplayed()
    }

    private companion object {
        const val PHOTOS = "Clear duplicate photos"
        const val WHATSAPP = "Tidy up WhatsApp"
        const val CLOUD = "Clean your cloud too"
        const val CONTROL = "You stay in control"
    }
}
