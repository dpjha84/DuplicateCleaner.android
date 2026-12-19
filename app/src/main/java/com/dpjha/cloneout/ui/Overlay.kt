package com.dpjha.cloneout.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/**
 * Full-screen layers drawn in the activity's own window, above the Scaffold.
 *
 * Used instead of a Compose Dialog for the file preview: a Dialog gets its own window, and on some
 * phones that window does not get correct navigation-bar insets, which clipped the bottom buttons.
 * The activity window is edge-to-edge, so insets inside it are reliable.
 */
class OverlayHost(internal val content: MutableState<(@Composable () -> Unit)?>)

val LocalOverlayHost = compositionLocalOf<OverlayHost?> { null }

/** Shows [content] full screen while this call stays in the composition. */
@Composable
fun FullScreenOverlay(content: @Composable () -> Unit) {
    val host = LocalOverlayHost.current
    if (host == null) {
        // No host (e.g. a preview tool): draw in place.
        content()
        return
    }
    val latest by rememberUpdatedState(content)
    DisposableEffect(host) {
        val layer: @Composable () -> Unit = { latest() }
        host.content.value = layer
        onDispose { if (host.content.value === layer) host.content.value = null }
    }
}
