package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.Tab
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Shape
import com.dpjha.cloneout.formatCount
import androidx.compose.material3.IconToggleButton
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import com.dpjha.cloneout.formatSize
import okhttp3.OkHttpClient
import java.text.DateFormat
import java.util.Date
import com.dpjha.cloneout.R
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.ui.theme.brandGradient
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dpjha.cloneout.data.FileDetails
import com.dpjha.cloneout.data.FileDetailsLoader
import com.dpjha.cloneout.data.formatDuration

// ---- File kinds: one label, icon and colour everywhere ----

val FileKind.label: String
    get() = when (this) {
        FileKind.IMAGE -> "Photos"
        FileKind.VIDEO -> "Videos"
        FileKind.AUDIO -> "Audio"
        FileKind.DOCUMENT -> "Documents"
        FileKind.ARCHIVE -> "Archives"
        FileKind.APP -> "Apps"
        FileKind.OTHER -> "Other"
    }

val FileKind.icon: ImageVector
    get() = when (this) {
        FileKind.IMAGE -> Icons.Rounded.Image
        FileKind.VIDEO -> Icons.Rounded.Videocam
        FileKind.AUDIO -> Icons.Rounded.MusicNote
        FileKind.DOCUMENT -> Icons.Rounded.Description
        FileKind.ARCHIVE -> Icons.Rounded.Archive
        FileKind.APP -> Icons.Rounded.Android
        FileKind.OTHER -> Icons.Rounded.InsertDriveFile
    }

val FileKind.tint: Color
    get() = when (this) {
        FileKind.IMAGE -> Color(0xFF0E9F8E)
        FileKind.VIDEO -> Color(0xFF7C4DFF)
        FileKind.AUDIO -> Color(0xFFE0457B)
        FileKind.DOCUMENT -> Color(0xFF2F6FED)
        FileKind.ARCHIVE -> Color(0xFFE8A317)
        FileKind.APP -> Color(0xFF3DA35D)
        FileKind.OTHER -> Color(0xFF7A7F8E)
    }

fun folderLabel(folder: String): String = com.dpjha.cloneout.data.friendlyFolder(folder)

// ---- Images ----

/** Address of a cloud file's picture at about the given size, or null. Set once around the whole app. */
val LocalCloudPicture = staticCompositionLocalOf<(MediaFile, Int) -> String?> { { _, _ -> null } }

/**
 * What to load to show [file] at about [px] pixels: the file itself, or the provider's small picture for a
 * cloud file. Null when there is nothing to show. Cloud pictures are kept in memory only.
 */
@Composable
fun pictureOf(file: MediaFile, px: Int): ImageRequest? {
    val b = ImageRequest.Builder(LocalContext.current).size(px).crossfade(true)
    if (file.remote == null) return b.data(File(file.path)).build()
    val url = LocalCloudPicture.current(file, px) ?: return null
    return b.data(url).diskCachePolicy(CachePolicy.DISABLED).build()
}

/**
 * One image loader for the whole app (with video frame support), shared via remember. [headers] adds what a
 * cloud provider needs to hand out its pictures; [renew] gives a new address for one that has expired.
 */
@Composable
fun rememberImageLoader(
    headers: (String) -> Map<String, String> = { emptyMap() },
    renew: (String) -> String? = { null }
): ImageLoader {
    val context = LocalContext.current
    return remember {
        ImageLoader.Builder(context)
            .okHttpClient {
                OkHttpClient.Builder().addInterceptor { chain ->
                    val url = chain.request().url.toString()
                    fun load(address: String) = chain.proceed(
                        chain.request().newBuilder().url(address).apply { headers(address).forEach { (k, v) -> header(k, v) } }.build()
                    )
                    val answer = load(url)
                    val again = if (answer.code in 400..499) renew(url) else null
                    if (again == null) answer else { answer.close(); load(again) }
                }.build()
            }
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
    }
}

