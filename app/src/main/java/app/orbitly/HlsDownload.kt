package app.orbitly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Öffnet eine Adresse zum Lesen (austauschbar für Tests). */
fun interface HlsSource {
    @Throws(IOException::class)
    fun open(url: String): InputStream
}

/** Fehler mit bereits verständlichem Text (wird unverändert angezeigt). */
internal class HlsMessageException(message: String) : IOException(message)

/** HTTP-Quelle mit den Angaben aus [DownloadSpec]. */
internal class HttpHlsSource(private val spec: DownloadSpec) : HlsSource {
    private fun header(v: String?): String? = v?.takeIf { it.isNotBlank() && '\r' !in it && '\n' !in it }

    override fun open(url: String): InputStream {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        header(spec.userAgent)?.let { conn.setRequestProperty("User-Agent", it) }
        header(spec.cookie)?.let { conn.setRequestProperty("Cookie", it) }
        header(spec.referer)?.let { conn.setRequestProperty("Referer", it) }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw HlsMessageException(BrowserTexts.httpFailure(code))
        }
        return object : java.io.FilterInputStream(conn.inputStream) {
            override fun close() {
                try { super.close() } finally { conn.disconnect() }
            }
        }
    }
}

/**
 * HLS-Download als [JobWork] (Art [JobKind.DOWNLOAD]): lädt die Segmente nacheinander und hängt sie in eine
 * .part-Datei (.ts, bei fMP4 .mp4). Nur unverschlüsselte VOD-Streams. Bei Master-Playlists gilt die höchste Bandbreite.
 * Payload: Pfad der fertigen Datei. Es wird nichts umkodiert.
 */
object HlsJobs {
    fun title(spec: DownloadSpec): String = "Stream: " + DownloadJobs.safeName(spec.fileName)

    fun download(spec: DownloadSpec): JobWork = { ctx ->
        withContext(Dispatchers.IO) { execute(spec, ctx, HttpHlsSource(spec)) }
    }

    private fun readText(src: HlsSource, url: String): String =
        src.open(url).use { ins ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > 5 * 1024 * 1024) throw HlsMessageException("Dieser Stream ist zu umfangreich und kann nicht heruntergeladen werden.")
            }
            out.toString("UTF-8")
        }

    internal fun execute(spec: DownloadSpec, ctx: JobContext, src: HlsSource): JobOutcome {
        DownloadJobs.validate(spec.url)?.let { return JobOutcome.failed(it) }
        val dir = spec.destDir
        if (!dir.isDirectory && !dir.mkdirs()) return JobOutcome.failed("Der Ordner „${dir.name}“ konnte nicht angelegt werden. Wähle einen anderen Download-Ordner.")
        var tmp: File? = null
        try {
            var url = spec.url.trim()
            var parsed = HlsPlaylist.parse(readText(src, url), url)
            if (parsed is HlsParsed.Master) {
                val v = HlsPlaylist.best(parsed.variants) ?: return JobOutcome.failed(HlsPlaylist.MSG_INVALID)
                if (DownloadJobs.validate(v.url) != null) return JobOutcome.failed(HlsPlaylist.MSG_INVALID)
                url = v.url
                parsed = HlsPlaylist.parse(readText(src, url), url)
            }
            val media = parsed as? HlsParsed.Media ?: return JobOutcome.failed(HlsPlaylist.MSG_INVALID)
            media.encryptedMethod?.let { return JobOutcome.failed(HlsPlaylist.MSG_ENCRYPTED.format(it)) }
            if (!media.ended) return JobOutcome.failed(HlsPlaylist.MSG_LIVE)
            if (media.segments.any { it.hasByteRange }) return JobOutcome.failed(HlsPlaylist.MSG_BYTERANGE)
            if (media.segments.size > HlsPlaylist.MAX_SEGMENTS) return JobOutcome.failed("Dieser Stream ist zu lang und kann nicht heruntergeladen werden.")
            val parts = listOfNotNull(media.initUrl) + media.segments.map { it.url }
            if (parts.any { DownloadJobs.validate(it) != null }) return JobOutcome.failed("Dieser Stream kann nicht heruntergeladen werden.")

            val base = DownloadJobs.safeName(HlsPlaylist.outputName(spec.fileName, media.initUrl != null))
            val name = FileNaming.unique(base) { File(dir, it).exists() || File(dir, "$it.part").exists() }
            val target = File(dir, name)
            val part = File(dir, "$name.part")
            tmp = part
            var bytes = 0L
            part.outputStream().buffered(64 * 1024).use { out ->
                parts.forEachIndexed { i, u ->
                    ctx.throwIfCancelled()
                    bytes += copyWithRetry(src, u, out, ctx)
                    ctx.bytes(bytes, 0L, name, i + 1, parts.size)
                }
            }
            if (!part.renameTo(target)) return JobOutcome.failed("Die Datei „$name“ konnte nicht gespeichert werden.")
            tmp = null
            return JobOutcome("Heruntergeladen: $name (${ProgressFormat.bytes(bytes)})", payload = target.absolutePath)
        } catch (e: IOException) {
            return JobOutcome.failed((e as? HlsMessageException)?.message ?: BrowserTexts.downloadFailure(e))
        } finally {
            tmp?.takeIf { it.exists() }?.delete()
        }
    }

    /** Ein Segment kopieren; bei Fehler bis zu 2 weitere Versuche (das Segment wird dann neu angehängt). */
    private fun copyWithRetry(src: HlsSource, url: String, out: java.io.OutputStream, ctx: JobContext): Long {
        var last: IOException? = null
        repeat(3) {
            ctx.throwIfCancelled()
            try {
                val buf = java.io.ByteArrayOutputStream()
                src.open(url).use { ins -> ins.copyTo(buf) }
                buf.writeTo(out)
                return buf.size().toLong()
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("Segment fehlt")
    }
}
