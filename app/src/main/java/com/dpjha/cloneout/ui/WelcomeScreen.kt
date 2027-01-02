package com.dpjha.cloneout.ui

import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dpjha.cloneout.cloud.CloudCard
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.ui.theme.BrandIndigo
import com.dpjha.cloneout.ui.theme.brandGradient
import kotlin.math.abs

/** One slide of the welcome story. */
data class StorySlide(
    /** Used in analytics: never change one that shipped. */
    val id: String,
    val title: String,
    val text: String,
    val picture: StoryPicture
)

/** The story for the storage there is. All cloud providers share one slide; without any, it is left out. */
fun storySlides(cloudNames: List<String>): List<StorySlide> = listOfNotNull(
    StorySlide("photos", "Clear duplicate photos", "Finds the copies and always keeps one.", StoryPicture.PHOTOS),
    StorySlide("whatsapp", "Tidy up WhatsApp", "Repeated forwards, old screenshots and large files, all in one place.", StoryPicture.WHATSAPP),
    if (cloudNames.isEmpty()) null else StorySlide(
        "cloud", "Clean your cloud too", "Finds extra copies in ${nameList(cloudNames)}.", StoryPicture.CLOUD
    ),
    StorySlide("control", "You stay in control", "You pick what goes, and can bring it back. Your files are never uploaded.", StoryPicture.CONTROL)
)

/** "A", "A and B", "A, B and C" */
internal fun nameList(names: List<String>): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

private const val SLIDE_MS = 4_000f
private const val FADE_MS = 250f

/** A press longer than this is a hold (pause), not a tap. */
private const val TAP_MS = 300L

/**
 * The first thing a new user sees: a short story of what the app does, with the button to the first scan on every slide.
 * The slides move on by themselves and stop at the last one; tap a side or swipe to move, hold to pause. With animations
 * off or a screen reader on they stand still. Shown once. Only true numbers here, no invented savings.
 * Each way out reports the slide it was taken from.
 */
@Composable
fun WelcomeScreen(
    storage: StorageInfo?,
    clouds: List<CloudCard>,
    onScan: (slide: String) -> Unit,
    onCloud: (id: String, slide: String) -> Unit,
    onSkip: (slide: String) -> Unit,
    onBack: (slide: String) -> Unit,
    hint: String? = null,
    still: Boolean = rememberStandStill()
) {
    val slides = remember(clouds.map { it.info.name }) { storySlides(clouds.map { it.info.name }) }
    var at by rememberSaveable { mutableIntStateOf(0) }
    val index = at.coerceIn(slides.indices)
    val slide = slides[index]
    var progress by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }

    fun go(to: Int) {
        if (to !in slides.indices) return
        at = to
        progress = 0f
    }

    BackHandler { onBack(slide.id) }

    LaunchedEffect(index, held, still, slides.size) {
        if (held || still) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (progress < 1f) withFrameNanos { now ->
            // A slow frame (the app is still starting) must not eat the story.
            progress = (progress + ((now - last) / 1_000_000f).coerceAtMost(100f) / SLIDE_MS).coerceAtMost(1f)
            last = now
        }
        go(index + 1)
    }

    Column(
        Modifier.fillMaxSize().background(brandGradient()).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        StoryBars(slides.size, index) { if (still) 1f else progress }
        TextButton(
            onClick = { onSkip(slide.id) },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            modifier = Modifier.align(Alignment.End).padding(horizontal = 8.dp)
        ) { Text("Skip") }

        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth()
                .storyGestures(onHold = { held = it }, onMove = { go(index + it) })
        ) {
            val fade = Modifier.graphicsLayer { alpha = if (still) 1f else (progress * SLIDE_MS / FADE_MS).coerceAtMost(1f) }
            val picture = @Composable { modifier: Modifier ->
                Box(modifier) {
                    StoryPictureView(slide.picture, { if (still) slide.picture.still else progress }, fade.fillMaxSize().padding(16.dp))
                    Row(Modifier.fillMaxSize()) {
                        Side("Previous slide", index > 0, still, Alignment.CenterStart) { go(index - 1) }
                        Side("Next slide", index < slides.lastIndex, still, Alignment.CenterEnd) { go(index + 1) }
                    }
                }
            }
            val showStorage = slide.picture == StoryPicture.CONTROL
            if (maxWidth > maxHeight * 1.3f) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).then(fade)) {
                        Words(slide)
                        if (showStorage) PhoneStorage(storage)
                    }
                    picture(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                // Big fonts on a small screen scroll; the picture takes what is left and the buttons never move away.
                val most = maxHeight * 0.6f
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = most).verticalScroll(rememberScrollState()).then(fade)) {
                        Words(slide)
                        if (showStorage) PhoneStorage(storage)
                    }
                    picture(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }

        Column(
            Modifier.widthIn(max = 560.dp).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Above the main button, which stays in the same place on every slide. Also on the last slide: the story stops there.
            if (slide.picture == StoryPicture.CLOUD || index == slides.lastIndex) clouds.take(2).forEach { c ->
                OutlinedButton(
                    onClick = { onCloud(c.info.id, slide.id) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) {
                    Icon(Icons.Rounded.Cloud, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan ${c.info.name}", fontWeight = FontWeight.SemiBold)
                }
            }
            Button(
                onClick = { onScan(slide.id) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = BrandIndigo),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            ) {
                Icon(Icons.Rounded.Search, null)
                Spacer(Modifier.width(8.dp))
                Text("Scan my device", fontWeight = FontWeight.SemiBold)
            }
            if (hint != null) Text(
                hint, Modifier.fillMaxWidth(), color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun Words(slide: StorySlide) {
    // Read out when the slide changes, title first.
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            slide.title, style = MaterialTheme.typography.headlineLarge, color = Color.White,
            textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() }
        )
        Spacer(Modifier.height(10.dp))
        Text(
            slide.text, style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center
        )
    }
}

/** How full this phone really is. */
@Composable
private fun PhoneStorage(storage: StorageInfo?) {
    if (storage == null) return
    Column(
        Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        StorageBar(storage.usedFraction, height = 14.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            "${formatSize(storage.used)} of ${formatSize(storage.total)} used on this device",
            style = MaterialTheme.typography.titleMedium, color = Color.White, textAlign = TextAlign.Center
        )
    }
}

/** One bar per slide: full for the ones seen, filling up for the one on screen. */
@Composable
private fun StoryBars(count: Int, index: Int, progress: () -> Float) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .semantics { contentDescription = "Slide ${index + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        repeat(count) { i ->
            Canvas(Modifier.weight(1f).height(4.dp)) {
                val round = CornerRadius(size.height / 2)
                val done = size.width * (if (i < index) 1f else if (i > index) 0f else progress())
                drawRoundRect(Color.White.copy(alpha = 0.3f), cornerRadius = round)
                if (done > 0f) drawRoundRect(Color.White, Offset(if (rtl) size.width - done else 0f, 0f), Size(done, size.height), round)
            }
        }
    }
}

