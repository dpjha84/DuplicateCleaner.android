package com.dpjha.cloneout.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.dpjha.cloneout.ui.theme.BrandIndigo
import com.dpjha.cloneout.ui.theme.BrandTeal

/** What a slide of the welcome story shows. Everything is drawn, so there are no picture files and no photo rights. */
enum class StoryPicture(
    /** The moment that tells the story best when nothing may move. */
    val still: Float
) { PHOTOS(0.3f), WHATSAPP(0.3f), CLOUD(0.3f), CONTROL(1f) }

/** Draws [picture] at [progress] (0..1). Only the drawing follows the progress, so nothing recomposes while it moves. */
@Composable
fun StoryPictureView(picture: StoryPicture, progress: () -> Float, modifier: Modifier = Modifier) {
    val kit = Kit(
        rememberTextMeasurer(),
        rememberVectorPainter(Icons.Rounded.Check), rememberVectorPainter(Icons.Rounded.Delete),
        rememberVectorPainter(Icons.Rounded.Cloud), rememberVectorPainter(Icons.Rounded.Lock)
    )
    Canvas(modifier) {
        // Every picture is drawn on a 300 x 300 stage that fits the space there is.
        val fit = minOf(size.width / STAGE, size.height / STAGE, 1.4f * density)
        if (fit <= 0f) return@Canvas
        withTransform({
            translate((size.width - STAGE * fit) / 2, (size.height - STAGE * fit) / 2)
            scale(fit, fit, Offset.Zero)
        }) {
            val p = progress()
            when (picture) {
                StoryPicture.PHOTOS -> photos(kit, p)
                StoryPicture.WHATSAPP -> whatsApp(kit, p)
                StoryPicture.CLOUD -> cloud(kit, p)
                StoryPicture.CONTROL -> control(kit, p)
            }
        }
    }
}

private const val STAGE = 300f
private const val CARD = 84f
private const val SHARP = 4f

private class Kit(
    val text: TextMeasurer,
    val check: VectorPainter,
    val trash: VectorPainter,
    val cloud: VectorPainter,
    val lock: VectorPainter
)

/** How far a movement is that runs from [from] to [to] of the slide: 0 before, 1 after, eased in between. */
private fun part(p: Float, from: Float, to: Float) = FastOutSlowInEasing.transform(((p - from) / (to - from)).coerceIn(0f, 1f))

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun mix(a: Offset, b: Offset, t: Float) = Offset(mix(a.x, b.x, t), mix(a.y, b.y, t))

// ---- The four slides ----

/** Two photos with two copies each: the copies are ticked and go to the trash, the originals stay. */
private fun DrawScope.photos(kit: Kit, p: Float) {
    val bin = Offset(150f, 262f)
    val badges = part(p, 0.1f, 0.22f)
    icon(kit.trash, bin, 58f)
    for (row in 0..1) {
        val y = 52f + row * 98f
        for (copy in 1..2) {
            val start = 0.38f + (row * 2 + copy - 1) * 0.07f
            val gone = part(p, start, start + 0.2f)
            if (gone < 1f) at(mix(Offset(56f + copy * 94f, y), bin, gone), 1f - gone) {
                photo(row)
                tick(kit, badges)
            }
        }
        at(Offset(mix(56f, 150f, part(p, 0.78f, 0.92f)), y)) {
            photo(row)
            keep(kit, badges)
        }
    }
}

/** Forwards and screenshots all over the place gather into one tidy pile. */
private fun DrawScope.whatsApp(kit: Kit, p: Float) {
    val spots = listOf(
        Offset(58f, 58f) to -9f, Offset(158f, 48f) to 6f, Offset(246f, 72f) to -5f,
        Offset(62f, 196f) to 8f, Offset(160f, 214f) to -7f, Offset(246f, 214f) to 10f
    )
    val badges = part(p, 0.1f, 0.22f)
    spots.forEachIndexed { i, (from, turn) ->
        val t = part(p, 0.38f + i * 0.05f, 0.6f + i * 0.05f)
        at(mix(from, Offset(150f, 158f - i * 5f), t), mix(1f, 1.1f, t), mix(turn, (i - 5) * 2.5f, t)) {
            if (i % 2 == 0) forwarded(kit) else screenshot()
            tick(kit, badges * (1f - t))
        }
    }
    val done = part(p, 0.88f, 0.96f)
    if (done > 0f) at(Offset(200f, 218f), done) { round(kit.check, BrandTeal) }
}

