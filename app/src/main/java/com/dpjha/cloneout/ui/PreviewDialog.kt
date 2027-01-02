package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.positionChanged
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.dpjha.cloneout.data.formatDuration
import kotlinx.coroutines.delay
import androidx.compose.material3.Slider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.compose.AsyncImage
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.kindOfExtension
import com.dpjha.cloneout.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Full-screen preview of one file. Used for duplicates (action = keep / remove) and for the Trash
 * (action = restore). Flip through the other files in the list by swiping, or with the arrows.
 */
@Composable
fun PreviewDialog(
    files: List<MediaFile>,
    index: Int,
    imageLoader: ImageLoader,
    statusText: String,
    statusIsWarning: Boolean,
    actionLabel: String,
    actionIcon: ImageVector,
    actionEnabled: Boolean,
    onIndex: (Int) -> Unit,
    onAction: () -> Unit,
    onClose: () -> Unit
) {
    val file = files[index]
    val context = LocalContext.current
    // Once per time the preview opens (not when flipping between files).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.dpjha.cloneout.telemetry.Telemetry.event("preview_open", "kind" to file.kind.name.lowercase())
    }

    // Full-screen layer in the activity window, not a Dialog: Dialog windows got wrong
    // navigation-bar insets on some phones and clipped the bottom buttons.
    PreviewLayer(file.path) {
        BackHandler(onBack = onClose)
        // Surface also swallows touches so nothing underneath reacts.
        Surface(Modifier.fillMaxSize()) {
            val previous = { onIndex((index - 1 + files.size) % files.size) }
            val next = { onIndex((index + 1) % files.size) }
            val about = @Composable {
                // Top bar
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close") }
                    Column(Modifier.weight(1f)) {
                        Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${index + 1} of ${files.size} · ${formatSize(file.size)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { openExternally(context, file) }) {
                        Icon(Icons.Rounded.OpenInNew, if (file.remote != null) "Open online" else "Open in another app")
                    }
                }

                // Where it lives
                Text(
                    folderLabel(file.folder) + " · " + DateFormat.getDateInstance().format(Date(file.dateModified)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (statusIsWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
            val body = @Composable { modifier: Modifier ->
                PreviewPages(files, index, onIndex, modifier.padding(vertical = 8.dp)) { PreviewBody(it, imageLoader) }
            }
            val actions = @Composable {
                // Bottom bar: previous, main action, next
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledIconButton(
                        onClick = previous,
                        enabled = files.size > 1
                    ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous") }
                    Button(
                        onClick = onAction,
                        enabled = actionEnabled,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Icon(actionIcon, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(actionLabel, maxLines = 2, textAlign = TextAlign.Center)
                    }
                    FilledIconButton(
                        onClick = next,
                        enabled = files.size > 1
                    ) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next") }
                }
            }
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .previewKeys(files.size > 1, previous, next, onClose)
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                if (maxHeight < COMPACT_HEIGHT && maxWidth > maxHeight) {
                    // A phone on its side: stacked, the bars would leave no room for the picture.
                    Row(Modifier.fillMaxSize()) {
                        body(Modifier.weight(1f).fillMaxHeight())
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.width(300.dp).fillMaxHeight()) {
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { about() }
                            actions()
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        about()
                        body(Modifier.weight(1f).fillMaxWidth())
                        actions()
                    }
                }
            }
        }
    }
}

/**
 * The files side by side, to swipe through. [index] stays the one truth: a swipe reports the page that fills most of the
 * room, so the name and the buttons always belong to the picture in view, and the arrows move the page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PreviewPages(files: List<MediaFile>, index: Int, onIndex: (Int) -> Unit, modifier: Modifier, page: @Composable (MediaFile) -> Unit) {
    val paths = remember(files) { files.map { it.path } }
    // Another list (a different group, or a file that's gone) starts afresh, at the file it was opened for.
    key(paths) {
        val pager = rememberPagerState(index) { paths.size }
        val current by rememberUpdatedState(index)
        val report by rememberUpdatedState(onIndex)
        LaunchedEffect(index) { if (pager.currentPage != index) pager.scrollToPage(index) }
        LaunchedEffect(pager) {
            snapshotFlow { pager.currentPage }.drop(1).collect { if (it != current) report(it) }
        }
        HorizontalPager(
            pager, modifier, pageSpacing = 16.dp,
            // A short swipe is enough: the usual half of the screen is a long way for a thumb.
            flingBehavior = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = 0.15f)
        ) { i ->
            Box(Modifier.fillMaxSize()) { key(paths[i]) { page(files[i]) } }
        }
    }
}

/** Keyboards (tablets, Chromebooks): left and right flip through the files, Escape closes. */
@Composable
private fun Modifier.previewKeys(many: Boolean, previous: () -> Unit, next: () -> Unit, close: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    return focusRequester(focus)
        .onKeyEvent { e ->
            val act = when (e.key) {
                Key.DirectionLeft -> previous.takeIf { many }
                Key.DirectionRight -> next.takeIf { many }
                Key.Escape -> close
                else -> null
            } ?: return@onKeyEvent false
            if (e.type == KeyEventType.KeyDown) act()
            true
        }
        .focusable()
}

@Composable
private fun PreviewBody(file: MediaFile, imageLoader: ImageLoader) {
    if (file.remote != null) {
        // The provider's picture is enough to recognise a file; the open button shows the real thing.
        if (LocalCloudPicture.current(file, 1) != null) ZoomableImage(file, imageLoader)
        else CantPlay(file.kind, "No preview for this file. Tap the open icon to see it online.")
        return
    }
    when (file.kind) {
        FileKind.IMAGE -> ZoomableImage(file, imageLoader)
        FileKind.VIDEO -> VideoPreview(file)
        FileKind.AUDIO -> AudioPreview(file)
        else -> DocumentPreview(file)
    }
}

@Composable
private fun ZoomableImage(file: MediaFile, imageLoader: ImageLoader) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    AsyncImage(
        model = if (file.remote != null) pictureOf(file, 1600) else File(file.path),
        imageLoader = imageLoader,
        contentDescription = file.name,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        // One finger on a picture that isn't zoomed in swipes to the next file.
                        if (scale > 1f || event.changes.count { it.pressed } > 1) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y
            )
    )
}

/**
 * Video: first frame with a big Play button on top, so it is obvious the file plays. Tapping the
 * video pauses it (the button comes back). A seek bar with the time sits underneath.
 */
@Composable
private fun VideoPreview(file: MediaFile) {
    var video by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val toggle: () -> Unit = {
        video?.let { v ->
            if (v.isPlaying) v.pause() else v.start()
            playing = v.isPlaying
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = video?.currentPosition ?: position
            delay(200)
        }
    }

    if (failed) {
        CantPlay(FileKind.VIDEO, "Can't play this video here. Try \"Open in another app\".")
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setVideoPath(file.path)
                        setOnPreparedListener { mp ->
                            duration = mp.duration
                            seekTo(1) // show the first frame
                        }
                        setOnCompletionListener {
                            playing = false
                            position = duration
                        }
                        setOnErrorListener { _, _, _ ->
                            playing = false
                            failed = true
                            true
                        }
                        setOnClickListener { toggle() }
                        video = this
                    }
                },
                onRelease = { it.stopPlayback() },
                modifier = Modifier.fillMaxSize()
            )
            if (!playing) PlayButton(playing = false, onClick = toggle, size = 80.dp)
        }
        if (duration > 0) {
            PlaybackBar(position, duration) { ms ->
                video?.seekTo(ms)
                position = ms
            }
        }
    }
}

