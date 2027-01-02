package com.dpjha.cloneout.ui

import com.dpjha.cloneout.canChangeTicks
import com.dpjha.cloneout.junkReason
import com.dpjha.cloneout.orders
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.cloud.CloudInfo
import com.dpjha.cloneout.cloud.CloudPhase
import com.dpjha.cloneout.cloud.CloudSection
import com.dpjha.cloneout.cloud.CloudState
import com.dpjha.cloneout.cloud.PhoneCheck
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.formatCount
import com.dpjha.cloneout.formatSize

/**
 * A cloud storage provider: the same clean types as the device, and phone files that are in the cloud too. The same
 * screen for every provider, built from the same parts as the device's results.
 */
@Composable
fun CloudScreen(
    state: UiState,
    vm: MainViewModel,
    imageLoader: ImageLoader,
    pro: ProActions,
    onCheckPhone: () -> Unit,
    onUpgradeAccess: () -> Unit
) {
    val cloud = state.cloud
    val info = cloud.open ?: return
    var confirming by rememberSaveable { mutableStateOf(false) }
    var previewPath by rememberSaveable { mutableStateOf<String?>(null) }

    // As sorted on screen: Previous and Next follow it.
    val forYou = remember(cloud.list, cloud.groups, cloud.section, cloud.rules) { cloud.junkIn(cloud.section.type, cloud.list) }
    val list = remember(cloud.list, forYou, state.fileOrder, state.order) { state.ordered(cloud.list, forYou) }

    Column(Modifier.fillMaxSize()) {
        if (state.overview || !state.hasOverview) StorageHeader(
            info.name, vm::back, cloud.account?.email?.takeIf { it.isNotEmpty() && cloud.phase == CloudPhase.READY },
            icon = { OpenStorageIcon(state) }
        ) {
            if (cloud.phase == CloudPhase.READY) {
                IconButton(onClick = vm::rescanCloud, enabled = !state.cloudCleaning) { Icon(Icons.Rounded.Refresh, "Scan again") }
            }
        } else TypeHeader(state, vm)

        when (cloud.phase) {
            CloudPhase.CONNECTING -> Working("Connecting to ${info.name}…", null, null, vm::leaveResults)
            CloudPhase.SCANNING -> if (cloud.previewing) {
                if (state.overview) OverviewScreen(state, vm, imageLoader, onUpgradeAccess, Modifier.weight(1f))
                else CloudResults(state, info, list, forYou, imageLoader, vm, pro, onUpgradeAccess, previewPath, Modifier.weight(1f)) { previewPath = it.path }
                ScanStrip(cloud.listed)
                if (!state.overview) BottomBar(state, remember(cloud) { cloud.summary() }, scanning = true) {}
            } else Working(
                "Looking through ${info.name}…",
                when {
                    cloud.listed == 0 -> null
                    cloud.listed < BIG_CLOUD -> "${countOf(cloud.listed, "file")} checked"
                    else -> "${countOf(cloud.listed, "file")} checked\n\nThis takes a few minutes the first time. " +
                        "If you leave, it goes on from here next time."
                },
                null, vm::leaveResults
            )
            CloudPhase.FAILED -> EmptyState(
                icon = Icons.Rounded.CloudOff,
                title = "Couldn't check ${info.name}",
                subtitle = cloud.problem ?: "Please try again.",
                actionLabel = "Try again",
                onAction = { vm.cloud.retry() }
            )
            CloudPhase.READY -> {
                when {
                    state.overview -> OverviewScreen(state, vm, imageLoader, onUpgradeAccess, Modifier.weight(1f))
                    cloud.section == CloudSection.PHONE && cloud.phoneCheck == PhoneCheck.NOT_YET -> EmptyState(
                        icon = Icons.Rounded.PhoneAndroid,
                        title = "On your device too",
                        subtitle = "Find files that take up space on this device although the same file is already in ${info.name}. " +
                            "Everything is compared on your device.",
                        actionLabel = "Check this device",
                        onAction = onCheckPhone
                    )
                    cloud.section == CloudSection.PHONE && cloud.phoneCheck == PhoneCheck.RUNNING ->
                        Working("Comparing this device with ${info.name}…", null, cloud.phoneProgress, onCancel = null)
                    cloud.section == CloudSection.SCREENSHOTS && cloud.screenshots.isEmpty() -> Nothing(
                        "No screenshots", "There are no screenshots in your ${info.name}."
                    )
                    cloud.section == CloudSection.LARGE && cloud.large.isEmpty() -> Nothing(
                        "No large files", "Nothing over 50 MB in your ${info.name}."
                    )
                    cloud.section == CloudSection.PHONE && cloud.phoneFiles.isEmpty() -> Column(Modifier.fillMaxSize()) {
                        if (state.access == StorageAccess.MEDIA) {
                            LimitedAccessBanner(state.onlyChosen, onUpgradeAccess, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), PHONE_LIMITED)
                        }
                        Nothing("Nothing twice", "No file on this device is also in your ${info.name}.")
                    }
                    else -> {
                        val summary = remember(cloud, state.similarGroups, state.similarSelected) { state.activeSummary() }
                        CloudResults(state, info, list, forYou, imageLoader, vm, pro, onUpgradeAccess, previewPath, Modifier.weight(1f)) { previewPath = it.path }
                        BottomBar(state, summary, scanning = cloud.section == CloudSection.SIMILAR && state.similarRunning && state.isPro) {
                            when {
                                !state.fits(summary.bytes) -> pro.openPaywall()
                                state.cleanNeedsConfirm(summary) -> confirming = true
                                else -> vm.cleanSelected()
                            }
                        }
                    }
                }
            }
        }
    }

    if (cloud.section == CloudSection.SIMILAR) previewPath?.let { path ->
        SimilarPreview(state, path, imageLoader, vm, enabled = !state.cloudCleaning) { previewPath = it }
    } else previewPath?.let { path ->
        val inGroup = cloud.section == CloudSection.DUPLICATES
        val files = if (inGroup) cloud.groups.firstOrNull { g -> g.files.any { it.path == path } }?.files.orEmpty() else list
        val idx = files.indexOfFirst { it.path == path }
        if (idx >= 0) {
            val cur = files[idx]
            val on = path in if (inGroup) cloud.selected else cloud.listSelected
            PreviewDialog(
                files = files,
                index = idx,
                imageLoader = imageLoader,
                statusText = when {
                    !inGroup -> if (on) "Selected to clean" else "Not selected"
                    on -> "Will be cleaned"
                    else -> "Keep"
                } + (cloud.noteOn(cur)?.let { " · $it" } ?: ""),
                statusIsWarning = on,
                actionLabel = if (on) "Keep this" else "Clean this",
                actionIcon = if (on) Icons.Rounded.Check else Icons.Rounded.Delete,
                actionEnabled = !state.cloudCleaning,
                onIndex = { previewPath = files[it].path },
                onAction = { vm.cloud.toggle(cur) },
                onClose = { previewPath = null }
            )
        } else {
            LaunchedEffect(path) { previewPath = null }
        }
    }

    if (confirming) {
        CleanConfirmDialog(
            state, state.activeSummary(),
            onConfirm = { confirming = false; vm.cleanSelected() },
            onDismiss = { confirming = false }
        )
    }
}