/** Files in a cloud: the extra copies drop out into the trash, one of each stays. */
private fun DrawScope.cloud(kit: Kit, p: Float) {
    val bin = Offset(150f, 268f)
    icon(kit.cloud, Offset(150f, 108f), 290f, Color.White.copy(alpha = 0.28f))
    icon(kit.trash, bin, 52f)
    val badges = part(p, 0.1f, 0.22f)
    for (i in 0..1) {
        val gone = part(p, 0.4f + i * 0.14f, 0.64f + i * 0.14f)
        if (gone < 1f) at(mix(Offset(172f + i * 52f, 128f), bin, gone), 0.62f * (1f - gone)) {
            if (i == 0) photo(1) else document()
            tick(kit, badges)
        }
        at(Offset(mix(68f + i * 52f, 108f + i * 84f, part(p, 0.8f, 0.94f)), 128f), mix(0.62f, 0.82f, part(p, 0.8f, 0.94f))) {
            if (i == 0) photo(1) else document()
            keep(kit, badges)
        }
    }
}

/** A cleaned photo comes back with one tap on Undo. */
private fun DrawScope.control(kit: Kit, p: Float) {
    val bin = Offset(150f, 184f)
    val home = Offset(150f, 72f)
    val away = part(p, 0.08f, 0.26f)
    val back = part(p, 0.55f, 0.75f)
    val where = if (back > 0f) 1f - back else away
    icon(kit.trash, bin, 60f)
    if (where < 1f) at(mix(home, bin, where), 1.35f * (1f - where)) { photo(0) }

    val shown = part(p, 0.28f, 0.36f)
    if (shown > 0f) {
        val pressed = part(p, 0.46f, 0.5f) - part(p, 0.52f, 0.57f)
        at(Offset(150f, 262f), shown * (1f - pressed * 0.1f)) {
            drawRoundRect(Color(0xFF1B1B26), Offset(-112f, -23f), Size(224f, 46f), CornerRadius(14f))
            label(kit, "1 photo cleaned", Offset(-38f, 0f), 15f, Color.White)
            if (pressed > 0f) drawRoundRect(Color.White.copy(alpha = 0.25f * pressed), Offset(46f, -17f), Size(60f, 34f), CornerRadius(12f))
            label(kit, "Undo", Offset(76f, 0f), 16f, Color(0xFFBFC1FF))
        }
    }
    val safe = part(p, 0.8f, 0.9f)
    if (safe > 0f) at(Offset(206f, 122f), safe) { round(kit.lock, BrandTeal) }
}

// ---- What the slides are made of. Each is drawn around the middle of an 84 x 84 card. ----

private inline fun DrawScope.at(middle: Offset, scale: Float = 1f, turn: Float = 0f, crossinline draw: DrawScope.() -> Unit) {
    withTransform({
        translate(middle.x, middle.y)
        rotate(turn, Offset.Zero)
        scale(scale, scale, Offset.Zero)
    }) { draw() }
}

private fun DrawScope.card(w: Float, h: Float, border: Color = Color.White, inside: DrawScope.() -> Unit) {
    fun shape(w: Float, h: Float, r: Float) =
        Path().apply { addRoundRect(RoundRect(Rect(-w / 2, -h / 2, w / 2, h / 2), CornerRadius(r))) }
    drawPath(shape(w, h, 14f), border)
    clipPath(shape(w - 5f, h - 5f, 11.5f)) { inside() }
}

private fun DrawScope.photo(kind: Int) = card(CARD, CARD) { scene(kind) }

private fun DrawScope.scene(kind: Int) {
    val all = Offset(-50f, -50f)
    if (kind == 0) { // Sunset over the sea
        drawRect(Brush.verticalGradient(listOf(Color(0xFFFF8A5C), Color(0xFFFFD08A)), -42f, 16f), all, Size(100f, 100f))
        drawCircle(Color(0xFFFFF3C4), 15f, Offset(10f, 8f))
        drawRect(Color(0xFF2B6CB0), Offset(-50f, 14f), Size(100f, 40f))
        drawRect(Color(0xFFFFE3A8), Offset(-2f, 19f), Size(24f, 3f))
        drawRect(Color(0xFFFFE3A8), Offset(3f, 27f), Size(14f, 3f))
    } else { // Mountains
        drawRect(Brush.verticalGradient(listOf(Color(0xFF7CC4F5), Color(0xFFDDF2FF)), -42f, 20f), all, Size(100f, 100f))
        drawCircle(Color(0xFFFFE27A), 9f, Offset(22f, -22f))
        fun hill(color: Color, points: List<Offset>) = drawPath(Path().apply {
            points.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
            close()
        }, color)
        hill(Color(0xFF5B7C99), listOf(Offset(-50f, 26f), Offset(-14f, -18f), Offset(22f, 26f)))
        hill(Color.White, listOf(Offset(-23f, -7f), Offset(-14f, -18f), Offset(-5f, -7f)))
        hill(Color(0xFF3F8F6B), listOf(Offset(-20f, 30f), Offset(20f, -4f), Offset(60f, 30f)))
        drawRect(Color(0xFF6CC08B), Offset(-50f, 24f), Size(100f, 30f))
    }
}

