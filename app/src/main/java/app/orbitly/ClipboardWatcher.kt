package app.orbitly

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ClipResult { STORED, SKIPPED, DENIED }

/** Eine „Denying clipboard access“-Zeile aus dem System-Log. [stamp] ist „MM-TT HH:mm:ss.SSS“. */
data class ClipDenial(val stamp: String, val pkg: String)

/** Reine Logik zum Lesen der logcat-Zeilen (ohne Android-Abhängigkeit, getestet). */
object ClipboardLogParser {
    private val line = Regex(
        """^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+(?:\d+\s+){2,3}[VDIWEF]\s+ClipboardService\s*:\s*Denying clipboard access to (\S+?),?\s""",
    )

    fun parseLine(raw: String): ClipDenial? {
        val m = line.find(raw.trim() + " ") ?: return null
        return ClipDenial(m.groupValues[1], m.groupValues[2])
    }

    /**
     * Ist [stamp] strikt neuer als [last]? Die Stempel haben kein Jahr: Text-Vergleich, außer beim
     * Jahreswechsel (letzter Stempel im Dezember, neuer im Januar).
     */
    fun isNewer(stamp: String, last: String?): Boolean {
        if (last == null) return true
        if (stamp > last) return true
        return last.startsWith("12-") && stamp.startsWith("01-")
    }

    /** Nur Zeilen, die neuer sind als [lastStamp] (null = alle). Reihenfolge bleibt erhalten. */
    fun newDenials(output: String, lastStamp: String?): List<ClipDenial> =
        output.lineSequence().mapNotNull { parseLine(it) }
            .filter { isNewer(it.stamp, lastStamp) }
            .toList()

    /**
     * Liest einen laufenden logcat-Strom Zeile für Zeile bis zum Ende oder bis [stopped] wahr ist.
     * Jede Sperr-Zeile, die neuer ist als der zuletzt gemeldete Stempel (und als [since]), geht an [onDenial].
     * Gibt den letzten gemeldeten Stempel zurück (für den Wiederaufbau des Stroms).
     */
    fun consume(
        reader: java.io.BufferedReader,
        since: String?,
        stopped: () -> Boolean,
        onDenial: (ClipDenial) -> Unit,
    ): String? {
        var last = since
        while (!stopped()) {
            val raw = reader.readLine() ?: break
            val d = parseLine(raw) ?: continue
            if (!isNewer(d.stamp, last)) continue
            last = d.stamp
            onDenial(d)
        }
        return last
    }
}

/**
 * Zeichnet Änderungen der Zwischenablage auf.
 *
 * Ab Android 10 darf eine App im Hintergrund die Zwischenablage nicht mehr lesen. Der Rückruf bei einer
 * Änderung kommt trotzdem. Deshalb wird dann zuerst ein winziges Fenster eingeblendet, das den Fokus
 * bekommt. Klappt das nicht, öffnet sich für einen Moment eine unsichtbare Seite der App
 * (ClipboardGrabActivity), die den Fokus hat und liest. Das erlaubt Android, weil die App über anderen
 * Apps einblenden darf.
 *
 * Als sensibel markierte Einträge (zum Beispiel von Passwortmanagern) werden nicht gespeichert.
 */