/** Half of the picture as a button for screen readers; fingers go through to [storyGestures]. An arrow shows when nothing moves by itself. */
@Composable
private fun RowScope.Side(
    label: String, enabled: Boolean, arrow: Boolean, where: Alignment, onClick: () -> Unit
) {
    val button = if (!enabled) Modifier else Modifier.semantics {
        contentDescription = label
        role = Role.Button
        onClick { onClick(); true }
    }
    Box(Modifier.weight(1f).fillMaxHeight().then(button), contentAlignment = where) {
        if (enabled && arrow) Icon(
            if (where == Alignment.CenterStart) Icons.AutoMirrored.Rounded.KeyboardArrowLeft else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            null, tint = Color.White, modifier = Modifier.padding(4.dp)
        )
    }
}

/** Tap a side or swipe to move by one slide (-1 or 1), hold to pause. */
@Composable
private fun Modifier.storyGestures(onHold: (Boolean) -> Unit, onMove: (Int) -> Unit): Modifier {
    val hold by rememberUpdatedState(onHold)
    val move by rememberUpdatedState(onMove)
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    return pointerInput(forward) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            hold(true)
            try {
                var moved = Offset.Zero
                var scrolled = false
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    moved = change.position - down.position
                    if (change.isConsumed) scrolled = true
                    if (!change.pressed) {
                        val swipe = abs(moved.x) > 48.dp.toPx() && abs(moved.x) > abs(moved.y)
                        val tap = moved.getDistance() < viewConfiguration.touchSlop && change.uptimeMillis - down.uptimeMillis < TAP_MS
                        if (!scrolled && swipe) move(if (moved.x < 0) forward else -forward)
                        else if (!scrolled && tap) move(if (down.position.x > size.width / 2f) forward else -forward)
                        break
                    }
                }
            } finally {
                hold(false)
            }
        }
    }
}

/** Animations are turned off on this phone, or a screen reader is on: slides must not move by themselves. */
@Composable
private fun rememberStandStill(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
            (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
    }
}