/** A photo in a chat bubble, passed on again. */
private fun DrawScope.forwarded(kit: Kit) {
    drawRoundRect(Color(0xFFDCF8C6), Offset(-44f, -48f), Size(88f, 96f), CornerRadius(14f))
    label(kit, "Forwarded", Offset(-10f, -38f), 11f, Color(0xFF55705A))
    clipPath(Path().apply { addRoundRect(RoundRect(Rect(-38f, -29f, 38f, 42f), CornerRadius(9f))) }) { scene(0) }
}

private fun DrawScope.screenshot() = card(64f, 104f, Color(0xFF2A2A38)) {
    drawRect(Color.White, Offset(-40f, -60f), Size(80f, 120f))
    drawRect(Color(0xFFBFC1FF), Offset(-40f, -60f), Size(80f, 26f))
    for (i in 0..4) drawRoundRect(
        Color(0xFFD5D3E2), Offset(-22f, -24f + i * 13f), Size(if (i % 2 == 0) 44f else 30f, 6f), CornerRadius(3f)
    )
}

private fun DrawScope.document() = card(CARD * 0.84f, CARD) {
    drawRect(Color(0xFFF1F0FB), Offset(-50f, -50f), Size(100f, 100f))
    drawRoundRect(BrandIndigo, Offset(-24f, -28f), Size(26f, 8f), CornerRadius(4f))
    for (i in 0..3) drawRoundRect(
        Color(0xFFC3C0DA), Offset(-24f, -11f + i * 11f), Size(if (i == 3) 28f else 48f, 5f), CornerRadius(2.5f)
    )
}

/** The app's "clean this" checkbox. */
private fun DrawScope.tick(kit: Kit, shown: Float) {
    if (shown > 0f) at(Offset(30f, 30f), shown) {
        drawRoundRect(Color.White, Offset(-13f, -13f), Size(26f, 26f), CornerRadius(8f))
        drawRoundRect(BrandIndigo, Offset(-11f, -11f), Size(22f, 22f), CornerRadius(6f))
        icon(kit.check, Offset.Zero, 18f)
    }
}

/** The app's "Keep" badge. */
private fun DrawScope.keep(kit: Kit, shown: Float) {
    if (shown > 0f) at(Offset(0f, 36f), shown) {
        drawRoundRect(Color.White, Offset(-27f, -13f), Size(54f, 26f), CornerRadius(13f))
        drawRoundRect(BrandIndigo, Offset(-25f, -11f), Size(50f, 22f), CornerRadius(11f))
        label(kit, "Keep", Offset.Zero, 14f, Color.White)
    }
}

private fun DrawScope.round(painter: VectorPainter, color: Color) {
    drawCircle(Color.White, 27f, Offset.Zero)
    drawCircle(color, 23f, Offset.Zero)
    icon(painter, Offset.Zero, 28f)
}

private fun DrawScope.icon(painter: VectorPainter, middle: Offset, size: Float, color: Color = Color.White) {
    // Android keeps an icon as a bitmap of the size it is asked for: ask for a large one, or the stage's scale blurs it.
    withTransform({
        translate(middle.x - size / 2, middle.y - size / 2)
        scale(1 / SHARP, 1 / SHARP, Offset.Zero)
    }) {
        with(painter) { draw(Size(size * SHARP, size * SHARP), colorFilter = ColorFilter.tint(color)) }
    }
}

/** Part of the drawing, so it grows with the picture and not with the font size; the slide's own text says it all too. */
private fun DrawScope.label(kit: Kit, text: String, middle: Offset, size: Float, color: Color) {
    val laid = kit.text.measure(
        text, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.SemiBold), density = Density(1f, 1f), softWrap = false
    )
    drawText(laid, topLeft = Offset(middle.x - laid.size.width / 2f, middle.y - laid.size.height / 2f))
}