/** From this many files on, the first scan is long enough to say so. */
private const val BIG_CLOUD = 5_000
private const val PHONE_LIMITED = "Allow full access to also compare documents, downloads and other files."

/** Below the list, so nothing in it moves when the scan ends. */
@Composable
private fun ScanStrip(listed: Int) {
    Column(Modifier.fillMaxWidth()) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Still looking · ${countOf(listed, "file")} checked", style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(
                "Choose now, clean when the scan is done",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
            )
        }
    }
}

@Composable
private fun CloudResults(
    state: UiState,
    info: CloudInfo,
    /** The files of a plain list, in the order chosen. */
    list: List<MediaFile>,
    /** What was ticked in it for the user. */
    forYou: Set<String>,
    imageLoader: ImageLoader,
    vm: MainViewModel,
    pro: ProActions,
    onUpgradeAccess: () -> Unit,
    open: String?,
    modifier: Modifier,
    onPreview: (MediaFile) -> Unit
) {
    val cloud = state.cloud
    val (own, needed) = remember(cloud.groups, cloud.synced, cloud.projects) { cloud.splitGroups() }
    /** "Only selected" is on: what was selected at that moment. */
    var only by remember(cloud.section, cloud.groups, cloud.list, state.similarGroups) { mutableStateOf<Set<String>?>(null) }
    val toggleOnly = { only = if (only != null) null else when (cloud.section) {
        CloudSection.DUPLICATES -> cloud.selected
        CloudSection.SIMILAR -> state.similarSelected
        else -> cloud.listSelected
    } }
    val pictures = remember(list) { allPictures(list) }
    val total = remember(cloud.groups, cloud.selected) { (cloud.picks() + cloud.selected).size }
    // In groups the card with the open file.
    val openKey = remember(open, cloud.groups, cloud.section, state.similarGroups) {
        when (cloud.section) {
            CloudSection.DUPLICATES -> cloud.groups.firstOrNull { g -> g.files.any { it.path == open } }?.files?.first()?.path
            CloudSection.SIMILAR -> state.similarGroups.firstOrNull { g -> g.photos.any { it.file.path == open } }?.bestPath
            else -> open
        }
    }
    key(cloud.section) {
    AdaptiveList(modifier, spacing = if (cloud.section.keepsOne) 12.dp else 8.dp, open = openKey, tiles = pictures) {
        if (cloud.section == CloudSection.SIMILAR) {
            similarItems(
                state, vm, imageLoader, pro, state.similarGroups.sumOf { it.reclaimable }, state.similarGroups.sumOf { it.photos.size },
                only = only, onOnly = if (state.similarGroups.size > LONG_LIST) toggleOnly else null
            ) { path -> state.similarGroups.firstNotNullOfOrNull { g -> g.files.firstOrNull { it.path == path } }?.let(onPreview) }
        } else if (cloud.section == CloudSection.DUPLICATES && cloud.groups.isEmpty()) {
            line("hero") { NothingHere("No duplicates", "Every file in your ${info.name} is there only once.") }
        } else line("hero") {
            val (bytes, text) = when (cloud.section) {
                CloudSection.DUPLICATES -> cloud.freeable to if (own.isEmpty()) "in extra copies you can clean"
                else (if (cloud.previewing) "found so far · " else "in extra copies · ") + "${formatCount(own.sumOf { it.files.size })} files in ${countOf(own.size, "group")}"
                CloudSection.LARGE -> cloud.large.sumOf { it.size } to
                    "in ${countOf(cloud.large.size, "large file")}" + if (cloud.largeSelected.isEmpty()) " · nothing is selected yet" else ""
                CloudSection.SCREENSHOTS -> cloud.screenshots.sumOf { it.size } to
                    "in ${countOf(cloud.screenshots.size, "screenshot")}" + if (cloud.screenshotsSelected.isEmpty()) " · nothing is selected yet" else ""
                CloudSection.SIMILAR -> 0L to ""
                CloudSection.PHONE -> cloud.phoneFiles.sumOf { it.size } to
                    "on this device is also in ${info.name}. The copy there stays."
            }
            HeroSummary(state, bytes, text, pro)
        }
        val trashed = cloud.account?.trashed ?: 0L
        if (cloud.section != CloudSection.PHONE && trashed > 0) line("trash") { CloudTrashNote(info, trashed) }

        if (cloud.section == CloudSection.DUPLICATES) {
            // Not while scanning: "all" would leave out what is still to come.
            if (cloud.canClean && own.size >= BULK_FROM && total > 0) line("select-all") {
                SelectAllRow(cloud.selected.size, total, only != null, if (own.size > LONG_LIST) toggleOnly else null) { vm.cloud.toggleAll() }
            }
            items(only?.let { o -> own.filter { g -> g.files.any { it.path in o } } } ?: own, key = { it.files.first().path }) { CloudGroupCard(it, cloud, imageLoader, vm, onPreview) }
            if (needed.isNotEmpty()) {
                line("synced") {
                    CloudNote(
                        if (needed.any { g -> g.files.any { it.path in cloud.synced } }) Icons.Rounded.Computer else Icons.Rounded.Code,
                        neededText(needed, cloud)
                    ) {
                        TextButton(onClick = { vm.cloud.toggleSynced() }) { Text(if (cloud.showSynced) "Hide" else "Show") }
                    }
                }
                if (cloud.showSynced) {
                    items(needed, key = { it.files.first().path }) { CloudGroupCard(it, cloud, imageLoader, vm, onPreview) }
                }
            }
        } else if (cloud.section != CloudSection.SIMILAR) {
            // What is in the cloud too is safe to clean at any age, and screenshots have their own choice under "Change".
            val old = if (cloud.section == CloudSection.PHONE || cloud.section == CloudSection.SCREENSHOTS) null
            else oldPick(cloud.section.type, list) { old -> vm.cloud.togglePicks(old.mapTo(HashSet()) { it.path }) }
            if (list.size > 1) line("quick-picks") { QuickPicks(listOfNotNull(old), cloud.listSelected, state.order, cloud.section.type.orders, vm::setOrder) }
            val ticked = forYou.any { it in cloud.listSelected }
            if (ticked || cloud.section.type.canChangeTicks(null)) line("ticked") { TickedNote(cloud.section.type, null, cloud.rules, ticked, vm::setTickRules) }
            cloudList(cloud, list, pictures, imageLoader, vm, only, toggleOnly, onPreview)
        }
        if (cloud.section == CloudSection.PHONE && state.access == StorageAccess.MEDIA) {
            line("limited") { LimitedAccessBanner(state.onlyChosen, onUpgradeAccess, text = PHONE_LIMITED) }
        }
    }
    }
}

