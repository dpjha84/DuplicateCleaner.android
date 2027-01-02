package com.dpjha.cloneout.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.dpjha.cloneout.ui.theme.cardBorder
import com.dpjha.cloneout.ui.theme.cardColors
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.formatDuration
import com.dpjha.cloneout.data.MediaFile

/*
 * The one layout for a group of files to choose from, used by both Exact copies and Similar photos:
 *  - header: title, one quiet line of explanation, one text action on the right;
 *  - photos and videos as a row of big tiles (you need to see them), other files as rows;
 *  - everywhere the same control: a round tick that means "clean this", and "Keep" or "Best" on what stays.
 */

/** Card shell shared by every group. [hint] replaces [subtitle] when something needs the user's eye. */
@Composable
fun FileGroupCard(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    hint: String? = null,
    onHintAccept: (() -> Unit)? = null,
    actionLabel: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
    locked: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = cardColors(),
        border = cardBorder()
    ) {
        Column(Modifier.padding(top = 10.dp, bottom = 10.dp)) {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (locked) {
                    Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = hint ?: subtitle
                    if (line != null && !locked) {
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hint != null) scheme.tertiary else scheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                when {
                    locked -> Unit
                    hint != null && onHintAccept != null -> GroupAction("Looks good", Icons.Rounded.Check, onHintAccept)
                    actionLabel != null && onAction != null -> GroupAction(actionLabel, actionIcon, onAction)
                }
            }
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun GroupAction(label: String, icon: ImageVector?, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label)
    }
}

/** A horizontal strip of [MediaTile]s. */
@Composable
fun <T : Any> TileStrip(items: List<T>, key: (T) -> Any, tile: @Composable (T) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(items, key = key) { tile(it) }
    }
}

/**
 * A photo or video, in a group or a list. Tap opens the preview; the tick marks it for cleaning.
 * What stays in a group shows a [badge]. [caption] is the most useful fact: where it lives for exact copies,
 * resolution and size for similar photos.
 */
@Composable
fun MediaTile(
    file: MediaFile,
    caption: String,
    checked: Boolean,
    imageLoader: ImageLoader,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier.size(140.dp),
    badge: TileBadge? = TileBadge.KEEP.takeIf { !checked },
    locked: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val px = with(LocalDensity.current) { 140.dp.roundToPx() }

    Box(
        modifier
            .clip(shape)
            .background(scheme.surfaceVariant)
            .clickable(onClick = onOpen)
            .openMark(file.path, shape)
    ) {
        // Locked tiles decode a ~10 px thumbnail and stretch it: a blur on every Android version,
        // and the real picture never reaches the screen.
        val picture = pictureOf(file, if (locked) 10 else px, blurred = locked)
        if (picture == null) {
            Icon(file.kind.icon, null, Modifier.align(Alignment.Center).size(40.dp), tint = file.kind.tint)
        }
        AsyncImage(
            model = picture,
            imageLoader = imageLoader,
            contentDescription = if (locked) null else file.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(if (checked && !locked) 0.5f else 1f)
        )
        if (locked) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Lock, null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
            return@Box
        }
        if (file.kind == FileKind.VIDEO) PlayBadge(36.dp, Modifier.align(Alignment.Center))
        // Caption
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.75f)))
                .padding(start = 8.dp, end = 4.dp, top = 14.dp, bottom = 6.dp)
        ) {
            // Beside the tick there is little room; the line above it has the whole width, so a size isn't cut off.
            val lines = caption.split('\n')
            Column {
                lines.forEachIndexed { i, line ->
                    Text(
                        line, Modifier.padding(end = if (i == lines.lastIndex) 28.dp else 0.dp),
                        style = MaterialTheme.typography.labelSmall, color = Color.White,
                        maxLines = if (lines.size == 1) 2 else 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        // The length tells two takes apart. In a corner of its own: below it would push the size out of sight.
        if (file.kind == FileKind.VIDEO) rememberFileDetails(file)?.durationMs?.let {
            Text(
                formatDuration(it), style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
        if (badge != null) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(badge.icon, null, Modifier.size(12.dp), tint = scheme.onPrimary)
                Spacer(Modifier.width(3.dp))
                Text(badge.label, style = MaterialTheme.typography.labelSmall, color = scheme.onPrimary)
            }
        }
        RoundTick(checked, onToggle, Modifier.align(Alignment.BottomEnd), onPicture = true)
    }
}

enum class TileBadge(val label: String, val icon: ImageVector) {
    KEEP("Keep", Icons.Rounded.Check), BEST("Best", Icons.Rounded.Star)
}

/** The one way to choose a file, on pictures and in rows: ticked = clean this. */
@Composable
fun RoundTick(checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, onPicture: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.size(48.dp).clip(CircleShape).toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(if (onPicture) 8.dp else 12.dp),
        contentAlignment = if (onPicture) Alignment.BottomEnd else Alignment.Center
    ) {
        Box(
            Modifier.size(if (onPicture) 22.dp else 24.dp).clip(CircleShape)
                .background(if (checked) scheme.primary else if (onPicture) Color.Black.copy(alpha = 0.3f) else Color.Transparent)
                .border(if (onPicture) 1.5.dp else 2.dp, if (onPicture) Color.White else if (checked) scheme.primary else scheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(15.dp), tint = scheme.onPrimary)
        }
    }
}

/** A non-visual file in a group (document, audio, archive…): same tick, "Keep" on what stays. */
@Composable
fun FileCheckRow(
    file: MediaFile,
    checked: Boolean,
    imageLoader: ImageLoader,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    /** Something to know before choosing, shown before the folder. */
    note: String? = null
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .openMark(file.path)
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileThumb(file, imageLoader, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!checked) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = scheme.primary)
                    Spacer(Modifier.width(3.dp))
                    Text("Keep · ", style = MaterialTheme.typography.labelSmall, color = scheme.primary)
                }
                Text(
                    (if (note != null) "$note · " else "") + folderLabel(file.folder),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        RoundTick(checked, onToggle)
    }
}

/** Folder name short enough for a tile caption: first and last part ("WhatsApp › Private", "DCIM › Camera"). */
fun shortFolder(folder: String): String {
    val parts = folderLabel(folder).split(" › ", "/").filter { it.isNotBlank() }
    return if (parts.size <= 2) parts.joinToString(" › ") else "${parts.first()} › ${parts.last()}"
}
