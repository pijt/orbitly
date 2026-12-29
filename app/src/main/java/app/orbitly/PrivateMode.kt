package app.orbitly

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Privat-Modus: solange er aktiv ist, landen Verlauf (zuletzt gespielt, Fortsetz-Positionen, Meistgenutzt,
 * zuletzt geöffnete Dateien) in getrennten Speichern. Der Zustand gilt nur im laufenden Prozess;
 * nach einem Neustart der App ist der Modus aus.
 */
object PrivateMode {
    @Volatile
    var active: Boolean = false
        private set

    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    /** [listener] erfährt jeden Wechsel sofort, auf dem Thread des Aufrufers von [enter]/[leave]. */
    fun addListener(listener: (Boolean) -> Unit) { listeners.add(listener) }

    fun removeListener(listener: (Boolean) -> Unit) { listeners.remove(listener) }

    fun enter() = change(true)

    fun leave() = change(false)

    private fun change(on: Boolean) {
        if (active == on) return
        active = on
        listeners.forEach { it(on) }
    }

    /**
     * Vollständiges Beenden: Modus aus (dabei schließt der Browser seine privaten Tabs), dann deren Daten löschen,
     * danach (falls eingeschaltet) vergessen. Die Reihenfolge zählt: Eine noch offene Seite könnte neue Cookies anlegen.
     */
    fun leaveAndClean(context: Context) {
        leave()
        Downloader.dropPrivateRequests(context)
        PrivateBrowser.wipe()
        Forget.purgeOnLeave(context.applicationContext)
    }

    /** Schlüssel bzw. Dateiname mit Zusatz, wenn der Privat-Modus aktiv ist. */
    fun scopedKey(key: String): String = if (active) key + "_priv" else key

    /** Löscht den getrennten privaten Verlauf (Normalbetrieb bleibt unberührt). */
    fun clearHistory(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences("playerhome", Context.MODE_PRIVATE).edit().remove("recent_priv").apply()
        val ps = app.getSharedPreferences("player_store", Context.MODE_PRIVATE)
        val e = ps.edit()
        for (k in ps.all.keys) if (k.startsWith(PRIVATE_POS) || k.startsWith(PRIVATE_TS)) e.remove(k)
        e.apply()
        app.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE).edit()
            .remove("fm_recent_files_priv").remove("fm_nav_recent_folders_priv").apply()
        for (scope in listOf("video", "music", "gallery", "files")) app.deleteSharedPreferences("usage_${scope}_priv")
        FilePrivateStore.clearHistory(app)
        FloatingPlayerPrefs.clearPrivate()
        // BrowserStore wählt die Datenbank nach dem Modus: nur im Privat-Modus trifft das den privaten Verlauf.
        if (active) {
            BrowserStore.init(app)
            BrowserStore.clearHistory()
        }
    }

    const val PRIVATE_POS = "player_ppos_"
    const val PRIVATE_TS = "player_pts_"
}

/** Reine Logik für private Ordner (ohne Android, testbar). */
object PrivateLogic {
    fun norm(path: String): String = path.trim().trimEnd('/').ifEmpty { "/" }

    /** true, wenn [path] der Ordner [root] selbst ist oder darin liegt. */
    fun inside(path: String, root: String): Boolean {
        val p = norm(path)
        val r = norm(root)
        return p == r || p.startsWith(if (r == "/") "/" else "$r/")
    }

    fun add(list: List<String>, path: String): List<String> {
        val n = norm(path)
        if (n == "/" || n.isBlank()) return list
        return (list.filter { norm(it) != n } + n).sorted()
    }

    fun remove(list: List<String>, path: String): List<String> = list.filter { norm(it) != norm(path) }

    fun encode(list: List<String>): String = list.joinToString("\n")

    fun decode(text: String?): List<String> = text?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    /** Pfad aus der Dokument-Id einer Ordnerauswahl ("primary:DCIM/Privat" oder "1234-ABCD:Ordner"); sonst null. */
    fun fromTreeDocId(docId: String, primaryRoot: String): String? {
        val i = docId.indexOf(':')
        if (i <= 0) return null
        val volume = docId.substring(0, i)
        val rel = docId.substring(i + 1).trim('/')
        val base = if (volume == "primary") norm(primaryRoot) else "/storage/$volume"
        return if (rel.isEmpty()) base else "$base/$rel"
    }

    /** Ordnerschlüssel wie im MediaStore (RELATIVE_PATH, z. B. "DCIM/Privat/"); null, wenn [root] nicht auf dem Hauptspeicher liegt. */
    fun relativeKey(root: String, primaryRoot: String): String? {
        if (!inside(root, primaryRoot)) return null
        val rel = norm(root).removePrefix(norm(primaryRoot)).trim('/')
        return if (rel.isEmpty()) null else "$rel/"
    }

    fun hiddenByKey(folderKey: String, relKeys: List<String>): Boolean =
        relKeys.any { folderKey.startsWith(it, ignoreCase = true) }
}

/** Private Ordner: im Normalbetrieb in keiner Liste sichtbar, im Privat-Modus schon. */
object PrivateAreas {
    private const val PREFS = "private_areas"
    private const val KEY = "paths"

    @Volatile private var cached: List<String> = emptyList()
    @Volatile private var relKeys: List<String> = emptyList()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        update(PrivateLogic.decode(p.getString(KEY, null)))
    }

    fun all(): List<String> = cached

    fun add(context: Context, path: String) = save(context, PrivateLogic.add(cached, path))

    fun remove(context: Context, path: String) = save(context, PrivateLogic.remove(cached, path))

    private fun save(context: Context, list: List<String>) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, PrivateLogic.encode(list)).apply()
        update(list)
    }

    private fun update(list: List<String>) {
        cached = list
        val primary = android.os.Environment.getExternalStorageDirectory().absolutePath
        relKeys = list.mapNotNull { PrivateLogic.relativeKey(it, primary) }
    }

    /** Liegt [path] in einem privaten Ordner? Unabhängig vom Privat-Modus (für das Vergessen). */
    fun coversPath(path: String): Boolean = cached.any { PrivateLogic.inside(path, it) }

    /** Wie [coversPath], aber für MediaStore-Ordnerschlüssel; unabhängig vom Privat-Modus. */
    fun coversKey(folderKey: String): Boolean = PrivateLogic.hiddenByKey(folderKey, relKeys)

    /** Im Normalbetrieb: liegt [path] in einem privaten Ordner? Im Privat-Modus nie. */
    fun isHidden(path: String): Boolean = !PrivateMode.active && cached.any { PrivateLogic.inside(path, it) }

    /** Wie [isHidden], aber für MediaStore-Ordnerschlüssel ("DCIM/Privat/"). */
    fun isHiddenKey(folderKey: String): Boolean = !PrivateMode.active && PrivateLogic.hiddenByKey(folderKey, relKeys)
}
