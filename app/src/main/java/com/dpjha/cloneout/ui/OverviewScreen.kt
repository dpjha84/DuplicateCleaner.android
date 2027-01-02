package com.dpjha.cloneout.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.dpjha.cloneout.ui.theme.cardBorder
import com.dpjha.cloneout.ui.theme.cardColors
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.FREE_SIMILAR_GROUPS
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.Place
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.cloud.CloudPhase
import com.dpjha.cloneout.cloud.CloudSection
import com.dpjha.cloneout.cloud.PhoneCheck
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.formatCount
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.types

/** What one clean type has to offer, for its card. */
class TypeSummary(
    val type: CleanType,
    /** What it is about, in a plain sentence. */
    val text: String,
    /** Null when there is no size to tell (yet). */
    val bytes: Long? = null,
    /** One of each thing in it, the biggest or newest first. */
    val previews: List<MediaFile> = emptyList(),
    /** How many things there are; more than [previews] shows "+12". */
    val count: Int = previews.size,
    val working: Boolean = false,
    /** 0..1 while something runs that can tell how far it is. */
    val progress: Float? = null,
    /** Looked, and there is nothing: named at the end instead of a card. */
    val nothing: Boolean = false
)

/** More than any card shows. */
private const val PREVIEWS = 8

/** The cards of the open storage. [photos]: how many there are to compare for similar ones. */
fun summariesOf(state: UiState, photos: Int): List<TypeSummary> {
    val cloud = state.phase == Phase.CLOUD
    val types = if (!cloud) state.place.types else if (state.cloud.phase == CloudPhase.READY) CloudSection.entries.map { it.type } else listOf(CleanType.DUPLICATES)
    return types.map { type ->
        when (type) {
            CleanType.DUPLICATES -> if (cloud) cloudDuplicates(state) else duplicates(type, state.groups, { it.files.size - 1 }, found = false)
            CleanType.SIMILAR -> similar(state, photos)
            CleanType.ON_DEVICE -> onDevice(state)
            else -> plainList(
                type,
                when {
                    !cloud -> state.toolList(type)?.files
                    type == CleanType.LARGE -> state.cloud.large
                    else -> state.cloud.screenshots
                },
                when {
                    !cloud -> state.toolList(type)?.selected.orEmpty()
                    type == CleanType.LARGE -> state.cloud.largeSelected
                    else -> state.cloud.screenshotsSelected
                }.size,
                if (state.place == Place.WHATSAPP && !cloud) 5 else 50
            )
        }
    }
}

private fun duplicates(type: CleanType, groups: List<DuplicateGroup>, extras: (DuplicateGroup) -> Int, found: Boolean): TypeSummary {
    if (groups.isEmpty()) return TypeSummary(type, "", nothing = true)
    val known = groups.filter { !it.unknownType }
    val shown = known.ifEmpty { groups }
    val n = shown.sumOf(extras)
    val copies = if (n == 1) "1 extra copy" else "${formatCount(n)} extra copies"
    return TypeSummary(
        type,
        when {
            known.isEmpty() -> "in $copies of unknown file types. Look before you clean."
            found -> "in $copies so far. One of each always stays."
            else -> "in $copies. One of each always stays."
        },
        shown.sumOf { it.size * extras(it) }, shown.take(PREVIEWS).map { it.files.first() }, shown.size
    )
}

private fun cloudDuplicates(state: UiState): TypeSummary {
    val c = state.cloud
    val (own, needed) = c.splitGroups()
    if (own.isEmpty() && needed.isNotEmpty()) return TypeSummary(
        CleanType.DUPLICATES, "${countOf(needed.size, "file")} more than once, but only where a computer or a project may need them.",
        previews = needed.take(PREVIEWS).map { it.files.first() }, count = needed.size
    )
    return duplicates(CleanType.DUPLICATES, own, c::extras, c.previewing)
}

private fun similar(state: UiState, photos: Int): TypeSummary {
    val type = CleanType.SIMILAR
    val groups = state.similarGroups
    // Without Pro the pictures of the other groups stay blurred, here too.
    val shown = (if (state.isPro) groups else groups.take(FREE_SIMILAR_GROUPS)).take(PREVIEWS).map { it.best.file }
    val inGroups = "${formatCount(groups.sumOf { it.photos.size })} photos that look alike, in ${countOf(groups.size, "group")}."
    return when {
        state.similarRunning -> TypeSummary(
            type, if (groups.isEmpty()) "Comparing ${countOf(photos, "photo")}…" else "$inGroups Still comparing…",
            previews = shown, count = groups.size, progress = state.similarProgress
        )
        state.similarScanned -> TypeSummary(type, "besides the best one of ${countOf(groups.size, "group")} of photos that look alike.", groups.sumOf { it.reclaimable }, shown, groups.size, nothing = groups.isEmpty())
        photos < 2 -> TypeSummary(type, "", nothing = true)
        else -> TypeSummary(type, "Tap to compare ${countOf(photos, "photo")} and find bursts, edits and near-copies.")
    }
}

private fun onDevice(state: UiState): TypeSummary {
    val c = state.cloud
    val name = c.open?.name.orEmpty()
    return when (c.phoneCheck) {
        PhoneCheck.NOT_YET -> TypeSummary(CleanType.ON_DEVICE, "Tap to find files that take up space here although $name has them too.")
        PhoneCheck.RUNNING -> TypeSummary(CleanType.ON_DEVICE, "Comparing this device with $name…", progress = c.phoneProgress)
        PhoneCheck.DONE -> TypeSummary(
            CleanType.ON_DEVICE, "in ${countOf(c.phoneFiles.size, "file")} here that $name has too. The copy there stays.",
            c.phoneFiles.sumOf { it.size }, c.phoneFiles.take(PREVIEWS), c.phoneFiles.size, nothing = c.phoneFiles.isEmpty()
        )
    }
}

