package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The video preview shows a Play button (it used to be a still frame with no hint), plays, and comes back. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class VideoPreviewTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun videoShowsPlayButtonLengthAndPlays() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "e2e/clip.mp4")
        TestVideo.write(file, seconds = 2)
        val media = MediaFile(file.path, file.name, file.length(), FileKind.VIDEO, file.lastModified(), "e2e")

        rule.setContent {
            MaterialTheme {
                OverlayRoot {
                    Box(Modifier.fillMaxSize()) {
                        val context = LocalContext.current
                        val loader = remember { ImageLoader(context) }
                        PreviewDialog(
                            files = listOf(media), index = 0, imageLoader = loader,
                            statusText = "Not selected", statusIsWarning = false,
                            actionLabel = "Select to clean", actionIcon = Icons.Rounded.Delete, actionEnabled = true,
                            onIndex = {}, onAction = {}, onClose = {}
                        )
                    }
                }
            }
        }

        rule.waitUntilAtLeastOneExists(hasContentDescription("Play"), 10_000)
        rule.onNodeWithContentDescription("Play").assertIsDisplayed()
        // The length appears once the video is ready.
        rule.waitUntilAtLeastOneExists(hasText("0:02"), 15_000)

        rule.onNodeWithContentDescription("Play").performClick()
        // Playing: the button steps aside…
        rule.waitUntilDoesNotExist(hasContentDescription("Play"), 5_000)
        // …and comes back when the clip ends.
        rule.waitUntilAtLeastOneExists(hasContentDescription("Play"), 15_000)
        file.delete()
    }
}
