package com.dpjha.cloneout.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Place
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.formatCount
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.type
import com.dpjha.cloneout.types

// What every storage's screen shares: the header, one tab per clean type, and what else there is to clean.

val CleanType.icon: ImageVector
    get() = when (this) {
        CleanType.DUPLICATES -> Icons.Rounded.ContentCopy
        CleanType.SIMILAR -> Icons.Rounded.PhotoLibrary
        CleanType.SCREENSHOTS -> Icons.Rounded.Screenshot
        CleanType.LARGE -> Icons.Rounded.Storage
        CleanType.OLD_SENT -> Icons.Rounded.History
        CleanType.ON_DEVICE -> Icons.Rounded.PhoneAndroid
    }

@Composable
fun StorageHeader(title: String, onBack: () -> Unit, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        actions()
    }
}

/** The tabs of a storage. They share the width where they all fit, and scroll on a narrow window. */
@Composable
fun TypeTabs(state: UiState, types: List<CleanType>, count: (CleanType) -> Int?, onPick: (CleanType) -> Unit) {
    val current = state.cleanType
    val index = types.indexOf(current).coerceAtLeast(0)
    val tabs = @Composable {
        types.forEach { type ->
            SectionTab(
                selected = type == current,
                onClick = { onPick(type) },
                icon = {
                    if (type == CleanType.SIMILAR && state.similarRunning) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(if (type == CleanType.SIMILAR && !state.isPro) Icons.Rounded.Lock else type.icon, null, Modifier.size(20.dp))
                },
                text = type.label + (count(type)?.let { " " + formatCount(it) } ?: "")
            )
        }
    }
    if (LocalRoom.current.width >= TAB_ROOM * types.size) {
        TabRow(selectedTabIndex = index, containerColor = Color.Transparent, tabs = tabs)
    } else {
        ScrollableTabRow(selectedTabIndex = index, containerColor = Color.Transparent, edgePadding = 4.dp, tabs = tabs)
    }
}

/** What the longest label needs, with its icon. */
private val TAB_ROOM = 150.dp

/** The header and tabs of the device and WhatsApp. */
@Composable
fun PlaceTop(state: UiState, vm: MainViewModel, actions: @Composable RowScope.() -> Unit = {}) {
    StorageHeader(if (state.place == Place.WHATSAPP) "WhatsApp" else "Device", vm::leaveResults, actions = actions)
    TypeTabs(state, state.place.types, state::countOf, vm::showType)
}

/** One line of "what else there is": a clean type of the same storage, or WhatsApp. */
class MoreToClean(val icon: ImageVector, val title: String, val text: String, val bytes: Long?, val open: () -> Unit)

/** After the duplicates, or instead of them when there are none: what the other tabs can free. */
fun LazyGridScope.moreToClean(rows: List<MoreToClean>) {
    if (rows.isEmpty()) return
    line("more") { SectionTitle("More to clean", Modifier.padding(top = 8.dp)) }
    items(rows, key = { "more " + it.title }) { ToolCard(it.icon, it.title, it.text, size = it.bytes, onClick = it.open) }
}

fun similarRow(photos: Int, open: () -> Unit) =
    if (photos < 2) null else MoreToClean(CleanType.SIMILAR.icon, "Similar photos", "Bursts, edits and near-copies among ${countOf(photos, "photo")}", null, open)

fun listRow(type: CleanType, title: String, files: List<MediaFile>?, open: () -> Unit) =
    if (files.isNullOrEmpty()) null else MoreToClean(type.icon, title, countOf(files.size, if (type == CleanType.SCREENSHOTS) "screenshot" else "file"), files.sumOf { it.size }, open)

/** A selection in one tap: [label] and the files it picks. */
class Pick(val label: String, val files: List<MediaFile>, val toggle: () -> Unit)

/**
 * One-tap selections. A chip is on when every file it matches (among those shown) is selected;
 * tapping it selects them all, or unselects them when it is on.
 */
@Composable
fun QuickPicks(picks: List<Pick>, selected: Set<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("Quick select")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            picks.forEach { pick ->
                val on = pick.files.all { it.path in selected }
                FilterChip(
                    selected = on,
                    onClick = pick.toggle,
                    label = { Text(pick.label + " · " + formatSize(pick.files.sumOf { it.size })) },
                    leadingIcon = if (on) {
                        { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                    } else null
                )
            }
        }
    }
}

fun olderThan(days: Int) = if (days >= 90) "Older than ${days / 30} months" else "Older than $days days"

/** The open photo of a group of similar ones, on any storage. */
@Composable
fun SimilarPreview(state: UiState, path: String, imageLoader: ImageLoader, vm: MainViewModel, enabled: Boolean = true, onPath: (String?) -> Unit) {
    val group = state.similarGroups.firstOrNull { g -> g.photos.any { it.file.path == path } }
    if (group == null) {
        LaunchedEffect(path) { onPath(null) }
        return
    }
    val photos = group.photos
    val idx = photos.indexOfFirst { it.file.path == path }.coerceAtLeast(0)
    val cur = photos[idx]
    val remove = cur.file.path in state.similarSelected
    PreviewDialog(
        files = photos.map { it.file },
        index = idx,
        imageLoader = imageLoader,
        statusText = (if (remove) "Will be cleaned" else "Keep") +
            " · ${cur.width}×${cur.height} · ${formatSize(cur.file.size)}" + (if (idx == 0) " · Best shot" else "") +
            (state.cloud.noteOn(cur.file)?.let { " · $it" } ?: ""),
        statusIsWarning = remove,
        actionLabel = if (remove) "Keep this" else "Clean this",
        actionIcon = if (remove) Icons.Rounded.Check else Icons.Rounded.Delete,
        actionEnabled = enabled,
        onIndex = { onPath(photos[it].file.path) },
        onAction = { vm.toggleSimilar(cur.file) },
        onClose = { onPath(null) }
    )
}
