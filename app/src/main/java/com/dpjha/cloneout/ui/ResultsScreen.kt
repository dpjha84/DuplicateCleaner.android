@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.dpjha.cloneout.KeepRule
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.ResultsTab
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.folderStats
import com.dpjha.cloneout.formatCount
import com.dpjha.cloneout.formatSize

@Composable
fun ResultsScreen(
    state: UiState,
    vm: MainViewModel,
    imageLoader: ImageLoader,
    pro: ProActions,
    onUpgradeAccess: () -> Unit = {}
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var previewPath by rememberSaveable { mutableStateOf<String?>(null) }
    val similarTab = state.resultsTab == ResultsTab.SIMILAR
    /** "Only selected" is on: what was selected at that moment. After a clean the whole list is back. */
    var only by remember(similarTab, state.groups, state.similarGroups) { mutableStateOf<Set<String>?>(null) }
    val toggleOnly = { only = if (only != null) null else if (similarTab) state.similarSelected else state.selected }

    // Derived data is cached; the lists can be thousands of groups long.
    val summary = remember(
        state.groups, state.selected, state.typeFilter, state.similarGroups, state.similarSelected, state.resultsTab,
        state.isPro
    ) { state.activeSummary() }
    // Pro cleans both tabs at once: say what's in the total.
    val breakdown = remember(state.groups, state.selected, state.typeFilter, state.similarGroups, state.similarSelected, state.isPro) {
        if (!state.isPro) null else {
            val a = state.selectionSummary().count
            val b = state.similarSummary().count
            if (a > 0 && b > 0) "$a copies + $b similar photos" else null
        }
    }
    val visible = remember(
        state.groups, state.smart, state.reviewed, state.reviewOnly, state.keepRule, state.typeFilter
    ) { state.visibleGroups }
    val reviewCount = remember(
        state.groups, state.smart, state.reviewed, state.keepRule, state.typeFilter
    ) { state.reviewGroups.size }
    val kindCounts = remember(state.groups) { state.groups.groupingBy { it.kind }.eachCount() }
    val totalReclaim = remember(state.groups) { state.groups.sumOf { it.reclaimable } }
    val totalFiles = remember(state.groups) { state.groups.sumOf { it.files.size } }
    val similarReclaim = remember(state.similarGroups) { state.similarGroups.sumOf { it.reclaimable } }
    val similarPhotos = remember(state.similarGroups) { state.similarGroups.sumOf { it.photos.size } }

    val nothingAtAll = state.groups.isEmpty() &&
        (!state.similarScanned || (!state.similarRunning && state.similarGroups.isEmpty()))
    if (nothingAtAll) {
        Column(Modifier.fillMaxSize()) {
            TopRow(onBack = vm::leaveResults, onTune = null)
            val limited = state.access == StorageAccess.MEDIA
            if (limited) {
                LimitedAccessBanner(onUpgradeAccess, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            EmptyState(
                icon = Icons.Rounded.AutoAwesome,
                title = "Nothing to clean",
                subtitle = if (limited) "No duplicate photos or videos." else "No duplicates here. Your storage is tidy.",
                modifier = Modifier.weight(1f),
                actionLabel = "Back to Home",
                onAction = vm::leaveResults
            )
        }
        return
    }

    val onTune: (() -> Unit)? = if (similarTab) null else ({ showSheet = true })

    Column(Modifier.fillMaxSize()) {
        TopRow(onBack = vm::leaveResults, onTune = onTune)
        if (state.similarScanned) ResultsTabs(state, vm)

        val many = if (similarTab) state.similarGroups.size > LONG_LIST else state.groups.size > LONG_LIST
        // The card with the open file.
        val openKey = remember(previewPath, state.groups, state.similarGroups, similarTab) {
            previewPath?.let { p ->
                if (similarTab) state.similarGroups.firstOrNull { g -> g.photos.any { it.file.path == p } }?.bestPath
                else state.groups.firstOrNull { g -> g.files.any { it.path == p } }?.files?.first()?.path
            }
        }
        key(similarTab) {
        AdaptiveList(Modifier.weight(1f), open = openKey) {
            if (similarTab) {
                similarItems(
                    state, vm, imageLoader, pro, similarReclaim, similarPhotos,
                    only = only, onOnly = if (many) toggleOnly else null
                ) { previewPath = it }
            } else if (state.groups.isEmpty()) {
                line("identical-empty") {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        IconCircle(Icons.Rounded.AutoAwesome, size = 72.dp)
                        Spacer(Modifier.height(16.dp))
                        Text("No exact copies", style = MaterialTheme.typography.titleMedium)
                    }
                }
            } else {
                line("hero") {
                    HeroSummary(state, totalReclaim, "can be reclaimed · ${formatCount(totalFiles)} files in ${countOf(state.groups.size, "group")}", pro)
                }
                if (kindCounts.size > 1) {
                    line("filters") {
                        KindFilters(state.typeFilter, kindCounts, state.groups.size, vm)
                    }
                }
                if (reviewCount > 0) {
                    line("review") {
                        ReviewBanner(reviewCount, state.reviewOnly, vm::toggleReviewOnly)
                    }
                }
                if (state.scopedGroups.size >= BULK_FROM && !state.reviewOnly) {
                    line("select-all") {
                        val picks = remember(state.groups, state.typeFilter, state.keepRule, state.keepFolder, state.smart) { vm.picks(state) }
                        val on = remember(state.groups, state.typeFilter, state.selected) { state.selectionSummary().files.map { it.path } }
                        SelectAllRow(
                            on.size, remember(picks, on) { (picks + on).size },
                            only != null, if (many) toggleOnly else null, vm::toggleAllPicks
                        )
                    }
                }
                items(only?.let { o -> visible.filter { g -> g.files.any { it.path in o } } } ?: visible, key = { it.files.first().path }) { group ->
                    GroupCard(group, state, imageLoader, vm) { previewPath = it.path }
                }
            }
            // After the results, not before: they came for these, and the rest is an extra.
            if (state.access == StorageAccess.MEDIA && !similarTab) {
                line("limited") { LimitedAccessBanner(onUpgradeAccess) }
            }
        }
        }

        BottomBar(state, summary, breakdown) {
            when {
                !state.fits(summary.bytes) -> pro.openPaywall()
                state.cleanNeedsConfirm(summary) -> confirming = true
                else -> vm.cleanSelected()
            }
        }
    }

    // Preview
    previewPath?.let { path ->
        if (similarTab) {
            val group = state.similarGroups.firstOrNull { g -> g.photos.any { it.file.path == path } }
            if (group != null) {
                val photos = group.photos
                val idx = photos.indexOfFirst { it.file.path == path }.coerceAtLeast(0)
                val cur = photos[idx]
                val remove = cur.file.path in state.similarSelected
                PreviewDialog(
                    files = photos.map { it.file },
                    index = idx,
                    imageLoader = imageLoader,
                    statusText = (if (remove) "Will be cleaned" else "Keep") +
                        " · ${cur.width}×${cur.height} · ${formatSize(cur.file.size)}" + (if (idx == 0) " · Best shot" else ""),
                    statusIsWarning = remove,
                    actionLabel = if (remove) "Keep this" else "Clean this",
                    actionIcon = if (remove) Icons.Rounded.Check else Icons.Rounded.Delete,
                    actionEnabled = true,
                    onIndex = { previewPath = photos[it].file.path },
                    onAction = { vm.toggleSimilar(cur.file) },
                    onClose = { previewPath = null }
                )
            } else {
                LaunchedEffect(path) { previewPath = null }
            }
        } else {
            val group = state.groups.firstOrNull { g -> g.files.any { it.path == path } }
            if (group != null) {
                val files = remember(group) { group.files.sortedBy { it.dateModified } }
                val idx = files.indexOfFirst { it.path == path }.coerceAtLeast(0)
                val remove = files[idx].path in state.selected
                PreviewDialog(
                    files = files,
                    index = idx,
                    imageLoader = imageLoader,
                    statusText = (if (remove) "Will be cleaned" else "Keep") + " · " + folderLabel(files[idx].folder),
                    statusIsWarning = remove,
                    actionLabel = if (remove) "Keep this" else "Clean this",
                    actionIcon = if (remove) Icons.Rounded.Check else Icons.Rounded.Delete,
                    actionEnabled = true,
                    onIndex = { previewPath = files[it].path },
                    onAction = { vm.toggle(files[idx]) },
                    onClose = { previewPath = null }
                )
            } else {
                LaunchedEffect(path) { previewPath = null }
            }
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

    // Choose what to keep
    if (showSheet) {
        val folders = remember(state.groups) { folderStats(state.groups).take(8) }
        ModalBottomSheet(onDismissRequest = { showSheet = false }) {
            Column(
                Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text("Which copy to keep?", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RuleChip("Smart", Icons.Rounded.AutoAwesome, state.keepRule == KeepRule.SMART) {
                        vm.applyRule(KeepRule.SMART); showSheet = false
                    }
                    RuleChip("Oldest", Icons.Rounded.History, state.keepRule == KeepRule.OLDEST) {
                        vm.applyRule(KeepRule.OLDEST); showSheet = false
                    }
                    RuleChip("Newest", Icons.Rounded.Update, state.keepRule == KeepRule.NEWEST) {
                        vm.applyRule(KeepRule.NEWEST); showSheet = false
                    }
                    RuleChip("Shortest path", null, state.keepRule == KeepRule.SHORTEST_PATH) {
                        vm.applyRule(KeepRule.SHORTEST_PATH); showSheet = false
                    }
                }
                Spacer(Modifier.height(20.dp))
                SectionTitle("Or keep the copy in a folder")
                Spacer(Modifier.height(4.dp))
                folders.forEach { f ->
                    val active = state.keepRule == KeepRule.IN_FOLDER && state.keepFolder == f.folder
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { vm.applyRule(KeepRule.IN_FOLDER, f.folder); showSheet = false }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconCircle(Icons.Rounded.Folder, size = 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folderLabel(f.folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${countOf(f.files, "file")} · ${formatSize(f.bytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (active) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultsTabs(state: UiState, vm: MainViewModel) {
    val index = if (state.resultsTab == ResultsTab.SIMILAR) 1 else 0
    TabRow(selectedTabIndex = index, containerColor = Color.Transparent) {
        SectionTab(
            selected = index == 0,
            onClick = { vm.setResultsTab(ResultsTab.IDENTICAL) },
            icon = { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(20.dp)) },
            text = "Exact copies ${formatCount(state.groups.size)}"
        )
        SectionTab(
            selected = index == 1,
            onClick = { vm.setResultsTab(ResultsTab.SIMILAR) },
            icon = {
                if (state.similarRunning) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(
                    if (state.similarLocked) Icons.Rounded.Lock else Icons.Rounded.PhotoLibrary,
                    null, Modifier.size(20.dp)
                )
            },
            text = if (state.similarRunning) "Similar" else "Similar ${formatCount(state.similarGroups.size)}"
        )
    }
}

@Composable
private fun TopRow(onBack: () -> Unit, onTune: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text("Duplicates", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (onTune != null) {
            IconButton(onClick = onTune) { Icon(Icons.Rounded.Tune, "Choose what to keep") }
        }
    }
}

@Composable
internal fun HeroSummary(state: UiState, totalReclaim: Long, subtitle: String, pro: ProActions) {
    GradientCard {
        SideOrStack(
            first = {
                Text(
                    formatSize(totalReclaim),
                    style = MaterialTheme.typography.displaySmall,
                    color = Color.White
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.85f)
                )
            }
        ) {
            Row(
                Modifier
                    .clip(MaterialTheme.shapes.medium)
                    .background(Color.White.copy(alpha = 0.18f))
                    .then(if (state.isPro) Modifier else Modifier.clickable(onClick = pro.openPaywall))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    when {
                        state.isPro -> Icons.Rounded.Verified
                        state.similarLocked -> Icons.Rounded.Lock
                        else -> Icons.Rounded.Bolt
                    },
                    null, Modifier.size(18.dp), tint = Color.White
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        state.isPro -> "Pro · unlimited cleanup"
                        state.similarLocked -> "Free preview · Pro cleans similar photos"
                        else -> "Free cleanup left: ${formatSize(state.freeRemaining)}"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun KindFilters(
    selected: FileKind?,
    counts: Map<FileKind, Int>,
    total: Int,
    vm: MainViewModel
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { vm.setTypeFilter(null) },
            label = { Text("All ${formatCount(total)}") }
        )
        counts.entries.sortedByDescending { it.value }.forEach { (kind, n) ->
            FilterChip(
                selected = selected == kind,
                onClick = { vm.setTypeFilter(if (selected == kind) null else kind) },
                label = { Text("${kind.label} ${formatCount(n)}") },
                leadingIcon = { Icon(kind.icon, null, Modifier.size(18.dp)) }
            )
        }
    }
}

@Composable
private fun ReviewBanner(count: Int, reviewOnly: Boolean, onToggle: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(10.dp))
            Text(
                if (count == 1) "1 needs a quick look" else "$count need a quick look",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onToggle) { Text(if (reviewOnly) "Show all" else "Show only these") }
        }
    }
}

@Composable
private fun RuleChip(label: String, icon: ImageVector?, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = {
            val shown = if (selected) Icons.Rounded.Check else icon
            if (shown != null) Icon(shown, null, Modifier.size(18.dp))
        }
    )
}

@Composable
private fun GroupCard(
    group: DuplicateGroup,
    state: UiState,
    imageLoader: ImageLoader,
    vm: MainViewModel,
    onPreview: (MediaFile) -> Unit
) {
    val choice = if (state.keepRule == KeepRule.SMART) state.choiceFor(group) else null
    val needsReview = choice?.confident == false && group.files.none { it.path in state.reviewed }
    val files = remember(group) { group.files.sortedBy { it.dateModified } }
    val anySelected = files.any { it.path in state.selected }

    FileGroupCard(
        title = "${group.files.size} copies · ${formatSize(group.size)} each",
        subtitle = choice?.reason,
        hint = if (needsReview) "Not sure which to keep. Take a look" else null,
        onHintAccept = { vm.markReviewed(group) },
        // One tap either way: keep every copy, or go back to keeping one.
        actionLabel = if (anySelected) "Keep all" else "Keep one",
        actionIcon = if (anySelected) Icons.Rounded.DoneAll else Icons.Rounded.Restore,
        onAction = { if (anySelected) vm.keepAll(group) else vm.resetGroup(group) }
    ) {
        if (group.kind == FileKind.IMAGE || group.kind == FileKind.VIDEO) {
            // Identical pictures: the tile shows where each copy lives, which is what tells them apart.
            TileStrip(files, key = { it.path }) { file ->
                MediaTile(
                    file = file,
                    caption = shortFolder(file.folder),
                    checked = file.path in state.selected,
                    imageLoader = imageLoader,
                    onOpen = { onPreview(file) },
                    onToggle = { vm.toggle(file) }
                )
            }
        } else {
            GroupRows(files, group.files.first().path) { file ->
                FileCheckRow(
                    file = file,
                    checked = file.path in state.selected,
                    imageLoader = imageLoader,
                    onOpen = { onPreview(file) },
                    onToggle = { vm.toggle(file) }
                )
            }
        }
    }
}

@Composable
internal fun BottomBar(
    state: UiState,
    summary: com.dpjha.cloneout.SelectionSummary,
    breakdown: String? = null,
    /** Files are still being found: choosing is fine, cleaning has to wait. */
    scanning: Boolean = false,
    onClean: () -> Unit
) {
    val fits = state.fits(summary.bytes)
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        // The banner arrives after the results do. Its space is kept from the start, or it would push the
        // list up and put the ad under a finger that was going for a file.
        BannerAndBar(if (state.isPro) null else ({ if (state.adsAllowed) BannerAd(Modifier.fillMaxWidth()) })) {
            if (state.freeCleanLeftovers && !fits && !state.similarLocked) {
                Text(
                    "Pro would clean the other ${formatSize(summary.bytes)} too.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp)
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (summary.count == 0) "Nothing selected" else formatSize(summary.bytes),
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (summary.count > 0) {
                        Text(
                            breakdown ?: "${countOf(summary.count, "file")} selected",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Button(
                    onClick = onClean,
                    enabled = summary.count > 0 && !state.cloudCleaning && !scanning,
                    modifier = Modifier.height(48.dp)
                ) {
                    // Over the free allowance it is still "Clean up": the Pro screen offers what fits free.
                    val locked = state.similarLocked
                    Icon(if (locked) Icons.Rounded.Lock else Icons.Rounded.DeleteSweep, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (scanning) "Scanning…" else if (locked) "Unlock" else if (state.cloudCleaning) "Cleaning…" else "Clean up")
                }
            }
        }
    }
}


/**
 * The ad banner above the clean-up bar, or before it where both fit: low windows need the height for the list. One layout
 * for both, so the banner stays the same one (no new ad request) when the window changes or a preview opens. The amount
 * selected always stands between the ad and the button.
 */
@Composable
private fun BannerAndBar(banner: (@Composable () -> Unit)?, bar: @Composable ColumnScope.() -> Unit) {
    Layout(content = {
        Column(content = bar)
        if (banner != null) Box { banner() }
    }) { parts, space ->
        val edge = 16.dp.roundToPx()
        val adWidth = BANNER_WIDTH.roundToPx()
        val adHeight = BANNER_HEIGHT.roundToPx()
        val beside = parts.size > 1 && space.maxWidth >= BAR_BESIDE_BANNER.roundToPx()
        val ad = parts.getOrNull(1)?.measure(Constraints.fixed(if (beside) adWidth else space.maxWidth, adHeight))
        val barWidth = space.maxWidth - if (beside) edge + adWidth else 0
        val row = parts[0].measure(space.copy(minWidth = barWidth, maxWidth = barWidth, minHeight = 0))
        val height = if (beside) maxOf(row.height, adHeight) else row.height + (ad?.height ?: 0)
        layout(space.maxWidth, height) {
            ad?.placeRelative(if (beside) edge else 0, if (beside) (height - adHeight) / 2 else 0)
            row.placeRelative(space.maxWidth - barWidth, if (beside) (height - row.height) / 2 else ad?.height ?: 0)
        }
    }
}

/** The banner, the amount and the button next to each other, with room to spare. */
private val BAR_BESIDE_BANNER = 680.dp
