package com.dpjha.cloneout.ui

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/** Writes a small real H.264 MP4 (moving gradient) with the device's encoder, for preview tests. */
object TestVideo {
    fun write(out: File, seconds: Int = 2, w: Int = 160, h: Int = 128, fps: Int = 15) {
        val frames = seconds * fps
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 250_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        out.parentFile?.mkdirs()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        val info = MediaCodec.BufferInfo()
        var frame = 0
        var inputDone = false
        var outputDone = false
        val deadline = System.currentTimeMillis() + 30_000
        while (!outputDone && System.currentTimeMillis() < deadline) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val pts = frame * 1_000_000L / fps
                    if (frame == frames) {
                        codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        fill(codec.getInputImage(i)!!, frame)
                        codec.queueInputBuffer(i, 0, w * h * 3 / 2, pts, 0)
                        frame++
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
                muxing = true
            } else if (o >= 0) {
                val buf = codec.getOutputBuffer(o)!!
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                if (info.size > 0 && muxing) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    muxer.writeSampleData(track, buf, info)
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        codec.stop()
        codec.release()
        if (muxing) muxer.stop()
        muxer.release()
        check(outputDone) { "Encoder did not finish" }
    }

    private fun fill(img: Image, frame: Int) {
        img.planes.forEachIndexed { p, plane ->
            val buf = plane.buffer
            val pw = if (p == 0) img.width else img.width / 2
            val ph = if (p == 0) img.height else img.height / 2
            for (y in 0 until ph) for (x in 0 until pw) {
                val v = if (p == 0) (x * 2 + y + frame * 6) and 0xFF else 128
                buf.put(y * plane.rowStride + x * plane.pixelStride, v.toByte())
            }
        }
    }
}
