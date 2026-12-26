package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/*
 * One set of rules for every kind of screen: phones both ways round, foldables, tablets, split screen and desktop
 * windows. The limits are Material's window size classes. Screens ask how much room they have, never which device it is.
 */

/** From this width on (Material "medium"): navigation on the side, and things next to each other instead of stacked. */
val MEDIUM_WIDTH = 600.dp
/** From this width on (Material "expanded"): the preview opens beside the list instead of over it. */
val EXPANDED_WIDTH = 840.dp
/** Below this height (a phone on its side) nothing may be stacked that can stand side by side. */
val COMPACT_HEIGHT = 480.dp

/** The narrowest a card in a list, or a column on Home, is still comfortable to read. */
private val COLUMN_WIDTH = 330.dp
/** The widest a column of text and settings gets before lines are too long to read. */
val READING_WIDTH = 640.dp

/** The room the current screen has: the window, less the navigation and an open preview. */
val LocalRoom = compositionLocalOf { DpSize(400.dp, 800.dp) }

/** How many cards fit next to each other in [width]. */
fun columnsIn(width: Dp, spacing: Dp = 12.dp): Int = ((width + spacing) / (COLUMN_WIDTH + spacing)).toInt().coerceAtLeast(1)

/** There is room for a preview beside the list. */
fun fitsPane(window: DpSize): Boolean = window.width >= EXPANDED_WIDTH && window.height >= COMPACT_HEIGHT

/** Bars, cutouts and rounded corners on every side: a phone on its side has its camera there. */
val screenInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing
