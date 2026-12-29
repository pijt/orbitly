package app.orbitly

import android.content.Context

/**
 * Verlauf eines Reiters, Browser-artig: Zurück/Vor. Unveränderlich; jede Änderung liefert ein neues Objekt.
 * Ein Besuch nach „Zurück“ verwirft den Vor-Zweig.
 */
data class FileNavHistory(val entries: List<String> = emptyList(), val index: Int = -1) {
    val current: String? get() = entries.getOrNull(index)
    val canBack: Boolean get() = index > 0
    val canForward: Boolean get() = index in 0 until entries.size - 1
    val backTarget: String? get() = if (canBack) entries[index - 1] else null
    val forwardTarget: String? get() = if (canForward) entries[index + 1] else null

    /** Neuer Besuch von [path]. Entspricht er dem aktuellen Eintrag, bleibt alles gleich. */
    fun visit(path: String): FileNavHistory {
        val p = FileNavLogic.clean(path)
        if (p == current) return this
        val kept = if (index >= 0) entries.take(index + 1) else emptyList()
        val all = kept + p
        val cut = (all.size - MAX).coerceAtLeast(0)
        val list = all.drop(cut)
        return FileNavHistory(list, list.size - 1)
    }

    fun back(): FileNavHistory = if (canBack) copy(index = index - 1) else this

    fun forward(): FileNavHistory = if (canForward) copy(index = index + 1) else this

    companion object {
        const val MAX = 50
        fun start(path: String): FileNavHistory = FileNavHistory().visit(path)
    }
}

/** Merkt je Ordner die Scroll-Position (erstes sichtbares Element + Versatz). Begrenzt, ältester Eintrag fällt zuerst. */
class FileNavScrollMemory(private val max: Int = 100) {
    private val map = LinkedHashMap<String, Pair<Int, Int>>()

    fun save(path: String, index: Int, offset: Int) {
        val k = FileNavLogic.clean(path)
        map.remove(k)
        if (index <= 0 && offset <= 0) return
        map[k] = index to offset
        while (map.size > max) map.remove(map.keys.first())
    }

    fun get(path: String): Pair<Int, Int>? = map[FileNavLogic.clean(path)]

    val size: Int get() = map.size
}

/** Eine Stufe der gemeinsamen Pfadleiste; [path] null = Speicher-Übersicht. */
data class FileNavCrumb(val label: String, val path: String?)

/** Reine Logik der gemeinsamen Ordner-Navigation (ohne Android, getestet in FileNavLogicTest). */
object FileNavLogic {
    const val RECENT_MAX = 12

    /** Pfad ohne abschließenden „/“ (außer Wurzel „/“); leer bleibt leer. */
    fun clean(path: String): String {
        if (path.isEmpty()) return ""
        val t = path.trimEnd('/')
        return if (t.isEmpty()) "/" else t
    }

    /** Übergeordneter Ordner; null bei „/“, leerem Pfad oder wenn [path] gleich [root] ist. */
    fun parent(path: String, root: String? = null): String? {
        val p = clean(path)
        if (p.isEmpty() || p == "/") return null
        if (root != null && p == clean(root)) return null
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }

    /** Trifft [test] auf [path] oder einen Ordner darüber zu? */
    fun anyLevel(path: String, test: (String) -> Boolean): Boolean {
        var p: String? = clean(path).ifEmpty { null }
        while (p != null && p != "/") {
            if (test(p)) return true
            p = parent(p)
        }
        return false
    }

    /**
     * Eingetippten Pfad auflösen: „~“ = [home], absolut mit „/“, sonst relativ zu [current].
     * „.“ und „..“ werden aufgelöst, /sdcard usw. als /storage/emulated/0 geschrieben. Leer = null.
     */
    fun resolveTyped(input: String, current: String, home: String = "/storage/emulated/0"): String? {
        val t = input.trim()
        if (t.isEmpty()) return null
        val joined = when {
            t == "~" -> home
            t.startsWith("~/") -> clean(home) + "/" + t.removePrefix("~/")
            t.startsWith("/") -> t
            else -> clean(current).let { if (it == "/") "/$t" else "$it/$t" }
        }
        return StorageLogic.canonicalStorage(joined)
    }

    /** [path] an den Anfang der Liste zuletzt besuchter Ordner; Doppelte entfallen, Länge höchstens [max]. */
    fun pushRecent(list: List<String>, path: String, max: Int = RECENT_MAX): List<String> {
        val p = clean(path)
        if (p.isEmpty()) return list
        return (listOf(p) + list.filter { clean(it) != p }).take(max)
    }

    /** Gespeicherte Form: ein Pfad je Zeile (Pfade mit Zeilenumbruch entfallen). */
    fun encode(list: List<String>): String = list.filter { '\n' !in it && it.isNotBlank() }.joinToString("\n")

    fun decode(raw: String?): List<String> =
        raw.orEmpty().split('\n').filter { it.isNotBlank() }.distinct().take(RECENT_MAX)

    /** Sprungziele „Zuletzt besucht“ ohne den aktuellen Ordner und ohne Ziele, die schon unter [places] stehen. */
    fun recentJumps(recent: List<String>, current: String, places: List<FmPlace>): List<FmPlace> {
        val skip = places.map { clean(it.path) }.toSet() + clean(current)
        return recent.map { clean(it) }.filter { it.isNotEmpty() && it !in skip }.distinct()
            .map { FmPlace(it.substringAfterLast('/').ifEmpty { "/" }, it) }
    }

    /** Verläufe je Reiter-Index nach dem Schließen von Reiter [closed]: dessen Verlauf entfällt, spätere rücken nach. */
    fun histories(map: Map<Int, FileNavHistory>, closed: Int): Map<Int, FileNavHistory> {
        val out = LinkedHashMap<Int, FileNavHistory>()
        for ((k, v) in map) {
            when {
                k < closed -> out[k] = v
                k > closed -> out[k - 1] = v
            }
        }
        return out
    }

    /** Pfadleiste aus Wurzel und Pfad (Beschriftung der Wurzel: [rootLabel]). */
    fun crumbs(root: String, path: String, rootLabel: String): List<FileNavCrumb> =
        FmLogic.breadcrumbs(root, path, rootLabel).map { FileNavCrumb(it.label, it.path) }
}

/** Zuletzt besuchte Ordner (Datei fm_prefs, im Privat-Modus getrennt wie [FmRecents]). */
object FileNavRecentFolders {
    private const val BASE_KEY = "fm_nav_recent_folders"
    private val KEY: String get() = PrivateMode.scopedKey(BASE_KEY)
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE)

    /** Ohne Ordner, die im Normalbetrieb ausgeblendet sind ([HideRules]) oder in einem solchen liegen (Namensmuster treffen nur den Ordner selbst). */
    fun load(c: Context): List<String> {
        PrivateAreas.init(c)
        HideRules.init(c)
        return FileNavLogic.decode(p(c).getString(KEY, null))
            .filterNot { FileNavLogic.anyLevel(it) { level -> HideRules.isHiddenPath(level) } }
    }

    fun record(c: Context, path: String) {
        val prefs = p(c)
        prefs.edit().putString(KEY, FileNavLogic.encode(FileNavLogic.pushRecent(FileNavLogic.decode(prefs.getString(KEY, null)), path))).apply()
    }
}
