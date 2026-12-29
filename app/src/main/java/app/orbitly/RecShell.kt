package app.orbitly

import java.io.IOException
import java.io.OutputStream

/** Lesender Zugriff über Shizuku, auch ohne Root (Rechte der ADB-Shell). */
object RecShell {
    fun available(): Boolean = ShizukuBridge.isAvailable()

    fun hasPermission(): Boolean = ShizukuBridge.hasPermission()

    fun requestPermission() = ShizukuBridge.requestPermission()

    /**
     * Kopiert die Datei [path] Byte für Byte nach [out] und gibt die Anzahl der Bytes zurück. Blockiert.
     * Nach einem Abbruch kommt die bis dahin kopierte Anzahl zurück; wer abbricht, verwirft die Teildatei.
     * [isCancelled] wird auch von einem zweiten Thread gefragt. [out] bleibt offen.
     */
    fun copyTo(path: String, out: OutputStream, isCancelled: () -> Boolean): Long {
        if (!RecShellCopy.isAllowedPath(path)) throw IOException("Diese Datei kann nicht gelesen werden.")
        if (isCancelled()) return 0
        if (!hasPermission()) throw IOException("Shizuku läuft nicht oder ist für die App nicht erlaubt.")
        return RecShellCopy.copy(ShizukuBridge.startProcess(arrayOf("cat", "--", path)), out, isCancelled)
    }
}

/** Kopierteil ohne Android, mit gewöhnlichen Prozessen prüfbar. */
internal object RecShellCopy {
    private const val STALL_MS = 30_000L
    private const val POLL_MS = 100L

    /** Nur vollständige Pfade; keine Geräte- und Kerneldateien, die nie enden oder Nebenwirkungen haben. */
    fun isAllowedPath(path: String): Boolean {
        if (!path.startsWith("/") || '\u0000' in path) return false
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        return parts.isNotEmpty() && ".." !in parts && parts[0] !in setOf("dev", "proc", "sys")
    }

    /** Beendet [process] in jedem Fall. [stallMs] begrenzt das Warten auf neue Daten, nicht die Gesamtdauer. */
    fun copy(process: Process, out: OutputStream, isCancelled: () -> Boolean, stallMs: Long = STALL_MS): Long {
        val lock = Object()
        var waitingSince = System.nanoTime()
        var waiting = true
        var finished = false
        var stalled = false
        val drain = Thread { runCatching { process.errorStream.use { s -> while (s.read() >= 0) Unit } } }
        val guard = Thread {
            while (true) {
                val stop = synchronized(lock) {
                    if (!finished) lock.wait(POLL_MS)
                    if (finished) return@Thread
                    stalled = waiting && System.nanoTime() - waitingSince > stallMs * 1_000_000
                    stalled
                }
                // Beendet ein hängendes Lesen: Der Prozess endet, der Datenstrom schließt.
                if (stop || runCatching(isCancelled).getOrDefault(true)) {
                    runCatching { process.destroy() }
                    runCatching { process.inputStream.close() }
                    return@Thread
                }
            }
        }
        for (t in listOf(drain, guard)) { t.isDaemon = true; t.start() }

        fun checkStall() {
            if (synchronized(lock) { stalled }) throw IOException("Die Datei antwortet nicht. Bitte noch einmal versuchen.")
        }

        var copied = 0L
        try {
            val input = process.inputStream
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) return copied
                synchronized(lock) { waiting = true; waitingSince = System.nanoTime() }
                val n = try {
                    input.read(buffer)
                } catch (e: IOException) {
                    if (isCancelled()) return copied
                    checkStall()
                    throw e
                } finally {
                    synchronized(lock) { waiting = false }
                }
                if (n < 0) break
                out.write(buffer, 0, n)
                copied += n
            }
            if (isCancelled()) return copied
            checkStall()
            // Ende der Daten heißt noch nicht Erfolg: Erst der Exit-Code zeigt, ob die Datei ganz gelesen wurde.
            var code = -1
            val exit = Thread { runCatching { code = process.waitFor() } }
            exit.isDaemon = true
            exit.start()
            exit.join(5_000)
            if (exit.isAlive || code != 0) throw IOException("Die Datei ließ sich über Shizuku nicht vollständig lesen.")
            return copied
        } finally {
            synchronized(lock) { finished = true; lock.notifyAll() }
            runCatching { process.destroy() }
            runCatching { process.inputStream.close() }
        }
    }
}
