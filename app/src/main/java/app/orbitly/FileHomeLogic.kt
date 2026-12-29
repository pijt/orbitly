package app.orbitly

import android.content.Context

/** Was beim Öffnen des Dateimanagers zuerst erscheint. */
enum class FmStartMode(val label: String, val help: String) {
    LAST("Zuletzt besuchter Ordner", "Öffnet die zuletzt offenen Tabs. Gilt nur, solange „Tabs nach Neustart wiederherstellen“ an ist, sonst der Start-Ordner."),
    FOLDER("Start-Ordner", "Öffnet immer den Start-Ordner (leer = Hauptspeicher)."),
    HOME("Startseite", "Zeigt Favoriten, Speicherorte, zuletzt geöffnete Dateien und Schnellzugriffe."),
}

/** Abschnitte der Startseite; [key] ist der Schlüssel in fm_prefs (Präfix fm_home_). */
enum class FmHomeSection(val key: String, val label: String) {
    FAVORITES("fm_home_fav", "Favoriten"),
    PLACES("fm_home_places", "Speicherorte"),
    RECENT("fm_home_recent", "Zuletzt"),
    QUICK("fm_home_quick", "Schnellzugriffe"),
}

/** Eine Zeile unter „Zuletzt“ auf der Startseite. */
data class FmHomeRecent(val path: String, val name: String, val folder: String)

/** Reine Logik der Startseite (ohne Android, getestet in FileHomeLogicTest). */
object FileHomeLogic {
    const val RECENT_LIMIT = 8

    /** Einstieg in die Wiederherstellung; steht immer unter den Abschnitten. */
    const val RECOVER_HEADING = "Wiederherstellen"
    const val RECOVER_LABEL = "Gelöschte Dateien wiederherstellen"
    const val RECOVER_HINT = "USB-Stick, SD-Karte, Abbild oder Reste"

    fun parseMode(raw: String?): FmStartMode =
        FmStartMode.values().firstOrNull { it.name == raw } ?: FmStartMode.LAST

    /** Gespeicherte Tabs nutzen? Nur beim Start-Ordner nicht. */
    fun useSavedTabs(mode: FmStartMode): Boolean = mode != FmStartMode.FOLDER

    fun opensHome(mode: FmStartMode): Boolean = mode == FmStartMode.HOME

    /** Die ersten [limit] Pfade als Zeilen; Name und Ordnername aus dem Pfad. */
    fun recentRows(paths: List<String>, limit: Int = RECENT_LIMIT): List<FmHomeRecent> =
        paths.filter { it.isNotBlank() }.take(limit).map { p ->
            val trimmed = p.trimEnd('/')
            val parent = trimmed.substringBeforeLast('/', "")
            FmHomeRecent(p, trimmed.substringAfterLast('/').ifEmpty { p }, parent.ifEmpty { "/" })
        }

    /** Text für Screenreader und Anzeige: „frei X von Y“. */
    fun freeText(free: String, total: String): String = "frei $free von $total"
}

/** Einstellungen der Startseite (Datei fm_prefs; teilt sich die Änderungsmeldung mit [FileSettings]). */
object FileHomePrefs {
    private const val FILE = "fm_prefs"
    private const val KEY_MODE = "fm_start_mode"
    private fun p(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun mode(c: Context): FmStartMode = FileHomeLogic.parseMode(p(c).getString(KEY_MODE, null))

    fun setMode(c: Context, m: FmStartMode) {
        p(c).edit().putString(KEY_MODE, m.name).apply(); FileSettings.notifyChanged()
    }

    /** Alle Abschnitte sind standardmäßig sichtbar. */
    fun sectionOn(c: Context, s: FmHomeSection): Boolean = p(c).getBoolean(s.key, true)

    fun setSection(c: Context, s: FmHomeSection, on: Boolean) {
        p(c).edit().putBoolean(s.key, on).apply(); FileSettings.notifyChanged()
    }
}
