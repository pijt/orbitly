package app.orbitly

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reine Logik der Rückfrage vor dem Wiederherstellen: Was steckt in der Sicherung, was wird überschrieben? */
object BackupPreviewLogic {
    private const val OTHER = "Weitere App-Daten"

    /** Steht vor dem Erstellen in der Rückfrage: Was in der Datei lesbar ist. */
    const val CREATE_TEXT =
        "Die Datei ist nicht verschlüsselt: Wer sie öffnet, kann alles darin lesen.\n\n" +
            "Neben deinen Einstellungen enthält sie Pfade und Verläufe im Klartext, zum Beispiel zuletzt geöffnete Dateien und Ordner, " +
            "zuletzt Gespieltes, offene Browser-Seiten sowie Adressen und Benutzernamen von Netzwerk-Verbindungen.\n\n" +
            "Speichere sie an einem Ort, auf den nur du Zugriff hast."

    /** Meldung nach dem Wiederherstellen. */
    const val RESTORED_TEXT =
        "Sicherung wiederhergestellt. Die Einstellungen gelten ab sofort. Schon geöffnete Fenster und Browser-Tabs übernehmen manches erst, wenn du sie neu öffnest."

    private val labels = linkedMapOf(
        "orbitly_prefs" to "Aussehen, Flow-Button, Fenster und Gesten",
        "orbitly_flow" to "Flow-Menü",
        "recording_prefs" to "Screenshot und Aufnahme",
        "clipboard_watcher" to "Zwischenablage",
        "orbitly_browser" to "Browser",
        "fm_prefs" to "Dateimanager",
        "storage_roots" to "Dateimanager",
        "open_with" to "Dateimanager",
        "orbitly_net" to "Netzwerk-Verbindungen",
        "player_store" to "Player, Musik und Galerie",
        "playerhome" to "Player, Musik und Galerie",
        "floating_player" to "Player, Musik und Galerie",
        "track_prefs" to "Player, Musik und Galerie",
        "subtitle_style" to "Player, Musik und Galerie",
        "medialib" to "Player, Musik und Galerie",
        "mediafolderfilter" to "Player, Musik und Galerie",
        "musichome" to "Player, Musik und Galerie",
        "gallery" to "Player, Musik und Galerie",
    )

    /**
     * Betroffene Bereiche in fester Reihenfolge, ohne Dopplung. Alles, was nicht in der Liste steht,
     * erscheint nur als „Weitere App-Daten“ – ohne Dateinamen.
     */
    fun areas(data: Map<String, Map<String, Any>>): List<String> {
        val names = data.filterValues { it.isNotEmpty() }.keys
        val known = labels.filterKeys { it in names }.values.distinct()
        return if (names.any { it !in labels }) known + OTHER else known
    }

    /** Zeitpunkt der Sicherung oder null, wenn er fehlt oder unbrauchbar ist. */
    fun createdAt(json: String): Long? =
        runCatching { JSONObject(json).optLong("created", 0L) }.getOrDefault(0L).takeIf { it > 0L }

    fun question(areas: List<String>, createdAt: Long?): String {
        val from = createdAt?.let {
            "Die Sicherung ist vom " + SimpleDateFormat("dd.MM.yyyy, HH:mm", Locale.GERMANY).format(Date(it)) + " Uhr.\n\n"
        }.orEmpty()
        return from + "Diese Einstellungen werden überschrieben:\n" + areas.joinToString("\n") { "• $it" } +
            "\n\nDas lässt sich nicht rückgängig machen. Willst du den jetzigen Stand behalten, tippe auf „Abbrechen“ und sichere ihn zuerst."
    }
}
