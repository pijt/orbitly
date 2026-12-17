package app.orbitly

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hostbasierter Werbeblocker. Blockiert Anfragen (außer der Hauptseite) an Hosts aus einer kleinen
 * eingebauten Liste und aus der heruntergeladenen Filterliste (StevenBlack/hosts).
 * Kosmetische Filter (Elemente ausblenden) gibt es noch nicht.
 */
object AdBlocker {
    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val FILE_NAME = "adblock_hosts.txt"

    private val builtin = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "googletagservices.com", "adservice.google.com", "2mdn.net",
        "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "scorecardresearch.com",
        "amazon-adsystem.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com", "openx.net",
        "moatads.com", "quantserve.com", "hotjar.com", "adform.net", "smartadserver.com",
        "yieldlab.net", "advertising.com", "casalemedia.com", "teads.tv", "mgid.com", "popads.net",
        "exoclick.com", "propellerads.com", "adsterra.com", "zedo.com", "serving-sys.com",
        "ioam.de", "etracker.com",
    )

    @Volatile
    private var hosts: Set<String> = emptySet()

    /** Anzahl der aktiven Filtereinträge (eingebaut + Liste). */
    var count by mutableIntStateOf(builtin.size)
        private set

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return
        Thread {
            val set = HashSet<String>()
            runCatching { file.forEachLine { if (it.isNotBlank()) set.add(it.trim()) } }
            hosts = set
            Handler(Looper.getMainLooper()).post { count = builtin.size + set.size }
        }.start()
    }

    fun isBlocked(host: String): Boolean = matches(host, builtin, hosts)

    /** Mehrteilige Endungen: ein Listeneintrag darauf würde sonst eine ganze Domänenfamilie blockieren. */
    private val multiPartSuffixes = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "com.au", "net.au", "org.au", "co.nz",
        "co.jp", "ne.jp", "or.jp", "com.br", "com.cn", "com.tr", "com.mx", "co.in", "co.za", "com.ar",
    )

    /**
     * Prüft [host] samt allen Oberdomänen gegen [builtinSet] und [listSet]. Die reine Endung
     * ("com", "co.uk") zählt nie als Treffer; ein Punkt am Ende und Großschreibung werden ignoriert.
     */
    internal fun matches(host: String, builtinSet: Set<String>, listSet: Set<String>): Boolean {
        var candidate = host.trim().lowercase().trimEnd('.')
        if (candidate.isEmpty()) return false
        while (true) {
            if (candidate !in multiPartSuffixes && (candidate in builtinSet || candidate in listSet)) return true
            val dot = candidate.indexOf('.')
            if (dot < 0) return false
            candidate = candidate.substring(dot + 1)
            if (!candidate.contains('.')) return false
        }
    }

    /** Schreibt über eine .tmp-Datei und benennt um, damit eine abgebrochene Aktualisierung die Liste nicht zerstört. */
    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw java.io.IOException("Filterliste konnte nicht gespeichert werden.")
            }
        }
    }

    /** Lädt die Filterliste im Hintergrund; [onDone] bekommt eine Meldung auf dem Hauptthread. */
    fun update(context: Context, onDone: (String) -> Unit) {
        val app = context.applicationContext
        Thread {
            val message = try {
                val conn = URL(LIST_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                val set = HashSet<String>()
                conn.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        val l = line.substringBefore('#').trim()
                        if (l.isEmpty()) continue
                        val parts = l.split(Regex("\\s+"))
                        if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1")) {
                            val h = parts[1].lowercase()
                            if (h != "localhost" && h != "0.0.0.0" && h.contains('.')) set.add(h)
                        }
                    }
                }
                if (set.size < 1000) {
                    "Die geladene Liste ist unplausibel klein (${set.size} Einträge) und wurde nicht übernommen."
                } else {
                    writeAtomic(File(app.filesDir, FILE_NAME), set.joinToString("\n"))
                    hosts = set
                    "Filterliste aktualisiert: ${set.size} Einträge."
                }
            } catch (e: Exception) {
                "Aktualisierung fehlgeschlagen: ${e.message}"
            }
            Handler(Looper.getMainLooper()).post {
                count = builtin.size + hosts.size
                onDone(message)
            }
        }.start()
    }
}
