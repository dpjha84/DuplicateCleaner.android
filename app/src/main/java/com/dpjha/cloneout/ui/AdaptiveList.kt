package com.dpjha.cloneout.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.dpjha.cloneout.formatCount
import kotlin.math.roundToInt

/*
 * Every list of files uses these, so all of them adapt to how much there is in the same way: a short list is
 * just a list; a long one gets a handle to move through it quickly and a filter for what is selected.
 */

/** From this many entries on, a list is "long". */
const val LONG_LIST = 30
/** Groups before one tap for all of them is worth a line on the screen. */
const val BULK_FROM = 3
/** Rows of one group shown before the rest is folded. */
private const val ROWS_SHOWN = 5

/**
 * The list on every results screen: as many columns as fit, with [line]s across all of them. Long ones get a handle on
 * the right to drag, while they scroll. With [tiles] the entries are pictures, several to a row. [open] is the key of the entry whose preview is open: it is kept in sight beside the preview.
 */
@Composable
fun AdaptiveList(modifier: Modifier = Modifier, spacing: Dp = 12.dp, open: Any? = null, tiles: Boolean = false, content: LazyGridScope.() -> Unit) {
    val list = rememberLazyGridState()
    val width = LocalRoom.current.width - LIST_EDGE * 2
    val columns = if (tiles) (width / TILE_WIDTH).toInt().coerceIn(2, 8) else columnsIn(width)
    KeepOpenInSight(list, open, columns)
    Box(modifier) {
        LazyVerticalGrid(
            GridCells.Fixed(columns),
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(horizontal = LIST_EDGE, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
            horizontalArrangement = Arrangement.spacedBy(if (tiles) spacing else 12.dp),
            content = content
        )
        val long by remember { derivedStateOf { list.layoutInfo.totalItemsCount > LONG_LIST } }
        if (long) FastScroller(list, columns, Modifier.align(Alignment.CenterEnd))
    }
}

/** Something that goes across all columns: a summary, filters, a note. */
fun LazyGridScope.line(key: Any, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/**
 * Opening a preview beside the list makes the list narrower, which moves everything in it; and Previous / Next walk out
 * of it. Leaves room for one more entry on either side, so the next step is in sight too.
 */
@Composable
private fun KeepOpenInSight(list: LazyGridState, open: Any?, columns: Int) {
    var index by remember { mutableIntStateOf(-1) }
    // While composing: the list still has the places from before it got narrower.
    if (open != null) list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == open }?.let { index = it.index }
    val beside = LocalPreviewBeside.current
    LaunchedEffect(open, columns, beside) {
        if (!beside || open == null || index < 0) return@LaunchedEffect
        withFrameNanos { }
        val info = list.layoutInfo
        val at = info.visibleItemsInfo.firstOrNull { it.key == open }
        val whole = at != null && at.offset.y >= 0 && at.offset.y + at.size.height <= info.viewportEndOffset
        val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
        val atEdge = at != null && (at.index <= list.firstVisibleItemIndex || at.index >= last)
        if (!whole || atEdge) list.scrollToItem(((at?.index ?: index) - 1).coerceAtLeast(0))
    }
}

@Composable
private fun FastScroller(list: LazyGridState, columns: Int, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var dragged by remember { mutableStateOf(false) }
    var at by remember { mutableFloatStateOf(0f) }
    val shown by remember(columns) {
        derivedStateOf {
            val info = list.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()
            val rest = (info.totalItemsCount - info.visibleItemsInfo.size).coerceAtLeast(1)
            if (!list.canScrollForward) 1f
            else if (first == null) 0f
            else ((first.index + columns * list.firstVisibleItemScrollOffset.toFloat() / first.size.height.coerceAtLeast(1)) / rest).coerceIn(0f, 1f)
        }
    }
    // Only while the list moves: at rest it would lie over the page for nothing, and take taps meant for a tick.
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.drop(1).collectLatest {
            moving = true
            delay(HANDLE_STAYS_MS)
            moving = false
        }
    }
    if (!moving && !dragged) return
    BoxWithConstraints(modifier.fillMaxHeight().padding(vertical = 8.dp).width(HANDLE_TOUCH)) {
        val room = with(LocalDensity.current) { (maxHeight - HANDLE_HEIGHT).toPx() }.coerceAtLeast(1f)
        // Only the handle takes touches: the checkboxes next to it stay easy to hit.
        Box(
            Modifier
                .offset { IntOffset(0, ((if (dragged) at else shown) * room).roundToInt()) }
                .size(HANDLE_TOUCH, HANDLE_HEIGHT)
                .semantics { contentDescription = "Scroll quickly" }
                .draggable(
                    rememberDraggableState { delta ->
                        at = (at + delta / room).coerceIn(0f, 1f)
                        val target = (at * (list.layoutInfo.totalItemsCount - 1)).roundToInt().coerceAtLeast(0)
                        scope.launch { list.scrollToItem(target) }
                    },
                    Orientation.Vertical,
                    startDragImmediately = true,
                    onDragStarted = { at = shown; dragged = true },
                    onDragStopped = { dragged = false }
                ),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                Modifier
                    .padding(end = 3.dp)
                    .size(if (dragged) 8.dp else 5.dp, HANDLE_HEIGHT)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = if (dragged) 1f else 0.45f))
            )
        }
    }
}

private val LIST_EDGE = 16.dp
/** Three pictures next to each other on a phone. */
private val TILE_WIDTH = 104.dp
private const val HANDLE_STAYS_MS = 1_500L
private val HANDLE_TOUCH = 20.dp
private val HANDLE_HEIGHT = 56.dp

/** The rows of one group: all of them when there are few, otherwise the first ones and a button for the rest. */
@Composable
fun <T : Any> GroupRows(items: List<T>, id: Any, row: @Composable (T) -> Unit) {
    var all by rememberSaveable(id) { mutableStateOf(false) }
    // One more row takes no more space than the button would.
    val shown = if (all || items.size <= ROWS_SHOWN + 1) items else items.take(ROWS_SHOWN)
    shown.forEach { row(it) }
    if (items.size > ROWS_SHOWN + 1) {
        TextButton(onClick = { all = !all }, modifier = Modifier.padding(start = 4.dp)) {
            Text(if (all) "Show fewer" else "Show ${formatCount(items.size - shown.size)} more")
        }
    }
}