@Composable
private fun AudioPreview(file: MediaFile) {
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    val player = remember(file.path) {
        try {
            MediaPlayer().apply {
                setDataSource(file.path)
                prepare()
            }
        } catch (e: Exception) {
            null
        }
    }
    DisposableEffect(player) {
        player?.setOnCompletionListener {
            playing = false
            position = it.duration
        }
        onDispose { player?.release() }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = runCatching { player?.currentPosition }.getOrNull() ?: position
            delay(200)
        }
    }

    if (player == null) {
        CantPlay(FileKind.AUDIO, "Can't play this audio file")
        return
    }
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PlayButton(
            playing = playing,
            onClick = {
                if (playing) player.pause() else player.start()
                playing = !playing
            },
            size = 96.dp
        )
        Spacer(Modifier.height(24.dp))
        PlaybackBar(position, player.duration) { ms ->
            player.seekTo(ms)
            position = ms
        }
    }
}

/** The one Play / Pause button for videos and audio. */
@Composable
private fun PlayButton(playing: Boolean, onClick: () -> Unit, size: androidx.compose.ui.unit.Dp) {
    FilledIconButton(onClick = onClick, modifier = Modifier.size(size)) {
        Icon(
            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            if (playing) "Pause" else "Play",
            Modifier.size(size / 2)
        )
    }
}

