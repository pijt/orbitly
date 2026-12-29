package app.orbitly

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Zwischenspeicher für Netzwerkdateien, die im Dateimanager angetippt wurden (ohne Android, getestet in FileNetOpenTest).
 * Aufbau: `<root>/<Schlüssel>/<Dateiname>`; laufende Downloads liegen als `laden-…` direkt in [File] root.
 */
object FileNetOpenCache {
    /** Ab dieser Größe wird vor dem Laden gefragt. */
    const val ASK_BYTES = 50L * 1024 * 1024
    const val MAX_BYTES = 500L * 1024 * 1024
    const val MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000
    const val DIR = "netopen"
    const val DIR_PRIVATE = "netopen_priv"
    private const val TMP_PREFIX = "laden-"
    private const val TMP_STALE_MS = 60L * 60 * 1000
    private const val MAX_NAME_BYTES = 180

    /** Der Server nennt erst beim Laden eine Größe über [ASK_BYTES]; die Teildatei ist dann schon wieder weg. */
    class TooBigUnasked(val size: Long) : IOException("Größe unbestätigt")

    fun needsQuestion(size: Long): Boolean = size >= ASK_BYTES

    /** Name ohne Pfadtrenner und Steuerzeichen, gekürzt; die Endung bleibt (sie bestimmt, womit geöffnet wird). */
    fun safeName(name: String): String {
        val clean = name.map { if (it == '/' || it == '\\' || it.code < 32) '_' else it }.joinToString("").trim()
        if (clean.isEmpty() || clean.all { it == '.' }) return "Datei"
        if (clean.toByteArray().size <= MAX_NAME_BYTES) return clean
        val ext = clean.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 10 }?.let { ".$it" }.orEmpty()
        var base = clean.removeSuffix(ext)
        while (base.isNotEmpty() && (base + ext).toByteArray().size > MAX_NAME_BYTES) {
            base = base.dropLast(if (base.length > 1 && base.last().isLowSurrogate()) 2 else 1)
        }
        return base + ext
    }

    /** Ändert sich Server, Benutzer, Pfad, Größe oder Datum, ist es ein anderer Eintrag. */
    private fun entryDir(root: File, c: NetConnection, item: FileItem): File {
        val raw = listOf(c.id, c.type.name, c.host, c.port, c.user, item.path, item.size, item.modified).joinToString("\n")
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return File(root, hash.take(16).joinToString("") { "%02x".format(it) })
    }

    /** Schon geladene Kopie. Ohne Größe und Datum vom Server lässt sich nicht sagen, ob sie noch aktuell ist: dann null. */
    fun cached(root: File, c: NetConnection, item: FileItem, now: Long): File? {
        if (item.size <= 0L || item.modified <= 0L) return null
        val f = File(entryDir(root, c, item), safeName(item.name))
        if (!f.isFile || f.length() != item.size) return null
        f.setLastModified(now)
        return f
    }

    /**
     * Lädt über [download] in eine Teildatei und benennt erst die vollständige Datei um. Bei Fehler oder Abbruch bleibt nichts liegen.
     * Die Kopie ist schreibgeschützt: Änderungen kämen nie auf dem Server an und wären mit dem Aufräumen verloren.
     */
    fun fetch(root: File, c: NetConnection, item: FileItem, now: Long, download: (File) -> Result<Unit>): File {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Zwischenspeicher nicht anlegbar")
        // Eigener Name je Versuch: ein abgebrochener Download, der noch ausläuft, stört den nächsten nicht
        val tmp = File(root, TMP_PREFIX + System.nanoTime())
        try {
            download(tmp).getOrThrow()
            val dir = entryDir(root, c, item)
            val target = File(dir, safeName(item.name))
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Zwischenspeicher nicht anlegbar")
            if (target.exists() && !target.delete()) throw IOException("Zieldatei nicht ersetzbar")
            if (!tmp.renameTo(target)) throw IOException("Zieldatei nicht anlegbar")
            target.setLastModified(now)
            target.setReadOnly()
            return target
        } finally {
            tmp.delete()
            File(root, tmp.name + ".part").delete()
        }
    }

    /**
     * Räumt auf: alte Einträge, liegen gebliebene Teildateien und, solange mit [incoming] mehr als [maxBytes]
     * zusammenkämen, die am längsten nicht geöffneten. Der zuletzt geöffnete bleibt (er kann noch angezeigt werden).
     */
    fun prune(root: File, incoming: Long, now: Long, maxBytes: Long = MAX_BYTES) {
        val all = root.listFiles() ?: return
        all.filter { it.name.startsWith(TMP_PREFIX) && now - it.lastModified() > TMP_STALE_MS }.forEach { it.delete() }
        val entries = all.filter { it.isDirectory }.map { dir ->
            val files = dir.listFiles().orEmpty()
            Triple(dir, files.maxOfOrNull { it.lastModified() } ?: 0L, files.sumOf { it.length() })
        }.sortedByDescending { it.second }
        var total = incoming.coerceAtLeast(0L)
        entries.forEachIndexed { i, (dir, used, size) ->
            total += size
            if (now - used > MAX_AGE_MS || (i > 0 && total > maxBytes)) {
                dir.deleteRecursively()
                total -= size
            }
        }
    }
}
