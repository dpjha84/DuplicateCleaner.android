@file:OptIn(ExperimentalMaterial3Api::class)

package com.dpjha.cloneout.ui

import com.dpjha.cloneout.canChangeTicks
import com.dpjha.cloneout.junk
import com.dpjha.cloneout.type
import com.dpjha.cloneout.junkReason
import com.dpjha.cloneout.oldDays
import com.dpjha.cloneout.orders
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Place
import com.dpjha.cloneout.QuickPick
import com.dpjha.cloneout.WA_LARGE_FLOOR
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.data.WaCategory
import com.dpjha.cloneout.data.isWaSent
import com.dpjha.cloneout.data.waCategoryOf
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.formatCount
import com.dpjha.cloneout.formatSize
import java.text.DateFormat
import java.util.Date

private val WA_SIZES = listOf(WA_LARGE_FLOOR to "5 MB+", 10L shl 20 to "10 MB+", 50L shl 20 to "50 MB+", 100L shl 20 to "100 MB+")
private val LARGE_SIZES = listOf(50L shl 20 to "50 MB+", 100L shl 20 to "100 MB+", 500L shl 20 to "500 MB+", 1024L shl 20 to "1 GB+")

/** Screenshots, large files, and old and sent WhatsApp files: a plain list, with what is likely junk ticked ([junk]). */
@Composable
fun ToolScreen(
    state: UiState,
    vm: MainViewModel,
    imageLoader: ImageLoader,
    pro: ProActions,
    onUpgradeAccess: () -> Unit = {}
) {
    val tool = state.tool ?: return
    var confirming by rememberSaveable { mutableStateOf(false) }
    var previewPath by rememberSaveable { mutableStateOf<String?>(null) }

    val forYou = remember(state.toolFiles, state.groups, state.tool, state.tickRules) { state.tickedList(tool.type, state.toolFiles).selected }
    val visible = remember(forYou, state.toolFiles, state.largeMinBytes, state.toolKind, state.waCategory, state.tool, state.fileOrder) {
        state.ordered(state.toolShown, forYou)
    }
    val pictures = remember(visible) { allPictures(visible) }
    /** "Only selected" is on: what was selected at that moment. Another filter starts afresh. */
    var only by remember(state.toolFiles, state.largeMinBytes, state.toolKind, state.waCategory, state.tool) { mutableStateOf<Set<String>?>(null) }
    val summary = remember(visible, state.toolSelected) { state.toolSummary(visible) }
    // Photos & videos only: say what this list leaves out (screenshots are photos, so nothing is missing).
    val limitedText = if (state.access != StorageAccess.MEDIA) null else when (tool) {
        Tool.LARGE -> "Allow full access to also list large documents, downloads and other files."
        Tool.WHATSAPP -> "Allow full access to also check WhatsApp documents, voice notes and files you sent."
        // The banner has its own words when only some photos were chosen.
        Tool.SCREENSHOTS -> if (state.onlyChosen) "" else null
    }
    val picks = remember(visible, state.tool) {
        QuickPick.entries.map { it to state.quickPickFiles(it, visible) }.filter { it.second.isNotEmpty() }
    }.map { (pick, files) ->
        Pick(if (pick == QuickPick.OLD) olderThan(state.cleanType.oldDays) else "Sent by you", files) { vm.toggleQuickPick(pick) }
    }
    val wa = state.place == Place.WHATSAPP

    Column(Modifier.fillMaxSize()) {
        TypeHeader(state, vm)

        when {
            state.toolRunning -> {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(Modifier.size(96.dp), strokeWidth = 8.dp)
                    Spacer(Modifier.height(24.dp))
                    Text(
                        when {
                            tool == Tool.LARGE -> "Looking for large files…"
                            tool == Tool.SCREENSHOTS -> "Looking for screenshots…"
                            else -> "Looking through WhatsApp…"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (state.toolScanned > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${countOf(state.toolScanned, "file")} checked",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            state.toolFiles.isEmpty() && state.onlyChosen -> EmptyState(
                Icons.Rounded.Search, CHOSEN_EMPTY_TITLE, CHOSEN_EMPTY_TEXT, Modifier.weight(1f), CHOSEN_EMPTY_ACTION, onUpgradeAccess
            )

            state.toolFiles.isEmpty() -> {
                if (limitedText != null) {
                    LimitedAccessBanner(state.onlyChosen, onUpgradeAccess, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), limitedText)
                }
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = when (tool) {
                        Tool.LARGE -> if (limitedText != null) "No large photos or videos" else "No large files"
                        Tool.WHATSAPP -> "Nothing old or sent"
                        Tool.SCREENSHOTS -> "No screenshots"
                    },
                    subtitle = when (tool) {
                        Tool.LARGE -> if (wa) "Nothing over 5 MB in WhatsApp." else "Nothing over 50 MB turned up on your device."
                        Tool.WHATSAPP -> "No WhatsApp files older than 3 months, and none that you sent."
                        Tool.SCREENSHOTS -> "There are no screenshots on this device."
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            else -> {
                AdaptiveList(Modifier.weight(1f), spacing = 8.dp, open = previewPath, tiles = pictures) {
                    line("hero") {
                        HeroSummary(
                            state,
                            visible.sumOf { it.size },
                            "in ${formatCount(visible.size)} " + when (tool) {
                                Tool.LARGE -> "large files"
                                Tool.WHATSAPP -> "old or sent files"
                                Tool.SCREENSHOTS -> "screenshots"
                            } + if (state.toolSelected.isEmpty()) " · nothing is selected yet" else "",
                            pro
                        )
                    }
                    line("filters") {
                        when (tool) {
                            Tool.LARGE -> LargeFilters(state, vm)
                            Tool.WHATSAPP -> WhatsAppFilters(state, vm)
                            Tool.SCREENSHOTS -> Unit
                        }
                    }
                    if (visible.size > 1) {
                        line("quick-picks") { QuickPicks(picks, state.toolSelected, state.order, state.cleanType.orders, vm::setOrder) }
                    }
                    val ticked = forYou.any { it in state.toolSelected }
                    if (ticked || state.cleanType.canChangeTicks(state.place)) line("ticked") { TickedNote(state.cleanType, state.place, state.tickRules, ticked, vm::setTickRules) }
                    if (wa) {
                        line("wa-note") {
                            Text(
                                "Chats stay. Cleaned photos and videos show as missing inside WhatsApp, and " +
                                    (if (state.access == StorageAccess.MEDIA) "your device's trash" else "Trash") +
                                    " can bring them back.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (visible.isEmpty()) {
                        line("none") {
                            Text(
                                "No files match these filters.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                            )
                        }
                    } else {
                        line("select-all") {
                            SelectAllRow(
                                summary.count, visible.size, only != null,
                                if (visible.size > LONG_LIST) ({ only = if (only == null) state.toolSelected else null }) else null,
                                vm::toggleSelectAllTool
                            )
                        }
                        items(only?.let { o -> visible.filter { it.path in o } } ?: visible, key = { it.path }) { file ->
                            ListedFile(
                                file = file,
                                asPicture = pictures,
                                note = listOfNotNull(
                                    if (file.path in state.toolDupes) "Extra copy" else if (tool == Tool.LARGE && !pictures) state.cleanType.junkReason(file, state.tickRules) else null,
                                    "Sent by you".takeIf { wa && isWaSent(file.path) }
                                ).joinToString(" · ").ifEmpty { null },
                                showFolder = tool == Tool.LARGE && !wa,
                                selected = file.path in state.toolSelected,
                                imageLoader = imageLoader,
                                onPreview = { previewPath = file.path },
                                onToggle = { vm.toggleTool(file) }
                            )
                        }
                    }
                    if (limitedText != null) {
                        line("limited") { LimitedAccessBanner(state.onlyChosen, onUpgradeAccess, text = limitedText) }
                    }
                }
                // Always asks: these aren't duplicates, often the only copy.
                BottomBar(state, summary) {
                    if (state.fits(summary.bytes)) confirming = true else pro.openPaywall()
                }
            }
        }
    }

    // Preview
    previewPath?.let { path ->
        val idx = visible.indexOfFirst { it.path == path }
        if (idx >= 0) {
            val cur = visible[idx]
            val on = cur.path in state.toolSelected
            PreviewDialog(
                files = visible,
                index = idx,
                imageLoader = imageLoader,
                statusText = if (on) "Selected to clean" else "Not selected",
                statusIsWarning = on,
                actionLabel = if (on) "Keep this" else "Clean this",
                actionIcon = if (on) Icons.Rounded.Check else Icons.Rounded.Delete,
                actionEnabled = true,
                onIndex = { previewPath = visible[it].path },
                onAction = { vm.toggleTool(cur) },
                onClose = { previewPath = null }
            )
        } else {
            LaunchedEffect(path) { previewPath = null }
        }
    }

    // Confirm
    if (confirming) {
        CleanConfirmDialog(
            state, summary,
            onConfirm = { confirming = false; vm.cleanSelected() },
            onDismiss = { confirming = false }
        )
    }
}

@Composable
private fun LargeFilters(state: UiState, vm: MainViewModel) {
    // Types present among the files that pass the size filter.
    val kinds = remember(state.toolFiles, state.largeMinBytes) {
        state.toolFiles.filter { it.size >= state.largeMinBytes }.groupingBy { it.kind }.eachCount()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (state.place == Place.WHATSAPP) WA_SIZES else LARGE_SIZES).forEach { (bytes, label) ->
                FilterChip(
                    selected = state.largeMinBytes == bytes,
                    onClick = { vm.setLargeMin(bytes) },
                    label = { Text(label) }
                )
            }
        }
        if (kinds.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.toolKind == null,
                    onClick = { vm.setToolKind(null) },
                    label = { Text("All types") }
                )
                kinds.entries.sortedByDescending { it.value }.forEach { (kind, n) ->
                    FilterChip(
                        selected = state.toolKind == kind,
                        onClick = { vm.setToolKind(if (state.toolKind == kind) null else kind) },
                        label = { Text("${kind.label} ${formatCount(n)}") },
                        leadingIcon = { Icon(kind.icon, null, Modifier.size(18.dp)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WhatsAppFilters(state: UiState, vm: MainViewModel) {
    val sizes = remember(state.toolFiles) {
        val m = HashMap<WaCategory, Long>()
        state.toolFiles.forEach { m[waCategoryOf(it.path)] = (m[waCategoryOf(it.path)] ?: 0L) + it.size }
        m
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = state.waCategory == null,
            onClick = { vm.setWaCategory(null) },
            label = { Text("All") }
        )
        sizes.entries.sortedByDescending { it.value }.forEach { (cat, bytes) ->
            FilterChip(
                selected = state.waCategory == cat,
                onClick = { vm.setWaCategory(if (state.waCategory == cat) null else cat) },
                label = { Text("${cat.label} ${formatSize(bytes)}") }
            )
        }
    }
}