/** Seek bar with "elapsed" and "total" underneath, the same for videos and audio. */
@Composable
private fun PlaybackBar(position: Int, duration: Int, onSeek: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Slider(
            value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { onSeek((it * duration).toInt()) },
            enabled = duration > 0
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatDuration(position.toLong()), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(duration.toLong()), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun CantPlay(kind: FileKind, message: String) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconCircle(kind.icon, tint = kind.tint, background = kind.tint.copy(alpha = 0.14f), size = 96.dp)
        Spacer(Modifier.height(12.dp))
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** "pdf" when the file starts like a PDF, else null. */
private fun sniffExtension(path: String): String? = runCatching {
    File(path).inputStream().use { input ->
        val head = ByteArray(5)
        if (input.read(head) == 5 && String(head, Charsets.US_ASCII) == "%PDF-") "pdf" else null
    }
}.getOrNull()

private val TEXT_EXTENSIONS = setOf("txt", "csv", "md", "json", "xml", "log", "html", "rtf")

@Composable
private fun DocumentPreview(file: MediaFile) {
    val named = file.name.substringAfterLast('.', "").lowercase()
    // No usable extension (e.g. WhatsApp's "DOC-…-WA0000."): look at the first bytes instead.
    val sniffed by produceState<String?>(null, file.path) {
        value = if (kindOfExtension(named) != FileKind.OTHER) named else withContext(Dispatchers.IO) { sniffExtension(file.path) }
    }
    val ext = sniffed ?: named
    when {
        ext == "pdf" -> PdfPreview(file)
        ext in TEXT_EXTENSIONS -> TextPreview(file)
        else -> Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconCircle(file.kind.icon, tint = file.kind.tint, background = file.kind.tint.copy(alpha = 0.14f), size = 96.dp)
            Spacer(Modifier.height(16.dp))
            Text(ext.ifEmpty { "FILE" }.take(5).uppercase(), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "No preview for this type. Tap the open icon to view it in another app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
        }
    }
}

@Composable
private fun TextPreview(file: MediaFile) {
    val text by produceState<String?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                File(file.path).bufferedReader().use { r ->
                    val buf = CharArray(5000)
                    val n = r.read(buf)
                    if (n > 0) String(buf, 0, n) else ""
                }
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            text ?: "Loading…",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace
        )
    }
}

private data class PdfPage(val bitmap: Bitmap?, val count: Int)

@Composable
private fun PdfPreview(file: MediaFile) {
    var page by remember { mutableIntStateOf(0) }
    val rendered by produceState<PdfPage?>(null, file.path, page) {
        value = withContext(Dispatchers.IO) { renderPdfPage(file.path, page) }
    }

    Column(Modifier.fillMaxSize()) {
        val r = rendered
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                r == null -> Text("Loading…")
                r.bitmap == null -> Text("Can't preview this PDF")
                else -> Image(
                    bitmap = r.bitmap.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        if (r != null && r.count > 1) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { page-- }, enabled = page > 0) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous page")
                }
                Text("${page + 1} / ${r.count}", style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = { page++ }, enabled = page < r.count - 1) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next page")
                }
            }
        }
    }
}

private fun renderPdfPage(path: String, index: Int): PdfPage = try {
    val pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    try {
        val count = renderer.pageCount
        val p = renderer.openPage(index.coerceIn(0, count - 1))
        try {
            val w = 1080
            val h = (w.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.WHITE)
            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            PdfPage(bmp, count)
        } finally {
            p.close()
        }
    } finally {
        renderer.close()
        pfd.close()
    }
} catch (e: Exception) {
    PdfPage(null, 0) // unreadable or password-protected
}

private fun openExternally(context: Context, file: MediaFile) {
    if (file.remote != null) {
        val page = file.remote.webUrl
        try {
            if (page != null) context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(page)))
            else Toast.makeText(context, "This file has no page to open", Toast.LENGTH_SHORT).show()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
        }
        return
    }
    val f = File(file.path)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    val mime = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this file type", Toast.LENGTH_SHORT).show()
    }
}