private fun LazyGridScope.cloudList(
    cloud: CloudState, list: List<MediaFile>, pictures: Boolean, imageLoader: ImageLoader, vm: MainViewModel,
    only: Set<String>?, onOnly: () -> Unit, onPreview: (MediaFile) -> Unit
) {
    line("select-all") {
        SelectAllRow(
            cloud.listSelected.size, list.size, only != null, if (list.size > LONG_LIST) onOnly else null,
            onClick = { vm.cloud.toggleAll() }
        )
    }
    items(only?.let { o -> list.filter { it.path in o } } ?: list, key = { it.path }) { file ->
        ListedFile(
            file = file,
            asPicture = pictures,
            note = cloud.noteOn(file) ?: when {
                cloud.section != CloudSection.LARGE -> null
                file.path in cloud.suggested -> "Extra copy"
                pictures -> null
                else -> cloud.section.type.junkReason(file, cloud.rules)
            },
            showFolder = true,
            selected = file.path in cloud.listSelected,
            imageLoader = imageLoader,
            onPreview = { onPreview(file) },
            onToggle = { vm.cloud.toggle(file) }
        )
    }
}

@Composable
private fun CloudGroupCard(
    group: DuplicateGroup,
    cloud: CloudState,
    imageLoader: ImageLoader,
    vm: MainViewModel,
    onPreview: (MediaFile) -> Unit
) {
    val anySelected = group.files.any { it.path in cloud.selected }
    // Nothing to offer in one tap when all but one are synced from a computer or in a code project.
    val canPick = anySelected || cloud.extras(group) > 0
    FileGroupCard(
        title = "${group.files.size} copies · ${formatSize(group.size)} each",
        subtitle = if (group.files.count { it.path in cloud.shared } > 1) "Files you share are never picked for you"
        else group.files.firstNotNullOfOrNull { cloud.reasons[it.path] },
        actionLabel = if (!canPick) null else if (anySelected) "Keep all" else "Keep one",
        actionIcon = if (anySelected) Icons.Rounded.DoneAll else Icons.Rounded.Restore,
        onAction = { vm.cloud.keepAllOrOne(group.files.map { it.path }) }
    ) {
        if (group.kind == FileKind.IMAGE || group.kind == FileKind.VIDEO) {
            TileStrip(group.files, key = { it.path }) { file ->
                MediaTile(
                    file = file,
                    caption = (if (file.path in cloud.synced) "Synced · " else if (file.path in cloud.projects) "Project · " else if (file.path in cloud.shared) "Shared · " else "") + shortFolder(file.folder),
                    checked = file.path in cloud.selected,
                    imageLoader = imageLoader,
                    onOpen = { onPreview(file) },
                    onToggle = { vm.cloud.toggle(file) }
                )
            }
        } else {
            GroupRows(group.files, group.files.first().path) { file ->
                FileCheckRow(
                    file = file,
                    checked = file.path in cloud.selected,
                    imageLoader = imageLoader,
                    onOpen = { onPreview(file) },
                    onToggle = { vm.cloud.toggle(file) },
                    note = cloud.noteOn(file)
                )
            }
        }
    }
}

