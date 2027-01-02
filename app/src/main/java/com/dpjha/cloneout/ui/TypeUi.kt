package com.dpjha.cloneout.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.FileOrder
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.Place
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.oldDays
import com.dpjha.cloneout.TickRules
import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import com.dpjha.cloneout.ageText
import com.dpjha.cloneout.canChangeTicks
import com.dpjha.cloneout.tickedFor
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.saveable.rememberSaveable
import com.dpjha.cloneout.oldOnes
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What the pages of every storage share: the header, one-tap selections and the order of a list.

val CleanType.icon: ImageVector
    get() = when (this) {
        CleanType.DUPLICATES -> Icons.Rounded.ContentCopy
        CleanType.SIMILAR -> Icons.Rounded.PhotoLibrary
        CleanType.SCREENSHOTS -> Icons.Rounded.Screenshot
        CleanType.LARGE -> Icons.Rounded.Storage
        CleanType.OLD_SENT -> Icons.Rounded.History
        CleanType.ON_DEVICE -> Icons.Rounded.PhoneAndroid
    }

/** The top of a page: Back, what it is, and below it the storage or account it is about. */
@Composable
fun StorageHeader(
    title: String, onBack: () -> Unit, subtitle: String? = null,
    icon: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        if (icon != null) {
            icon()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

/** The header of one clean type. */
@Composable
fun TypeHeader(state: UiState, vm: MainViewModel, actions: @Composable RowScope.() -> Unit = {}) =
    StorageHeader(state.cleanType.label, vm::back, state.storageName, actions = actions)

/** A selection in one tap: [label] and the files it picks. */
class Pick(val label: String, val files: List<MediaFile>, val toggle: () -> Unit)

/**
 * One-tap selections. A chip is on when every file it matches (among those shown) is selected;
 * tapping it selects them all, or unselects them when it is on.
 */
@Composable
fun QuickPicks(picks: List<Pick>, selected: Set<String>, order: FileOrder, orders: List<FileOrder>, onOrder: (FileOrder) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (picks.isNotEmpty()) SectionTitle("Quick select")
            Spacer(Modifier.weight(1f))
            OrderButton(order, orders, onOrder)
        }
        if (picks.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

@Composable
private fun OrderButton(order: FileOrder, orders: List<FileOrder>, onOrder: (FileOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(Icons.AutoMirrored.Rounded.Sort, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(order.label)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            CloseOnBack { open = false }
            orders.forEach { o ->
                DropdownMenuItem(
                    text = { Text(o.label) },
                    leadingIcon = { if (o == order) Icon(Icons.Rounded.Check, null) else Spacer(Modifier.size(24.dp)) },
                    onClick = { open = false; onOrder(o) }
                )
            }
        }
    }
}

/** Inside a menu: Back closes it. From Android 16 on the menu doesn't hear of Back by itself. */
@Composable
fun CloseOnBack(close: () -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val view = LocalView.current
    val now by rememberUpdatedState(close)
    DisposableEffect(view) {
        val onBack = OnBackInvokedCallback { now() }
        val window = view.findOnBackInvokedDispatcher()
        window?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, onBack)
        onDispose { window?.unregisterOnBackInvokedCallback(onBack) }
    }
}

/** A list with nothing but photos and videos shows them as pictures. */
fun allPictures(files: List<MediaFile>): Boolean = files.isNotEmpty() && files.all { it.kind == FileKind.IMAGE || it.kind == FileKind.VIDEO }

/** "27 Dec" this year, "Dec 2024" before: a whole date gets cut off on a tile. The preview has it. */
private fun shortDate(context: android.content.Context, at: Long): String {
    val year = { t: Long -> java.util.Calendar.getInstance().apply { timeInMillis = t }.get(java.util.Calendar.YEAR) }
    val month = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(
        context, at,
        month or if (year(at) == year(System.currentTimeMillis())) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_NO_MONTH_DAY or DateUtils.FORMAT_SHOW_YEAR
    )
}

/** One file of a plain list: a picture where all of them are ([allPictures]), otherwise a row. [note]: something to know about it. */
@Composable
fun ListedFile(
    file: MediaFile, asPicture: Boolean, note: String?, showFolder: Boolean, selected: Boolean,
    imageLoader: ImageLoader, onPreview: () -> Unit, onToggle: () -> Unit
) {
    if (asPicture) {
        val context = LocalContext.current
        val date = remember(file.dateModified) { shortDate(context, file.dateModified) }
        MediaTile(
            file, formatSize(file.size) + "\n" + (note?.substringBefore(" · ") ?: date), selected, imageLoader, onPreview, onToggle,
            Modifier.fillMaxWidth().aspectRatio(1f), badge = null
        )
    } else FileSelectRow(file, note, showFolder, selected, imageLoader, onPreview, onToggle)
}

/** Why some files of a list are ticked already ([ticked]: some are), and where that is a matter of taste, the way to change it. */
@Composable
fun TickedNote(type: CleanType, place: Place?, rules: TickRules, ticked: Boolean, onRules: (TickRules) -> Unit) {
    val text = if (ticked) type.tickedFor(place, rules) ?: return else "Nothing is ticked for you."
    var changing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (type.canChangeTicks(place)) TextButton(onClick = { changing = true }) { Text("Change") }
    }
    if (changing) AlertDialog(
        onDismissRequest = { changing = false },
        title = { Text("Ticked for you") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { TickChoice(type, rules, onRules) } },
        confirmButton = { TextButton(onClick = { changing = false }) { Text("Done") } }
    )
}

/** The choice for one list, the same in Settings and on its page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TickChoice(type: CleanType, rules: TickRules, onRules: (TickRules) -> Unit) {
    val shots = type == CleanType.SCREENSHOTS
    val now = if (shots) rules.screenshotDays else rules.videoDays
    Text(
        if (shots) "Screenshots" else "Videos in Large files",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (shots) TickRules.SCREENSHOTS else TickRules.VIDEOS).forEach { days ->
            FilterChip(
                selected = now == days,
                onClick = { onRules(if (shots) rules.copy(screenshotDays = days) else rules.copy(videoDays = days)) },
                label = { Text(when (days) { 0 -> "All"; TickRules.NEVER -> if (shots) "None" else "Never"; else -> olderThan(days) }) }
            )
        }
    }
}

fun olderThan(days: Int) = "Older than ${ageText(days)}"

fun oldPick(type: CleanType, files: List<MediaFile>, toggle: (List<MediaFile>) -> Unit): Pick? =
    type.oldOnes(files).ifEmpty { null }?.let { old -> Pick(olderThan(type.oldDays), old) { toggle(old) } }

private val appIcons = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()

/** The icon of the first of [apps] that is installed, so a storage looks as it does on the Home screen; otherwise [fallback]. */
@Composable
fun StorageIcon(apps: List<String>, fallback: ImageVector, size: Dp = 40.dp) {
    val pm = LocalContext.current.packageManager
    val px = with(LocalDensity.current) { 48.dp.roundToPx() }
    val icon by produceState(apps.firstNotNullOfOrNull { appIcons[it] }, apps) {
        if (value == null) value = withContext(Dispatchers.IO) {
            apps.firstNotNullOfOrNull { app ->
                runCatching { pm.getApplicationIcon(app).toBitmap(px, px).asImageBitmap() }.getOrNull()?.also { appIcons[app] = it }
            }
        }
    }
    icon?.let { Image(it, null, Modifier.size(size)) } ?: IconCircle(fallback, size = size)
}

val WHATSAPP_APPS = listOf("com.whatsapp", "com.whatsapp.w4b")

/** The icon of the open storage. */
@Composable
fun OpenStorageIcon(state: UiState, size: Dp = 36.dp) = when {
    state.phase == Phase.CLOUD -> StorageIcon(listOfNotNull(state.cloud.open?.app), Icons.Rounded.Cloud, size)
    state.place == Place.WHATSAPP -> StorageIcon(WHATSAPP_APPS, Icons.Rounded.Chat, size)
    else -> IconCircle(Icons.Rounded.PhoneAndroid, size = size)
}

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
