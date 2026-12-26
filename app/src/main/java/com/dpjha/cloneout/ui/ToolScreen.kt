@file:OptIn(ExperimentalMaterial3Api::class)

package com.dpjha.cloneout.ui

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
import com.dpjha.cloneout.QuickPick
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

private val LARGE_SIZES = listOf(50L shl 20 to "50 MB+", 100L shl 20 to "100 MB+", 500L shl 20 to "500 MB+", 1024L shl 20 to "1 GB+")

/** Large files and WhatsApp media: a plain list of files, nothing selected until the user picks. */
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

    val visible = remember(state.toolFiles, state.largeMinBytes, state.toolKind, state.waCategory, state.tool) {
        state.toolVisible
    }
    /** "Only selected" is on: what was selected at that moment. Another filter starts afresh. */
    var only by remember(state.toolFiles, state.largeMinBytes, state.toolKind, state.waCategory, state.tool) { mutableStateOf<Set<String>?>(null) }
    val summary = remember(visible, state.toolSelected) { state.toolSummary(visible) }
    // Photos & videos only: say what this list leaves out (screenshots are photos, so nothing is missing).
    val limitedText = if (state.access != StorageAccess.MEDIA) null else when (tool) {
        Tool.LARGE -> "Allow full access to also list large documents, downloads and other files."
        Tool.WHATSAPP -> "Allow full access to also check WhatsApp documents, voice notes and files you sent."
        Tool.SCREENSHOTS -> null
    }
    val title = when (tool) {
        Tool.LARGE -> "Large files"
        Tool.WHATSAPP -> "WhatsApp"
        Tool.SCREENSHOTS -> "Screenshots"
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::leaveResults) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }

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
                            state.toolHashing -> "Finding duplicate copies…"
                            else -> "Looking through WhatsApp media…"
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
                    Spacer(Modifier.height(24.dp))
                    OutlinedButton(onClick = vm::leaveResults) {
                        Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Cancel")
                    }
                }
            }

            state.toolFiles.isEmpty() -> {
                if (limitedText != null) {
                    LimitedAccessBanner(onUpgradeAccess, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), limitedText)
                }
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = when (tool) {
                        Tool.LARGE -> if (limitedText != null) "No large photos or videos" else "No large files"
                        Tool.WHATSAPP -> if (limitedText != null) "No WhatsApp photos or videos" else "No WhatsApp media found"
                        Tool.SCREENSHOTS -> "No screenshots"
                    },
                    subtitle = when (tool) {
                        Tool.LARGE -> "Nothing over 50 MB turned up on your device."
                        Tool.WHATSAPP -> "WhatsApp isn't installed here, or it hasn't saved any media on this device."
                        Tool.SCREENSHOTS -> "There are no screenshots on this device."
                    },
                    actionLabel = "Back to Home",
                    onAction = vm::leaveResults,
                    modifier = Modifier.weight(1f)
                )
            }

            else -> {
                AdaptiveList(Modifier.weight(1f), spacing = 8.dp, open = previewPath) {
                    line("hero") {
                        HeroSummary(
                            state,
                            visible.sumOf { it.size },
                            "in ${formatCount(visible.size)} " + when (tool) {
                                Tool.LARGE -> "large files"
                                Tool.WHATSAPP -> "WhatsApp files"
                                Tool.SCREENSHOTS -> "screenshots"
                            } + when {
                                state.toolDupes.isNotEmpty() && state.toolSelected.containsAll(state.toolDupes) ->
                                    " · extra copies are selected, one of each stays"
                                state.toolSelected.isEmpty() -> " · nothing is selected yet"
                                else -> ""
                            },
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
                    if (tool != Tool.LARGE) {
                        line("quick-picks") { QuickPicks(state, visible, vm) }
                    }
                    if (tool == Tool.WHATSAPP) {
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
                            ToolRow(
                                file = file,
                                tool = tool,
                                duplicate = file.path in state.toolDupes,
                                selected = file.path in state.toolSelected,
                                imageLoader = imageLoader,
                                onPreview = { previewPath = file.path },
                                onToggle = { vm.toggleTool(file) }
                            )
                        }
                    }
                    if (limitedText != null) {
                        line("limited") { LimitedAccessBanner(onUpgradeAccess, text = limitedText) }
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
                actionLabel = if (on) "Keep this file" else "Select to clean",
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

/**
 * One-tap selections. A chip is on when every file it matches (among those shown) is selected;
 * tapping it selects them all, or unselects them when it is on.
 */
@Composable
private fun QuickPicks(state: UiState, visible: List<MediaFile>, vm: MainViewModel) {
    val picks = remember(visible, state.toolDupes, state.tool) {
        listOf(QuickPick.DUPLICATES, QuickPick.OLD, QuickPick.SENT)
            .map { it to state.quickPickFiles(it, visible) }
            .filter { it.second.isNotEmpty() }
    }
    if (picks.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("Quick select")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            picks.forEach { (pick, files) ->
                val on = files.all { it.path in state.toolSelected }
                FilterChip(
                    selected = on,
                    onClick = { vm.toggleQuickPick(pick) },
                    label = {
                        Text(
                            when (pick) {
                                QuickPick.DUPLICATES -> "Extra copies"
                                QuickPick.OLD -> if (state.oldDays >= 90) "Older than 3 months" else "Older than ${state.oldDays} days"
                                QuickPick.SENT -> "Sent by you"
                            } + " · " + formatSize(files.sumOf { it.size })
                        )
                    },
                    leadingIcon = if (on) {
                        { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                    } else null
                )
            }
        }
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
            LARGE_SIZES.forEach { (bytes, label) ->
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

@Composable
private fun ToolRow(
    file: MediaFile,
    tool: Tool,
    duplicate: Boolean,
    selected: Boolean,
    imageLoader: ImageLoader,
    onPreview: () -> Unit,
    onToggle: () -> Unit
) = FileSelectRow(
    file = file,
    facts = listOfNotNull(
        "Extra copy".takeIf { duplicate },
        "Sent by you".takeIf { tool == Tool.WHATSAPP && isWaSent(file.path) }
    ).joinToString(" · ").ifEmpty { null },
    showFolder = tool == Tool.LARGE,
    selected = selected,
    imageLoader = imageLoader,
    onPreview = onPreview,
    onToggle = onToggle
)