/** Why the folded groups aren't offered for cleaning. */
private fun neededText(groups: List<DuplicateGroup>, cloud: CloudState): String {
    val synced = groups.any { g -> g.files.any { it.path in cloud.synced } }
    val projects = groups.any { g -> g.files.any { it.path in cloud.projects } }
    val count = countOf(groups.size, "group")
    return when {
        synced && projects -> "$count synced from a computer or in code projects. Not picked for you: they may be needed there."
        projects -> "$count in code projects. Not picked for you: a project can need the same file in several places."
        else -> "$count synced from a computer. Not picked for you: cleaning can remove files from that computer too."
    }
}

/** Trashed files still count towards the storage limit: say so, and lead to where they can be emptied. */
@Composable
internal fun CloudTrashNote(info: CloudInfo, trashed: Long) {
    val context = LocalContext.current
    CloudNote(
        Icons.Rounded.RestoreFromTrash,
        "${formatSize(trashed)} in ${info.name}'s ${info.bin} still takes up space. It empties itself after ${info.trashDays} days."
    ) {
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.trashUrl)))
            } catch (e: ActivityNotFoundException) {
                // No browser and no provider app: the note itself says what happens.
            }
        }) { Text("Open") }
    }
}

/** Something to know about the results, with what can be done about it. */
@Composable
private fun CloudNote(icon: ImageVector, text: String, action: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            action()
        }
    }
}

@Composable
private fun Nothing(title: String, text: String) = EmptyState(Icons.Rounded.AutoAwesome, title, text)

@Composable
private fun Working(title: String, detail: String?, progress: Float?, onCancel: (() -> Unit)?) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (progress != null && progress > 0f) {
            CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(96.dp), strokeWidth = 8.dp)
        } else {
            CircularProgressIndicator(Modifier.size(96.dp), strokeWidth = 8.dp)
        }
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (detail != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (onCancel != null) {
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = onCancel) {
                Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Cancel")
            }
        }
    }
}