/**
 * Facts read from the file (video/audio length, PDF pages and first page, APK name and icon), loaded
 * in the background for files on screen. Null for photos and other types, and until loaded.
 */
@Composable
fun rememberFileDetails(file: MediaFile, size: Dp = 48.dp): FileDetails? {
    if (file.remote != null) return null
    if (file.kind != FileKind.VIDEO && file.kind != FileKind.AUDIO &&
        file.kind != FileKind.DOCUMENT && file.kind != FileKind.APP
    ) return null
    val context = LocalContext.current.applicationContext
    val px = with(LocalDensity.current) { size.roundToPx() }
    val details by produceState(FileDetailsLoader.cached(file), file.path, file.size, file.dateModified) {
        if (value == null) value = FileDetailsLoader.load(context, file, px)
    }
    return details
}

/**
 * Square thumbnail. Photos and videos show the picture; videos get a Play badge and their length;
 * audio shows its length; PDFs show their first page; APKs show the app's icon; anything else shows
 * its type icon and extension.
 */
@Composable
fun FileThumb(
    file: MediaFile,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp
) {
    val details = rememberFileDetails(file, size)
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(file.kind.tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        val picture = details?.picture
        val px = with(LocalDensity.current) { size.roundToPx() }
        // Cloud providers have a picture of documents too.
        val shown = if (file.kind == FileKind.IMAGE || file.kind == FileKind.VIDEO || file.remote != null) pictureOf(file, px) else null
        when {
            shown != null -> {
                AsyncImage(
                    model = shown,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            picture != null && file.kind == FileKind.APP -> Image(
                picture.asImageBitmap(), null, Modifier.size(size * 0.72f)
            )
            picture != null -> Image(
                picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter
            )
            else -> {
                val ext = file.name.substringAfterLast('.', "").uppercase().takeIf { it.length in 1..4 }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(file.kind.icon, null, tint = file.kind.tint, modifier = Modifier.size(size * if (ext != null) 0.42f else 0.5f))
                    if (ext != null && file.kind != FileKind.AUDIO) {
                        Text(
                            ext,
                            color = file.kind.tint,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            lineHeight = 10.sp
                        )
                    }
                }
            }
        }
        if (file.kind == FileKind.VIDEO) PlayBadge(size * 0.42f)
        val duration = details?.durationMs
        if (duration != null) {
            Text(
                formatDuration(duration),
                color = Color.White,
                fontSize = 9.sp,
                lineHeight = 10.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 3.dp)
            )
        }
        if (file.kind == FileKind.DOCUMENT && picture != null) {
            // Page thumbnails are mostly white: a hairline keeps the tile's edge visible.
            Box(Modifier.fillMaxSize().border(1.dp, file.kind.tint.copy(alpha = 0.25f), RoundedCornerShape(12.dp)))
        }
    }
}

/** Round "this plays" badge, the same on list thumbnails and photo tiles. */
@Composable
fun PlayBadge(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

// ---- Rows of the plain lists (large files, WhatsApp, screenshots, cloud) ----

/**
 * "3 of 20 selected", and one tap for all of them. Long lists also get [onOnly]: show only what was selected
 * when it was tapped, so unticking something doesn't make it jump away.
 */
@Composable
fun SelectAllRow(selected: Int, total: Int, only: Boolean = false, onOnly: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${formatCount(selected)} of ${formatCount(total)} selected",
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f)
        )
        if (onOnly != null && (only || selected in 1 until total || total > LONG_LIST && selected > 0)) {
            IconToggleButton(checked = only, onCheckedChange = { onOnly() }) {
                Icon(Icons.Rounded.FilterList, if (only) "Show all files" else "Show only selected")
            }
        }
        TextButton(onClick = onClick) { Text(if (total > 0 && selected == total) "Clear" else "Select all") }
    }
}

