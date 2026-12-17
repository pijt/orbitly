package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** Erzeugt kleine Testdateien, damit kein Binärmaterial im Repository liegen muss. */
object MediaFixtures {
    private fun uri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun pdf(context: Context, pages: Int = 2): Uri {
        val file = File(context.cacheDir, "test.pdf")
        val doc = PdfDocument()
        repeat(pages) { i ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawText("Seite ${i + 1}", 100f, 100f, Paint().apply { textSize = 32f })
            doc.finishPage(page)
        }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return uri(context, file)
    }

    fun png(context: Context): Uri {
        val file = File(context.cacheDir, "test.png")
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLUE)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return uri(context, file)
    }

    /** Eine Sekunde 440-Hz-Ton als WAV. */
    fun wav(context: Context): Uri {
        val file = File(context.cacheDir, "tone.wav")
        val rate = 8000
        val samples = rate
        val data = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) data.putShort((sin(2 * PI * 440 * i / rate) * 12000).toInt().toShort())
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + samples * 2)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(rate)
            putInt(rate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(samples * 2)
        }
        file.outputStream().use {
            it.write(header.array())
            it.write(data.array())
        }
        return uri(context, file)
    }

    /**
     * Zwei Sekunden Mini-Video (H.264, 176x144, 10 Bilder/s) als MP4, mit dem Encoder des Geräts erzeugt.
     * Gibt null zurück, wenn der Encoder fehlt oder scheitert; Tests sollen dann überspringen (assume).
     */
    fun mp4(context: Context): Uri? = runCatching {
        val file = File(context.cacheDir, "mini.mp4")
        file.delete()
        val w = 176
        val h = 144
        val fps = 10
        val frames = 20
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        try {
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            val info = MediaCodec.BufferInfo()
            var track = -1
            var frame = 0
            var inputDone = false
            var outputDone = false
            val deadline = System.currentTimeMillis() + 20_000
            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val i = enc.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val pts = frame * 1_000_000L / fps
                        if (frame >= frames) {
                            enc.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val img = enc.getInputImage(i) ?: error("kein Eingabebild")
                            fillImage(img, frame)
                            enc.queueInputBuffer(i, 0, w * h * 3 / 2, pts, 0)
                            frame++
                        }
                    }
                }
                val o = enc.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(enc.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    o >= 0 -> {
                        val buf = enc.getOutputBuffer(o)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (buf != null && info.size > 0 && muxerStarted) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        enc.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (!outputDone || !muxerStarted) error("Encoder wurde nicht fertig")
        } finally {
            runCatching { enc.stop() }
            runCatching { enc.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        uri(context, file)
    }.getOrNull()

    private fun fillImage(img: Image, frame: Int) {
        val w = img.width
        val h = img.height
        for ((pi, plane) in img.planes.withIndex()) {
            val buf = plane.buffer
            val rs = plane.rowStride
            val ps = plane.pixelStride
            val pw = if (pi == 0) w else w / 2
            val ph = if (pi == 0) h else h / 2
            for (r in 0 until ph) for (c in 0 until pw) {
                val v = when (pi) {
                    0 -> (c * 2 + r + frame * 8) % 200 + 30
                    1 -> 96 + frame
                    else -> 160 - frame
                }
                buf.put(r * rs + c * ps, v.toByte())
            }
        }
    }

    /** Datei mit .mp4-Endung, aber Zufallsbytes: der Player muss einen Fehler melden, nicht abstürzen. */
    fun brokenMp4(context: Context): Uri {
        val file = File(context.cacheDir, "kaputt.mp4")
        file.writeBytes(ByteArray(2048) { (it * 31 + 7).toByte() })
        return uri(context, file)
    }
}
