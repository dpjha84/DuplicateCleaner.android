package com.dpjha.cloneout.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.dpjha.cloneout.R
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.telemetry.Telemetry
import java.io.File

const val PLAY_URL = "https://play.google.com/store/apps/details?id=com.dpjha.cloneout"

/**
 * Shares a square "I freed X on my phone" picture plus a Play link, through the system share sheet
 * (WhatsApp, Instagram…). The picture is drawn on the device; nothing else is sent anywhere.
 */
fun shareFreed(context: Context, bytes: Long) {
    Telemetry.event("share_tap", "mb" to (bytes shr 20))
    val size = formatSize(bytes)
    val text = "I freed $size on my device with Cloneout. Try it: $PLAY_URL"
    val intent = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, text)
    try {
        val file = File(context.cacheDir, "share/cloneout-freed.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { drawCard(context, size).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        intent.type = "image/png"
        intent.putExtra(Intent.EXTRA_STREAM, uri)
        intent.clipData = ClipData.newRawUri(null, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (e: Exception) {
        // No picture: share the text alone.
        Telemetry.error("share_card", e)
        intent.type = "text/plain"
    }
    context.startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 1080 × 1080, the app's indigo-to-violet gradient, the icon, the number, a short line. */
private fun drawCard(context: Context, size: String): Bitmap {
    val w = 1080
    val bmp = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawRect(0f, 0f, w.toFloat(), w.toFloat(), Paint().apply {
        shader = LinearGradient(0f, 0f, w.toFloat(), w.toFloat(), 0xFF4F46E5.toInt(), 0xFF7C3AED.toInt(), Shader.TileMode.CLAMP)
    })

    // App icon, drawn from the launcher icon's layers inside a rounded square.
    val pad = 96f
    val icon = 168
    c.save()
    c.clipPath(Path().apply { addRoundRect(RectF(pad, pad, pad + icon, pad + icon), icon * 0.28f, icon * 0.28f, Path.Direction.CW) })
    ContextCompat.getDrawable(context, R.drawable.ic_launcher_background)?.apply {
        setBounds(pad.toInt(), pad.toInt(), pad.toInt() + icon, pad.toInt() + icon); draw(c)
    }
    ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.apply {
        val grow = icon / 4
        setBounds(pad.toInt() - grow, pad.toInt() - grow, pad.toInt() + icon + grow, pad.toInt() + icon + grow); draw(c)
    }
    c.restore()

    val white = 0xFFFFFFFF.toInt()
    val soft = 0xD9FFFFFF.toInt()
    val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    c.drawText("Cloneout", pad + icon + 36f, pad + icon / 2f + 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = white; textSize = 60f; typeface = bold
    })

    val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white; textSize = 200f; typeface = bold }
    // Long numbers ("1023.5 MB") shrink to fit.
    while (big.measureText(size) > w - 2 * pad && big.textSize > 80f) big.textSize -= 8f
    c.drawText(size, pad, 600f, big)
    c.drawText("freed on my device", pad, 700f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white; textSize = 64f })

    val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = soft; textSize = 42f }
    val line = "Duplicate photos, WhatsApp junk and old screenshots, cleaned on the device. Nothing uploaded."
    val layout = StaticLayout.Builder
        .obtain(line, 0, line.length, body, (w - 2 * pad).toInt())
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .build()
    c.save()
    c.translate(pad, 770f)
    layout.draw(c)
    c.restore()

    c.drawText("Get it on Google Play", pad, w - pad, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = white; textSize = 40f; typeface = bold
    })
    return bmp
}