class ClipboardWatcher(
    private val context: Context,
    private val wm: WindowManager,
    private val handler: Handler,
) {
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { onChanged() }
    private var probe: View? = null
    private var grabbing = false

    @Volatile private var logThread: Thread? = null
    @Volatile private var logProcess: Process? = null

    private fun openLogProcess(command: Array<String>): Process {
        // Wie ShizukuBridge: Shizuku.newProcess ist nicht mehr öffentlich, aber vorhanden.
        val m = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        return m.invoke(null, command, null, null) as Process
    }

    /** Beendet den laufenden logcat-Strom (blockierendes readLine bricht dadurch ab). */
    private fun stopLogStream() {
        logThread?.interrupt()
        logThread = null
        runCatching { logProcess?.destroy() }
        logProcess = null
    }

    fun start() {
        clipboard.addPrimaryClipChangedListener(listener)
        active = this
        refreshShizuku()
    }

    fun stop() {
        clipboard.removePrimaryClipChangedListener(listener)
        if (active === this) active = null
        stopLogStream()
        removeProbe()
    }

    /**
     * Optionaler Shizuku-Weg: liest das System-Log als Strom (Puffer „system“, Tag ClipboardService) und startet bei
     * „Denying clipboard access“ kurz die unsichtbare Seite, die mit Fokus liest. Nur aktiv, wenn der
     * Schalter an ist und Shizuku die Erlaubnis hat.
     */
    fun refreshShizuku() {
        val want = shizukuEnabled(context) && ShizukuBridge.hasPermission()
        if (!want) {
            stopLogStream()
            return
        }
        if (logThread?.isAlive == true) return
        val t = Thread {
            runCatching {
                ShizukuBridge.exec(arrayOf("pm", "grant", context.packageName, "android.permission.READ_LOGS"))
            }
            var last: String? = null
            // Strom statt Abfrage: logcat läuft dauerhaft, ab jetzt (-T) werden nur neue Zeilen geliefert.
            while (!Thread.currentThread().isInterrupted) {
                val startStamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                var process: Process? = null
                try {
                    process = openLogProcess(
                        arrayOf("logcat", "-b", "system", "-v", "threadtime", "-T", last ?: startStamp, "ClipboardService:E", "*:S"),
                    )
                    logProcess = process
                    val reader = process.inputStream.bufferedReader()
                    last = ClipboardLogParser.consume(
                        reader,
                        since = last ?: startStamp,
                        stopped = { Thread.currentThread().isInterrupted },
                    ) { d ->
                        android.util.Log.d("ClipboardWatcher", "log denial $d")
                        handler.post { launchGrab() }
                    } ?: last
                } catch (e: Throwable) {
                    android.util.Log.d("ClipboardWatcher", "log stream: ${e.message}")
                } finally {
                    logProcess = null
                    runCatching { process?.destroy() }
                }
                // Strom beendet (Shizuku weg, logcat beendet): nach kurzer Pause neu aufbauen.
                try {
                    Thread.sleep(LOG_RECONNECT_MS)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }
        t.isDaemon = true
        logThread = t
        t.start()
    }

    private fun onChanged() {
        val r = readAndReport(context, async = true)
        android.util.Log.d("ClipboardWatcher", "onChanged -> $r")
        if (r == ClipResult.DENIED) showProbe()
    }

    private fun showProbe() {
        if (probe != null || grabbing) return
        val view = object : View(context) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (hasWindowFocus) {
                    val result = readAndReport(context, async = true)
                    handler.post {
                        removeProbe()
                        if (result == ClipResult.DENIED) launchGrab()
                    }
                }
            }
        }
        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSPARENT,
        )
        try {
            wm.addView(view, params)
            probe = view
            // Bekommt das Fenster keinen Fokus, geht es mit der unsichtbaren Seite weiter.
            handler.postDelayed({
                if (probe === view) {
                    removeProbe()
                    launchGrab()
                }
            }, PROBE_TIMEOUT_MS)
        } catch (e: Exception) {
            probe = null
            launchGrab()
        }
    }

    private fun launchGrab() {
        if (grabbing || !Settings.canDrawOverlays(context)) {
            android.util.Log.d("ClipboardWatcher", "launchGrab skipped grabbing=$grabbing")
            return
        }
        grabbing = true
        android.util.Log.d("ClipboardWatcher", "launchGrab")
        try {
            context.startActivity(
                Intent(context, ClipboardGrabActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
                ),
            )
        } catch (e: Exception) {
            android.util.Log.d("ClipboardWatcher", "launchGrab failed: ${e.message}")
            ClipboardStore.report("Zwischenablage nicht lesbar. Öffne den Verlauf und tippe auf „Jetzt übernehmen“.")
        }
        handler.postDelayed({ grabbing = false }, GRAB_COOLDOWN_MS)
    }

    private fun removeProbe() {
        probe?.let { runCatching { wm.removeView(it) } }
        probe = null
    }

    companion object {
        private const val MAX_LENGTH = 200_000
        private const val PROBE_TIMEOUT_MS = 1200L
        private const val GRAB_COOLDOWN_MS = 2000L
        private const val LOG_RECONNECT_MS = 3000L
        private const val PREFS = "clipboard_watcher"
        private const val KEY_SHIZUKU = "shizuku_log"

        @Volatile private var active: ClipboardWatcher? = null

        fun shizukuEnabled(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SHIZUKU, false)

        fun setShizukuEnabled(context: Context, value: Boolean) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SHIZUKU, value).apply()
            active?.refreshShizuku()
        }

        private const val KEY_RETENTION = "retention_days"
        private const val KEY_EXEMPT = "exempt_apps"

        /** Aufbewahrung in Tagen; 0 = aus (Standard). */
        fun retentionDays(context: Context): Int =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_RETENTION, 0)

        fun setRetentionDays(context: Context, days: Int) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_RETENTION, days.coerceAtLeast(0)).apply()
            ClipboardStore.purgeExpired()
        }

        /** Ausnahme-Apps als Rohtext (ein Paketname pro Zeile). */
        fun exemptAppsRaw(context: Context): String =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EXEMPT, "") ?: ""

        fun setExemptAppsRaw(context: Context, raw: String) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_EXEMPT, raw).apply()
        }

        /**
         * Liest die Zwischenablage und speichert sie. Nur sinnvoll, wenn die App gerade Fokus hat.
         * Mit [async] wird nicht auf dem aufrufenden (Haupt-)Thread geschrieben; Ergebnis STORED heißt dann „wird gespeichert“.
         */
        fun readClip(context: Context, async: Boolean = false): ClipResult {
            // Der Verlauf gehört zum Normalbetrieb: im Privat-Modus Kopiertes würde sonst dort auftauchen.
            if (PrivateMode.active) return ClipResult.SKIPPED
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = try {
                clipboard.primaryClip
            } catch (e: SecurityException) {
                null
            } ?: return ClipResult.DENIED

            // Roher Schlüssel: gilt auch vor Android 13, wenn eine App ihn setzt.
            val sensitive = ClipboardPolicy.isSensitive(clip.description.extras)
            if (sensitive || clip.itemCount == 0) return ClipResult.SKIPPED

            // Näherung: Quelle ist die zuletzt aktive Vordergrund-App laut Bedienungshilfe (Android nennt die Quelle nicht).
            val source = FloatAccessibilityService.instance?.lastApp
            if (ClipboardPolicy.isExempt(source, ClipboardPolicy.parsePackages(exemptAppsRaw(context)))) return ClipResult.SKIPPED

            val text = try {
                clip.getItemAt(0).coerceToText(context)?.toString()
            } catch (e: Exception) {
                null
            }
            if (text.isNullOrBlank() || text.length > MAX_LENGTH) return ClipResult.SKIPPED
            if (async) ClipboardStore.addAsync(text) else ClipboardStore.add(text)
            return ClipResult.STORED
        }

        /** Wie [readClip], schreibt aber zusätzlich den Status, der im Verlauf angezeigt wird. */
        fun readAndReport(context: Context, async: Boolean = false): ClipResult {
            val result = readClip(context, async)
            // Kein Status: er bliebe nach dem Privat-Modus im normalen Verlauf stehen.
            if (PrivateMode.active) return result
            val time = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date())
            ClipboardStore.report(
                when (result) {
                    ClipResult.STORED -> "Zuletzt gespeichert um $time"
                    ClipResult.SKIPPED -> "Eintrag um $time übersprungen (leer, zu groß, sensibel markiert oder Ausnahme-App)"
                    ClipResult.DENIED -> "Um $time nicht lesbar: Android blockiert den Zugriff im Hintergrund"
                },
            )
            return result
        }
    }
}
