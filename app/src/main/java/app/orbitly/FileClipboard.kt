package app.orbitly

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Datei-Zwischenablage, gilt für alle Ordner und Tabs im Prozess.
 * Compose-Zustand: Oberflächen, die [items] lesen, werden bei Änderung neu gezeichnet.
 */
object FileClipboard {
    private var list by mutableStateOf<List<String>>(emptyList())
    private var isCut by mutableStateOf(false)

    val items: List<String> get() = list
    val cut: Boolean get() = isCut

    private const val PREFS_BASE = "file_clipboard"
    private const val KEY_PATHS = "paths"
    private const val KEY_CUT = "cut"

    /** Höchstzahl gespeicherter Pfade (Prozess-Tod); im Speicher gilt die volle Liste. */
    const val MAX_PERSISTED = 500

    private var prefs: android.content.SharedPreferences? = null
    private var loadedPrivate: Boolean? = null

    /**
     * Verbindet die Zwischenablage mit dem Speicher und lädt einen gespeicherten Inhalt,
     * falls im Prozess noch nichts liegt. Mehrfach aufrufbar (z. B. in onCreate).
     */
    fun init(context: Context) {
        val app = context.applicationContext
        val active = PrivateMode.active
        val before = loadedPrivate
        if (before != null && before != active) {
            // Moduswechsel: Inhalt des anderen Modus verschwindet aus dem Speicher; beim Verlassen des Privat-Modus auch von der Platte
            list = emptyList()
            isCut = false
            if (before) app.deleteSharedPreferences(PREFS_BASE + "_priv")
        }
        loadedPrivate = active
        val p = app.getSharedPreferences(if (active) PREFS_BASE + "_priv" else PREFS_BASE, Context.MODE_PRIVATE)
        prefs = p
        if (list.isNotEmpty()) return
        val restored = decode(p.getString(KEY_PATHS, null))
        if (restored.isNotEmpty()) {
            list = restored
            isCut = p.getBoolean(KEY_CUT, false)
        }
    }

    /** Ersetzt den Inhalt. Doppelte Pfade fallen weg, die Reihenfolge bleibt. */
    fun set(paths: List<String>, cut: Boolean) {
        list = paths.distinct()
        isCut = cut && list.isNotEmpty()
        persist()
    }

    fun clear() {
        list = emptyList()
        isCut = false
        persist()
    }

    private fun persist() {
        prefs?.edit()?.putString(KEY_PATHS, encode(list.take(MAX_PERSISTED)))?.putBoolean(KEY_CUT, isCut)?.apply()
    }

    /** Pfade <-> JSON-Text (Pfade dürfen beliebige Zeichen enthalten). Reine Logik. */
    internal fun encode(paths: List<String>): String = org.json.JSONArray(paths).toString()

    internal fun decode(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            val a = org.json.JSONArray(text)
            (0 until a.length()).map { a.getString(it) }.filter { it.isNotEmpty() }.distinct().take(MAX_PERSISTED)
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun isEmpty(): Boolean = list.isEmpty()

    /** "1 Element" / "n Elemente". */
    fun countLabel(n: Int = list.size): String = if (n == 1) "1 Element" else "$n Elemente"

    /** Text für die Einfügen-Leiste, z. B. "3 Elemente (ausgeschnitten)". */
    fun barLabel(): String = countLabel() + if (isCut) " (ausgeschnitten)" else " (kopiert)"
}

/** Merkt sich "für alle weiteren" beim Konfliktdialog. [ask] zeigt den Dialog; null = Abbruch. */
class ConflictResolver(private val ask: suspend (FileConflict) -> Pair<ConflictChoice, Boolean>?) {
    private var forAll: ConflictChoice? = null

    suspend fun resolve(c: FileConflict): ConflictChoice {
        forAll?.let { return it }
        val (choice, all) = ask(c) ?: throw kotlinx.coroutines.CancellationException("Abgebrochen")
        if (all) forAll = choice
        return choice
    }
}

/** "Zuletzt geöffnet": zuletzt im Dateimanager geöffnete lokale Dateien (neueste zuerst, ohne Duplikate, begrenzt). */
object FmRecents {
    const val MAX = 30
    private const val BASE_KEY = "fm_recent_files"
    private val KEY: String get() = PrivateMode.scopedKey(BASE_KEY)

    /** Setzt [path] an den Anfang; ein vorhandener Eintrag rückt nach vorn, die Liste bleibt auf [max] begrenzt. */
    fun push(list: List<String>, path: String, max: Int = MAX): List<String> =
        if (path.isBlank()) list else (listOf(path) + list.filter { it != path }).take(max)

    /** Gespeicherte Form: ein Pfad je Zeile (Pfade mit Zeilenumbruch werden nicht gemerkt). */
    fun encode(list: List<String>): String = list.filter { '\n' !in it && it.isNotBlank() }.joinToString("\n")

    fun decode(raw: String?): List<String> =
        raw.orEmpty().split('\n').filter { it.isNotBlank() }.distinct().take(MAX)

    /** Nur Einträge, die [exists] meldet (gelöschte oder verschobene Dateien entfallen). */
    fun existing(list: List<String>, exists: (String) -> Boolean): List<String> = list.filter(exists)

    fun load(c: Context): List<String> =
        decode(c.applicationContext.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE).getString(KEY, null))
            .filterNot { HideRules.isHiddenPath(it) }

    fun record(c: Context, path: String) {
        val p = c.applicationContext.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE)
        p.edit().putString(KEY, encode(push(decode(p.getString(KEY, null)), path))).apply()
    }

    fun clear(c: Context) {
        c.applicationContext.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
