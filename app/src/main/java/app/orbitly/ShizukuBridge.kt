package app.orbitly

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.content.ComponentName
import rikka.shizuku.Shizuku

/**
 * Führt Shell-Befehle über Shizuku aus (Rechte wie die ADB-Shell, kein Root nötig).
 * Shizuku muss laufen und der App muss der Zugriff erlaubt sein.
 */
object ShizukuBridge {

    private const val REQUEST_CODE = 1001

    fun isAvailable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    /** Beendet eine App. Gibt eine kurze Meldung für den Nutzer zurück. */
    fun closeApp(context: Context, pkg: String): String {
        if (pkg in protectedPackages(context)) return "Diese App wird nicht beendet"
        val (code, output) = run(arrayOf("am", "force-stop", pkg))
        return if (code == 0) "App beendet" else "Beenden fehlgeschlagen: " + output.take(80)
    }

    /** Beendet alle selbst installierten Apps außer den geschützten und [keep]. */
    fun closeOthers(context: Context, keep: String?): String {
        val protected = protectedPackages(context)
        val (code, output) = run(arrayOf("pm", "list", "packages", "-3"))
        if (code != 0) return "Liste der Apps nicht lesbar: " + output.take(80)
        val targets = output.lines()
            .map { it.trim().removePrefix("package:") }
            .filter { it.isNotEmpty() && it != keep && it !in protected }
        if (targets.isEmpty()) return "Keine anderen Apps gefunden"
        val script = targets.joinToString("; ") { "am force-stop $it" }
        val (result, message) = run(arrayOf("sh", "-c", script))
        return if (result == 0) "${targets.size} Apps beendet" else "Beenden fehlgeschlagen: " + message.take(80)
    }

    /** Eigene App, Shizuku, Startbildschirm, Tastatur und Systemoberfläche werden nie beendet. */
    private fun protectedPackages(context: Context): Set<String> {
        val result = mutableSetOf(context.packageName, "android", "com.android.systemui")

        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
            .forEach { result.add(it.activityInfo.packageName) }

        val ime = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        ComponentName.unflattenFromString(ime ?: "")?.packageName?.let { result.add(it) }

        result.add("moe.shizuku.privileged.api")
        return result
    }

    private val newProcess by lazy {
        // Shizuku.newProcess ist in neueren Versionen nicht mehr öffentlich, aber noch vorhanden.
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    /** Startet einen Prozess für binäre Datenströme; der Aufrufer beendet ihn. Wirft bei fehlendem Shizuku. */
    internal fun startProcess(command: Array<String>): Process = try {
        newProcess.invoke(null, command, null, null) as Process
    } catch (t: Throwable) {
        throw java.io.IOException("Shizuku ist nicht erreichbar", t)
    }

    /** Führt einen Befehl aus (blockierend, nicht auf dem Hauptthread). Gibt Exit-Code und Ausgabe zurück. */
    fun exec(command: Array<String>): Pair<Int, String> = run(command, EXEC_TIMEOUT_MS)

    /** Wie [exec], mit eigener Zeitgrenze in Millisekunden. */
    fun exec(command: Array<String>, timeoutMs: Long): Pair<Int, String> = run(command, timeoutMs)

    private const val EXEC_TIMEOUT_MS = 30 * 60_000L
    private const val SHORT_TIMEOUT_MS = 60_000L

    /** Läuft blockierend und gehört nicht auf den Hauptthread. Gibt Exit-Code und Ausgabe zurück. */
    private fun run(command: Array<String>, timeoutMs: Long = SHORT_TIMEOUT_MS): Pair<Int, String> {
        return try {
            val process = newProcess.invoke(null, command, null, null) as Process
            collect(process, timeoutMs)
        } catch (t: Throwable) {
            Pair(-1, t.message ?: "Unbekannter Fehler")
        }
    }

    /**
     * Liest stdout und stderr parallel (kein Deadlock bei vollem Puffer) und wartet höchstens [timeoutMs].
     * Bei Zeitüberschreitung wird der Prozess beendet: Ergebnis (-2, Hinweis).
     * Exit 0: stdout. Sonst: stderr gefolgt von stdout.
     */
    internal fun collect(process: Process, timeoutMs: Long): Pair<Int, String> {
        val out = StringBuffer()
        val err = StringBuffer()
        val tOut = Thread { runCatching { out.append(process.inputStream.bufferedReader().readText()) } }
        val tErr = Thread { runCatching { err.append(process.errorStream.bufferedReader().readText()) } }
        tOut.isDaemon = true; tErr.isDaemon = true
        tOut.start(); tErr.start()
        var code = -1
        val waiter = Thread { runCatching { code = process.waitFor() } }
        waiter.isDaemon = true
        waiter.start()
        waiter.join(timeoutMs)
        if (waiter.isAlive) {
            runCatching { process.destroy() }
            return Pair(-2, "Zeitüberschreitung")
        }
        tOut.join(2000); tErr.join(2000)
        val text = if (code == 0) out.toString() else (err.toString() + out.toString()).trim()
        return Pair(code, text)
    }
}
