package app.orbitly

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Reine Hilfen für das Vergessen (ohne Android, testbar). */
object ForgetLogic {
    /** Name aus einem stabilen Positionsschlüssel „s:Name|Größe|Dauer“; null, wenn es keiner ist. */
    fun stableKeyName(key: String): String? {
        if (!key.startsWith("s:")) return null
        val rest = key.removePrefix("s:")
        if (rest.count { it == '|' } < 2) return null
        return rest.substringBeforeLast('|').substringBeforeLast('|')
    }

    /** Entfernt aus der gespeicherten Liste „Zuletzt gespielt“ alle Einträge, für die [hidden] true liefert. Zweiter Wert = Anzahl entfernt. */
    fun dropRecents(encoded: String?, hidden: (RecentItem) -> Boolean): Pair<String, Int> {
        val all = PlayerHomeLogic.decode(encoded)
        val keep = all.filterNot(hidden)
        return PlayerHomeLogic.encode(keep) to (all.size - keep.size)
    }

    /** Wie [dropRecents] für die Dateimanager-Liste „Zuletzt geöffnet“. */
    fun dropPaths(encoded: String?, hidden: (String) -> Boolean): Pair<String, Int> {
        val all = FmRecents.decode(encoded)
        val keep = all.filterNot(hidden)
        return FmRecents.encode(keep) to (all.size - keep.size)
    }

    /** Wie [dropRecents] für die Meistgenutzt-Zähler. */
    fun dropUsage(encoded: String?, hidden: (UsageEntry) -> Boolean): Pair<String, Int> {
        val all = UsageLogic.decode(encoded)
        val keep = all.filterNot(hidden)
        return UsageLogic.encode(keep) to (all.size - keep.size)
    }
}

/**
 * Vergessen: entfernt alle Verlaufs- und Merker-Einträge des Normalbetriebs, die zu einer Sichtbarkeitsregel
 * ([HideRules], private Ordner) gehören. Der getrennte private Verlauf (Schlüssel mit „_priv“) bleibt unberührt.
 */
object Forget {
    private val lock = Any()

    /** Beim Start der App: nur im Normalbetrieb und nur, wenn „Automatisch vergessen“ an ist. */
    fun purgeOnStart(context: Context) {
        if (PrivateMode.active || !HideRules.autoForget(context)) return
        purgeAsync(context, null)
    }

    /** Nach dem Beenden des Privat-Modus (Modus ist dann schon aus). */
    fun purgeOnLeave(context: Context) {
        if (PrivateMode.active || !HideRules.autoForget(context)) return
        purgeAsync(context, null)
    }

    /** Im Hintergrund; [onDone] (Anzahl entfernt) kommt auf dem Hauptthread. */
    fun purgeAsync(context: Context, onDone: ((Int) -> Unit)?) {
        val app = context.applicationContext
        Thread({
            val n = runCatching { purge(app) }.getOrDefault(0)
            if (onDone != null) Handler(Looper.getMainLooper()).post { onDone(n) }
        }, "forget").apply { isDaemon = true }.start()
    }

    /** Läuft synchron (nicht auf dem Hauptthread aufrufen). Gibt die Zahl der entfernten Einträge zurück. */
    fun purge(context: Context): Int = synchronized(lock) {
        val app = context.applicationContext
        HideRules.init(app)
        PrivateAreas.init(app)
        var total = 0

        // Zuletzt gespielt (Video und Musik teilen sich die Liste „recent“).
        val ph = app.getSharedPreferences("playerhome", Context.MODE_PRIVATE)
        val (recent, nRecent) = ForgetLogic.dropRecents(ph.getString("recent", null)) { HideRules.matchesUriResolvedRaw(app, it.uri, it.title) }
        if (nRecent > 0) ph.edit().putString("recent", recent).apply()
        total += nRecent

        // Fortsetz-Positionen (nur Normalbetrieb: „player_pos_“/„player_ts_“, nicht „player_ppos_“/„player_pts_“).
        val ps = app.getSharedPreferences("player_store", Context.MODE_PRIVATE)
        val edit = ps.edit()
        var nPos = 0
        for ((k, v) in ps.all) {
            if (!k.startsWith("player_pos_") || v !is Long) continue
            val name = k.removePrefix("player_pos_")
            val stable = ForgetLogic.stableKeyName(name)
            val hit = if (stable != null) HideRulesLogic.matchesAnyName(stable, HideRules.current().patterns)
            else HideRules.matchesUriResolvedRaw(app, name)
            if (hit) { edit.remove(k); edit.remove("player_ts_$name"); nPos++ }
        }
        if (nPos > 0) edit.apply()
        total += nPos

        // Meistgenutzt-Zähler je App.
        for (scope in listOf("video", "music", "gallery", "files")) {
            val up = app.getSharedPreferences("usage_$scope", Context.MODE_PRIVATE)
            val (enc, n) = ForgetLogic.dropUsage(up.getString("entries", null)) { HideRules.matchesUsageRaw(it.key, it.label, it.kind) }
            if (n > 0) up.edit().putString("entries", enc).apply()
            total += n
        }

        // Dateimanager: zuletzt geöffnet.
        val fm = app.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE)
        val (files, nFiles) = ForgetLogic.dropPaths(fm.getString("fm_recent_files", null)) { HideRules.matchesPathRaw(it) }
        if (nFiles > 0) fm.edit().putString("fm_recent_files", files).apply()
        total += nFiles

        // Browser-Verlauf und Zwischenablageverlauf.
        BrowserStore.init(app)
        total += BrowserStore.purgeHidden()
        ClipboardStore.init(app)
        total += ClipboardStore.purgeHidden()
        total
    }
}
