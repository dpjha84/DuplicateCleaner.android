package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize

/**
 * The layer for the file preview, drawn in the activity's own window: beside the list on a wide window, over
 * everything on a small one.
 *
 * Used instead of a Compose Dialog: a Dialog gets its own window, and on some phones that window does not get
 * correct navigation-bar insets, which clipped the bottom buttons. The activity window is edge-to-edge, so
 * insets inside it are reliable.
 */
class OverlayHost(internal val content: MutableState<(@Composable () -> Unit)?>) {
    /** The file whose preview is open, to mark it in the list. */
    var openPath: String? by mutableStateOf(null)
        internal set
}

/** An open preview is beside the list, not over it. */
val LocalPreviewBeside = compositionLocalOf { false }

val LocalOverlayHost = compositionLocalOf<OverlayHost?> { null }

/** Hosts the [PreviewLayer] of everything in [content]. Also tells [content] how big the window is ([LocalRoom]). */
@Composable
fun OverlayRoot(content: @Composable () -> Unit) {
    val overlay = remember { OverlayHost(mutableStateOf(null)) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val window = DpSize(maxWidth, maxHeight)
        val layer = overlay.content.value
        val beside = layer != null && fitsPane(window)
        CompositionLocalProvider(LocalOverlayHost provides overlay, LocalRoom provides window, LocalPreviewBeside provides beside) {
            Row(Modifier.fillMaxSize()) {
                // Always the same place in the tree, so opening a preview doesn't reset the list.
                Box(
                    Modifier.weight(1f).fillMaxHeight().then(
                        if (beside) Modifier.consumeWindowInsets(screenInsets.only(WindowInsetsSides.End)) else Modifier
                    )
                ) { content() }
                if (beside) {
                    VerticalDivider()
                    Box(Modifier.weight(1f).fillMaxHeight().consumeWindowInsets(screenInsets.only(WindowInsetsSides.Start))) {
                        layer?.invoke()
                    }
                }
            }
            if (!beside) layer?.invoke()
        }
    }
}

/** Shows [content], the preview of the file at [path], while this call stays in the composition. */
@Composable
fun PreviewLayer(path: String, content: @Composable () -> Unit) {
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
    SideEffect {
        slot.value = content
        host.openPath = path
    }
    DisposableEffect(host) {
        val layer: @Composable () -> Unit = { slot.value() }
        host.content.value = layer
        onDispose {
            if (host.content.value === layer) {
                host.content.value = null
                host.openPath = null
            }
        }
    }
}
