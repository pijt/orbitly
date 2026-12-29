package app.orbitly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Was heruntergeladen werden soll. [fileName] wird bereinigt und bei Namensgleichheit nummeriert. */
data class DownloadSpec(
    val url: String,
    val destDir: File,
    val fileName: String,
    val userAgent: String? = null,
    val cookie: String? = null,
    val referer: String? = null,
)

/**
 * Download als [JobWork] (Art [JobKind.DOWNLOAD]): streamt in eine .part-Datei neben dem Ziel, meldet Bytes,
 * Tempo und Restzeit, bricht auf Wunsch ab und räumt die .part-Datei auf. Payload: Pfad der fertigen Datei.
 * Nur http/https. Kein Fortsetzen abgebrochener Downloads. Ersetzt nicht den DownloadManager-Weg von [Downloader].
 */
object DownloadJobs {
    fun title(spec: DownloadSpec): String = "Download: " + safeName(spec.fileName)

    fun download(spec: DownloadSpec): JobWork = { ctx -> withContext(Dispatchers.IO) { execute(spec, ctx) } }

    /** Fehlertext, wenn die Adresse nicht erlaubt ist, sonst null. */
    internal fun validate(url: String): String? {
        val u = try { URL(url.trim()) } catch (e: Exception) { return "Ungültige Adresse" }
        return if (u.protocol == "http" || u.protocol == "https") null else "Nur http und https werden unterstützt"
    }

    /** Dateiname ohne Pfadanteile und Steuerzeichen; leer -> "download". */
    internal fun safeName(raw: String): String {
        val n = raw.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.code >= 32 && it != ':' && it != '*' && it != '?' && it != '"' && it != '<' && it != '>' && it != '|' }
            .trim().trim('.')
        return n.ifEmpty { "download" }
    }

    /**
     * Belegt sofort einen freien Namen (.part-Datei), damit zwei gleichzeitige Downloads nie in dieselbe Datei schreiben.
     * Vorhandene .part-Dateien bleiben unberührt.
     */
    internal fun reserve(dir: File, base: String): Pair<String, File> {
        while (true) {
            val name = FileNaming.unique(base) { lexists(File(dir, it)) || lexists(File(dir, "$it.part")) }
            val part = File(dir, "$name.part")
            if (part.createNewFile()) return name to part
        }
    }

    /** Gibt der fertigen .part-Datei ihren Namen; ist er inzwischen belegt, wird nummeriert. null bei Fehler. */
    internal fun finish(dir: File, name: String, part: File): File? {
        val target = File(dir, FileNaming.unique(name) { lexists(File(dir, it)) })
        return if (part.renameTo(target)) target else null
    }

    private fun header(value: String?): String? = value?.takeIf { it.isNotBlank() && '\r' !in it && '\n' !in it }

    private fun execute(spec: DownloadSpec, ctx: JobContext): JobOutcome {
        validate(spec.url)?.let { return JobOutcome.failed(it) }
        val dir = spec.destDir
        if (!dir.isDirectory && !dir.mkdirs()) return JobOutcome.failed("Der Zielordner „${dir.name}“ konnte nicht angelegt werden. Bitte einen anderen Ordner wählen.")
        var part: File? = null
        var conn: HttpURLConnection? = null
        try {
            val (name, tmp) = reserve(dir, safeName(spec.fileName))
            part = tmp
            conn = (URL(spec.url.trim()).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                header(spec.userAgent)?.let { setRequestProperty("User-Agent", it) }
                header(spec.cookie)?.let { setRequestProperty("Cookie", it) }
                header(spec.referer)?.let { setRequestProperty("Referer", it) }
            }
            ctx.items(0, 0, name)
            val code = conn.responseCode
            if (code !in 200..299) return JobOutcome.failed(JobErrorText.http(code))
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            var done = 0L
            conn.inputStream.use { ins ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ctx.throwIfCancelled()
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        ctx.bytes(done, total, name)
                    }
                }
            }
            if (total > 0 && done != total) return JobOutcome.failed("Download unvollständig (${ProgressFormat.bytes(done)} von ${ProgressFormat.bytes(total)}). Bitte noch einmal versuchen.")
            val target = finish(dir, name, tmp) ?: return JobOutcome.failed("„$name“ konnte nicht gespeichert werden. Bitte den Zielordner prüfen.")
            part = null
            return JobOutcome("Heruntergeladen: ${target.name} (${ProgressFormat.bytes(done)})", payload = target.absolutePath)
        } catch (e: IOException) {
            return JobOutcome.failed("Download fehlgeschlagen. ${JobErrorText.describe(e)}")
        } finally {
            conn?.disconnect()
            part?.delete()
        }
    }
}

/** Merkt die Angaben laufender und beendeter Job-Downloads (nur im Speicher), damit „Wiederholen“ möglich ist. */
object DownloadRegistry {
    private val specs = java.util.concurrent.ConcurrentHashMap<Long, DownloadSpec>()

    fun put(id: Long, spec: DownloadSpec) { specs[id] = spec }
    fun get(id: Long): DownloadSpec? = specs[id]
    fun remove(id: Long) { specs.remove(id) }

    /** Entfernt Einträge, deren Job nicht mehr in [liveIds] vorkommt (Liste wurde bereinigt). */
    fun retainOnly(liveIds: Set<Long>) {
        specs.keys.filter { it !in liveIds }.forEach { specs.remove(it) }
    }
}