private fun plainList(type: CleanType, files: List<MediaFile>?, ticked: Int, floorMb: Int): TypeSummary {
    if (files == null) return TypeSummary(type, "Counting…", working = true)
    return TypeSummary(
        type,
        when (type) {
            CleanType.SCREENSHOTS -> "in ${countOf(files.size, "screenshot")}"
            CleanType.LARGE -> "in ${countOf(files.size, "file")} over $floorMb MB"
            else -> "in ${countOf(files.size, "file")} older than 3 months or sent by you"
        } + when (ticked) {
            0 -> "."
            files.size -> if (ticked == 1) ", ticked." else ", all ticked."
            else -> ", ${formatCount(ticked)} ticked."
        },
        files.sumOf { it.size }, files.take(PREVIEWS), files.size, nothing = files.isEmpty()
    )
}

/** A storage after its scan: one card per clean type, with a look at what is in it. Tapping one opens it. */
@Composable
fun OverviewScreen(state: UiState, vm: MainViewModel, imageLoader: ImageLoader, onUpgradeAccess: () -> Unit, modifier: Modifier = Modifier) {
    val cloud = state.cloud
    val inCloud = state.phase == Phase.CLOUD
    val photos = if (inCloud) remember(cloud.groups, cloud.canClean) { if (cloud.canClean) vm.cloud.photosToCompare().size else 0 } else state.similarPhotos
    val all = remember(
        state.groups, state.toolLists, state.similarGroups, state.similarRunning, state.similarProgress, state.isPro, cloud, photos
    ) { summariesOf(state, photos) }
    val (nothing, cards) = all.partition { it.nothing }
    // Only hand-picked photos were looked at: that says nothing about the device.
    val chosenEmpty = !inCloud && state.onlyChosen && cards.isEmpty()
    val noWhatsApp = !inCloud && state.place == Place.WHATSAPP && state.placeFiles == 0

    AdaptiveList(modifier) {
        val trashed = cloud.account?.trashed ?: 0L
        when {
            chosenEmpty -> line("chosen-empty") { NothingInChosen(onUpgradeAccess) }
            noWhatsApp -> line("no-whatsapp") {
                NothingHere(
                    if (state.access == StorageAccess.MEDIA) "No WhatsApp photos or videos" else "No WhatsApp media found",
                    "WhatsApp isn't installed here, or it hasn't saved any media on this device."
                )
            }
            cards.isEmpty() -> line("tidy") { NothingHere("Nothing to clean", "No duplicates, and nothing else that stands out. All tidy.") }
        }
        items(cards, key = { it.type }) { TypeCard(it, locked = it.type == CleanType.SIMILAR && !state.isPro, first = it === cards.first(), imageLoader) { vm.showType(it.type) } }
        if (nothing.isNotEmpty() && cards.isNotEmpty()) line("nothing") {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Nothing to clean in: " + nothing.joinToString(", ") { it.type.label },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        cloud.open?.takeIf { inCloud && trashed > 0 }?.let { info -> line("trash") { CloudTrashNote(info, trashed) } }
        if (state.access == StorageAccess.MEDIA && !inCloud && !chosenEmpty) line("limited") { LimitedAccessBanner(state.onlyChosen, onUpgradeAccess) }
    }
}

@Composable
private fun TypeCard(s: TypeSummary, locked: Boolean, first: Boolean, imageLoader: ImageLoader, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).clickable(onClick = onClick),
        shape = MaterialTheme.shapes.extraLarge,
        colors = cardColors(),
        border = cardBorder()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconCircle(s.type.icon)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.type.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (locked) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Rounded.Lock, "Cleaning needs Pro", Modifier.size(14.dp), tint = scheme.onSurfaceVariant)
                        }
                    }
                    if (s.bytes != null) Text(formatSize(s.bytes), style = MaterialTheme.typography.headlineSmall, color = scheme.primary)
                }
                if (s.working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
            }
            Text(s.text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            if (s.progress != null) LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth().height(6.dp))
            if (s.previews.isNotEmpty()) Mosaic(s.previews, s.count, big = first, imageLoader)
        }
    }
}

private val GAP = 6.dp

/** A look at what is inside: one row of pictures, or with [big] a large one with four beside it. The last says how many more there are. */
@Composable
private fun Mosaic(files: List<MediaFile>, count: Int, big: Boolean, imageLoader: ImageLoader) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = ((maxWidth + GAP) / (88.dp + GAP)).toInt().coerceIn(4, 6)
        if (big && files.size >= 5 && columns == 4) {
            val small = (maxWidth - GAP * 3) / 4
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                MosaicTile(files[0], small * 2 + GAP, 0, imageLoader)
                Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
                    for (row in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                        for (i in 1 + row * 2..2 + row * 2) MosaicTile(files[i], small, if (i == 4) count - 5 else 0, imageLoader)
                    }
                }
            }
        } else {
            val side = (maxWidth - GAP * (columns - 1)) / columns
            val shown = files.take(columns)
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                shown.forEachIndexed { i, f -> MosaicTile(f, side, if (i == shown.lastIndex) count - shown.size else 0, imageLoader) }
            }
        }
    }
}

@Composable
private fun MosaicTile(file: MediaFile, side: Dp, more: Int, imageLoader: ImageLoader) = Box(Modifier.size(side)) {
    FileThumb(file, imageLoader, size = side)
    if (more > 0) Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.5f)),
        contentAlignment = Alignment.Center
    ) { Text("+${formatCount(more)}", style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1) }
}
