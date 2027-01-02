package com.dpjha.cloneout.ui

import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.dpjha.cloneout.ui.theme.cardBorder
import com.dpjha.cloneout.ui.theme.cardColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.dpjha.cloneout.FREE_SIMILAR_GROUPS
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.SimilarKind
import com.dpjha.cloneout.data.SimilarPhoto
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.formatCount
import com.dpjha.cloneout.formatSize
import java.io.File

/** Everything the Similar photos page shows, as items of its list. */
fun LazyGridScope.similarItems(
    state: UiState,
    vm: MainViewModel,
    imageLoader: ImageLoader,
    pro: ProActions,
    reclaim: Long,
    photoCount: Int,
    only: Set<String>?,
    onOnly: (() -> Unit)?,
    /** Set when only hand-picked photos were compared: asks for the rest. */
    onAllowAll: (() -> Unit)? = null,
    onPreview: (String) -> Unit
) {
    if (state.similarRunning) {
        line("similar-progress") { SimilarProgress(state) }
    } else if (state.similarGroups.isNotEmpty()) {
        line("similar-hero") {
            HeroSummary(state, reclaim, "${formatCount(photoCount)} photos in ${countOf(state.similarGroups.size, "group")}", pro)
        }
    }
    if (!state.similarRunning && state.similarGroups.isEmpty()) {
        line("similar-empty") {
            if (onAllowAll != null) NothingInChosen(onAllowAll)
            else NothingHere("No similar photos", "Every photo here is one of a kind.")
        }
    }
    // Free users can't clean these, so there is nothing to choose for all of them.
    if (state.isPro && !state.similarRunning && state.similarGroups.size >= BULK_FROM) {
        line("similar-select-all") {
            val total = remember(state.similarGroups, state.similarSelected) { (state.similarPicks() + state.similarSelected).size }
            SelectAllRow(state.similarSelected.size, total, only != null, onOnly, vm::toggleAllSimilar)
        }
    }
    // Free users get a full taste of the first few groups; the rest are blurred teasers.
    val visibleFull = if (state.isPro) state.similarGroups.size else minOf(FREE_SIMILAR_GROUPS, state.similarGroups.size)
    val full = state.similarGroups.take(visibleFull)
    items(only?.let { o -> full.filter { g -> g.photos.any { it.file.path in o } } } ?: full, key = { it.bestPath }) { group ->
        SimilarGroupCard(group, state.similarSelected, imageLoader, vm, locked = false, guarded = state.similarGuarded, onPreview = onPreview, onLocked = pro.openPaywall)
    }
    val lockedGroups = state.similarGroups.drop(visibleFull)
    if (lockedGroups.isNotEmpty()) {
        line("similar-unlock") { UnlockBanner(lockedGroups.size, pro.openPaywall) }
        items(lockedGroups, key = { it.bestPath }) { group ->
            SimilarGroupCard(group, state.similarSelected, imageLoader, vm, locked = true, onPreview = onPreview, onLocked = pro.openPaywall)
        }
    }
}

@Composable
private fun UnlockBanner(hidden: Int, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                if (hidden == 1) "Unlock to see 1 more group" else "Unlock to see $hidden more groups",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SimilarProgress(state: UiState) {
    val progress = state.similarProgress
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = cardColors(),
        border = cardBorder()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconCircle(Icons.Rounded.PhotoLibrary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Comparing ${countOf(state.similarPhotos, "photo")}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (state.similarGroups.isEmpty()) "Newest first. You can go back and clean something else meanwhile."
                        else "${countOf(state.similarGroups.size, "group")} so far. You can go back and clean something else meanwhile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.titleSmall)
            }
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
        }
    }
}

/** Everything but the best is ticked. In the rare group where something isn't, the card says why, or it looks like a mistake. */
internal fun whyNotTicked(group: SimilarGroup, selected: Set<String>, guarded: Set<String>): String? {
    val open = group.photos.drop(1).filter { it.file.path !in selected }
    return when {
        open.any { it.file.path in guarded } -> "Shared with others: you choose"
        open.any { !it.sure } -> "Documents: check the text first"
        else -> null
    }
}

@Composable
private fun SimilarGroupCard(
    group: SimilarGroup,
    selected: Set<String>,
    imageLoader: ImageLoader,
    vm: MainViewModel,
    locked: Boolean,
    guarded: Set<String> = emptySet(),
    onPreview: (String) -> Unit,
    onLocked: () -> Unit
) {
    val anySelected = group.photos.any { it.file.path in selected }
    FileGroupCard(
        title = when (group.kind) {
            SimilarKind.BURST -> "Burst · ${group.photos.size} shots"
            SimilarKind.FORWARDED -> "${group.photos.size} copies · incl. chat downloads"
            SimilarKind.SIMILAR -> "${group.photos.size} similar photos"
        },
        subtitle = group.reason,
        hint = whyNotTicked(group, selected, guarded),
        locked = locked,
        // Same one-tap action as exact copies.
        actionLabel = if (anySelected) "Keep all" else "Keep best",
        actionIcon = if (anySelected) Icons.Rounded.DoneAll else Icons.Rounded.Star,
        onAction = { if (anySelected) vm.keepAllSimilar(group) else vm.resetSimilarGroup(group) }
    ) {
        TileStrip(group.photos, key = { it.file.path }) { photo ->
            MediaTile(
                file = photo.file,
                // One fact per line: with a big font the two together break in the middle of a number.
                caption = (if (photo.blurry && photo.file.path != group.bestPath) "Blurry"
                else (if (photo.megapixels < 10) "%.1f" else "%.0f").format(photo.megapixels) + " MP") + "\n" + formatSize(photo.file.size),
                checked = !locked && photo.file.path in selected,
                imageLoader = imageLoader,
                onOpen = { if (locked) onLocked() else onPreview(photo.file.path) },
                onToggle = { vm.toggleSimilar(photo.file) },
                // What isn't ticked stays; only the one worth keeping needs a word.
                badge = TileBadge.BEST.takeIf { photo.file.path == group.bestPath },
                locked = locked
            )
        }
    }
}