/** A file in a plain list: tap to preview, checkbox = clean this. [facts] follow its size and date. */
@Composable
fun FileSelectRow(
    file: MediaFile,
    facts: String?,
    showFolder: Boolean,
    selected: Boolean,
    imageLoader: ImageLoader,
    onPreview: () -> Unit,
    onToggle: () -> Unit
) {
    val date = remember(file.dateModified) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.dateModified)) }
    // "12 pages", "WhatsApp 2.24.1": shown under the name (lengths are on the thumbnail).
    val details = rememberFileDetails(file)
    val fact = if (file.kind == FileKind.DOCUMENT || file.kind == FileKind.APP) details?.summary else null
    Card(
        Modifier.fillMaxWidth().openMark(file.path, MaterialTheme.shapes.large).clickable(onClick = onPreview),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FileThumb(file, imageLoader)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(formatSize(file.size), date, fact, facts).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (showFolder) {
                    Text(
                        folderLabel(file.folder),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
        }
    }
}

/** An outline around the file whose preview is open beside the list. */
@Composable
fun Modifier.openMark(path: String, shape: Shape = MaterialTheme.shapes.medium): Modifier {
    val beside = LocalPreviewBeside.current && LocalOverlayHost.current?.openPath == path
    return if (beside) border(2.dp, MaterialTheme.colorScheme.primary, shape) else this
}

// ---- Small building blocks ----

/** A tab of a results screen: icon above the label on a narrow window, before it on a wide one (saves height). */
@Composable
fun SectionTab(selected: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit, text: String) {
    val label = @Composable { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val others = MaterialTheme.colorScheme.onSurfaceVariant
    if (LocalRoom.current.width >= MEDIUM_WIDTH) LeadingIconTab(selected, onClick, icon = icon, text = label, unselectedContentColor = others)
    else Tab(selected, onClick, icon = icon, text = label, unselectedContentColor = others)
}

/** How high a row of [SectionTab]s is. */
@Composable
fun tabsHeight(): Dp = if (LocalRoom.current.width >= MEDIUM_WIDTH) 48.dp else 72.dp

/** [second] under [first], or at the end of the same line when there is room. */
@Composable
fun SideOrStack(first: @Composable ColumnScope.() -> Unit, second: @Composable () -> Unit) {
    if (LocalRoom.current.width >= MEDIUM_WIDTH) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), content = first)
            Spacer(Modifier.width(16.dp))
            second()
        }
    } else {
        Column {
            first()
            Spacer(Modifier.height(14.dp))
            second()
        }
    }
}

/** How full a storage is, on the brand gradient (Home, the welcome page). */
@Composable
fun StorageBar(fraction: Float, height: Dp = 8.dp) {
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)),
        color = Color.White,
        trackColor = Color.White.copy(alpha = 0.25f)
    )
}

/** Round tinted icon, used for card headers and empty states. */
@Composable
fun IconCircle(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    background: Color = MaterialTheme.colorScheme.primaryContainer,
    size: Dp = 40.dp
) {
    Box(modifier.size(size).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

/** The app icon, drawn from the same vectors as the launcher icon. */
@Composable
fun AppMark(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .border(1.5.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(size * 0.28f)),
        contentAlignment = Alignment.Center
    ) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
        Image(
            painterResource(R.drawable.ic_launcher_foreground), null,
            Modifier.fillMaxSize().scale(1.5f)
        )
    }
}

/** Gradient banner container used for the Home and Results headers. */
@Composable
fun GradientCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(brandGradient())
            .padding(22.dp)
    ) { content() }
}

@Composable
fun StatCard(value: String, label: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Card(
        modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            IconCircle(icon, size = 38.dp)
            Spacer(Modifier.height(12.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/** Friendly full-screen message with an icon and an optional button. */
/** An empty list, inside a list that goes on below. */
@Composable
fun NothingHere(title: String, text: String?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconCircle(Icons.Rounded.AutoAwesome, size = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 480.dp)
            )
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconCircle(icon, size = 88.dp)
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp)
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}
