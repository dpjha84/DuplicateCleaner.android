package com.dpjha.cloneout.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember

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
    // Compose updates a captured lambda in place, so the instance never changes and a plain state holding
    // it would never tell the layer to redraw (Previous / Next did nothing). This slot uses a never-equal
    // policy and is written after every composition of the caller, so the layer recomposes with the
    // caller's latest values each time.
    val slot = remember { mutableStateOf(content, neverEqualPolicy()) }
    SideEffect { slot.value = content }
    DisposableEffect(host) {
        val layer: @Composable () -> Unit = { slot.value() }
        host.content.value = layer
        onDispose { if (host.content.value === layer) host.content.value = null }
    }
}
