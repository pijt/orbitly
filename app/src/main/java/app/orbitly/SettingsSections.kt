package app.orbitly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Suchbegriffe je Bereich (zusätzlich zum Titel), klein geschrieben. */
fun settingsKeywords(section: SettingsSection): List<String> = when (section) {
    SettingsSection.PERMISSIONS -> listOf("überlagerung", "overlay", "benachrichtigung", "bedienungshilfe", "shizuku", "zugriff", "erlaubnis", "erlauben", "rechte", "zulassen", "freigabe", "einrichten", "alle dateien")
    SettingsSection.FLOW_BUTTON -> listOf("größe", "transparenz", "andocken", "leerlauf", "position", "menü", "screenshot", "aufnahme", "wasserzeichen", "ausblenden", "schwebend", "vibration", "tastatur", "symbol", "form", "menügröße", "kugel", "knopf", "starten", "beenden", "einschalten", "ausschalten", "bildschirmfoto", "bildschirm aufnehmen", "mikrofon", "durchsichtig")
    SettingsSection.WINDOW -> listOf("transparenz", "andocken", "andock-abstand", "titelleiste", "fensterlage", "gemerkt", "durchsichtig", "größe", "position", "rand")
    SettingsSection.GESTURES -> listOf("wischen", "tippen", "doppeltippen", "richtung", "empfindlichkeit", "aktion", "halte-dauer", "halten", "wartezeit", "empfohlen", "belegung", "drücken", "handschrift", "zeichnen")
    SettingsSection.CLIPBOARD -> listOf("verlauf", "kopieren", "kopiert", "einfügen", "copy", "paste", "sensibel")
    SettingsSection.BROWSER -> listOf("suchmaschine", "startseite", "textgröße", "werbeblocker", "filterliste", "desktop", "übersetzen", "datenschutz", "tabs", "internet", "webseite", "werbung", "herunterladen", "google", "cookies")
    SettingsSection.FILES -> listOf("dateimanager", "sortierung", "ansicht", "raster", "versteckt", "papierkorb", "start-ordner", "bestätigung", "löschen", "speicher", "sortieren")
    SettingsSection.PLAYER -> listOf("video", "audio", "tempo", "untertitel", "fortsetzen", "hintergrund", "komprimieren", "schneiden", "medienbibliothek", "seitenverhältnis", "film", "musik", "ton", "lautstärke", "helligkeit", "geschwindigkeit")
    SettingsSection.APPEARANCE -> listOf("modus", "dunkel", "hell", "akzent", "farbe", "thema", "design", "dark mode", "nachtmodus")
    SettingsSection.BACKUP -> listOf("backup", "sichern", "wiederherstellen", "export", "import", "datei", "vergessen", "verlauf löschen", "übertragen", "neues handy", "umzug")
}

/** Reine Suche: leere Eingabe trifft alles; sonst Titel oder Suchbegriffe (ohne Groß-/Kleinschreibung). */
fun settingsMatches(query: String, section: SettingsSection): Boolean {
    return SettingsFindLogic.textMatches(query = query, title = section.title, keywords = settingsKeywords(section))
}


/** Gruppen der Einstellungs-Übersicht, in Anzeige-Reihenfolge. */
enum class SettingsTileGroup(val title: String, val sections: List<SettingsSection>) {
    SETUP("Einrichtung", listOf(SettingsSection.PERMISSIONS)),
    BUTTON("Button und Bedienung", listOf(SettingsSection.FLOW_BUTTON, SettingsSection.WINDOW, SettingsSection.GESTURES, SettingsSection.CLIPBOARD)),
    APPS("Apps", listOf(SettingsSection.BROWSER, SettingsSection.FILES, SettingsSection.PLAYER)),
    GENERAL("Allgemein", listOf(SettingsSection.APPEARANCE, SettingsSection.BACKUP)),
}

/** Gruppe, zu der ein Bereich gehört. */
fun settingsGroupOf(section: SettingsSection): SettingsTileGroup =
    SettingsTileGroup.entries.first { section in it.sections }

/** Kurzbeschreibung unter dem Kachel-Titel. */
fun settingsSummary(section: SettingsSection): String = when (section) {
    SettingsSection.PERMISSIONS -> "Was Orbitly darf, wofür es das braucht und wo du es einschaltest"
    SettingsSection.FLOW_BUTTON -> "Schwebenden Button starten, Aussehen, Menü, Screenshot und Aufnahme"
    SettingsSection.WINDOW -> "Durchsichtigkeit, Einrasten am Rand und Titelleiste der Fenster"
    SettingsSection.GESTURES -> "Was beim Tippen, Halten und Wischen auf dem Button passiert"
    SettingsSection.CLIPBOARD -> "Verlauf der Zwischenablage ansehen"
    SettingsSection.BROWSER -> "Suchmaschine, Startseite, Werbeblocker, Downloads"
    SettingsSection.FILES -> "Dateimanager: Ansicht, Sortierung, Papierkorb"
    SettingsSection.PLAYER -> "Wiedergabe, Gesten, Untertitel, Medienbibliothek"
    SettingsSection.APPEARANCE -> "Hell oder dunkel und Akzentfarbe"
    SettingsSection.BACKUP -> "Einstellungen sichern und wiederherstellen"
}

/** Kachel-Zusatz für Berechtigungen: Anzahl fehlender Rechte, sonst null. */
fun permissionsHint(missing: Int): String? = when {
    missing <= 0 -> null
    missing == 1 -> "1 Berechtigung fehlt"
    else -> "$missing Berechtigungen fehlen"
}

/** Bereiche in Anzeige-Reihenfolge (nach Gruppen), gefiltert durch die Suche. */
fun settingsOrdered(query: String): List<SettingsSection> =
    SettingsTileGroup.entries.flatMap { it.sections }.filter { settingsMatches(query, it) }

/** Abschnitte je Bereich (Gruppenlisten der Einstellungsseiten); Bereiche ohne Abschnitte fehlen. */
fun settingsGroupsOf(section: SettingsSection): List<SettingsGroup> = when (section) {
    SettingsSection.FLOW_BUTTON -> FlowSettingsGroups
    SettingsSection.WINDOW -> WindowSettingsGroups
    SettingsSection.GESTURES -> GestureSettingsGroups
    SettingsSection.BROWSER -> BrowserSettingsGroups
    SettingsSection.FILES -> FileSettingsGroups
    SettingsSection.PLAYER -> PlayerSettingsGroups
    else -> emptyList()
}

/** Treffer auf Abschnitts-Ebene (z. B. Browser › Downloads). */
data class SettingsGroupHit(val section: SettingsSection, val group: SettingsGroup)

/** Passende Abschnitte in Anzeige-Reihenfolge; ohne Suchbegriff leer. */
fun settingsGroupHits(query: String): List<SettingsGroupHit> {
    if (query.isBlank()) return emptyList()
    return SettingsTileGroup.entries.flatMap { it.sections }.flatMap { s ->
        settingsGroupsOf(s).filter { SettingsFindLogic.matches(query, it) }.map { SettingsGroupHit(s, it) }
    }
}

/** Bereichsangabe für einen Treffer: "Bereich › Abschnitt". */
fun settingsHitLabel(hit: SettingsGroupHit): String = "${hit.section.title} › ${hit.group.title}"

/** Bereichsangabe für eine Bereichs-Kachel in der Suche: Name der Gruppe der Startseite. */
fun settingsHitArea(section: SettingsSection): String = settingsGroupOf(section).title

/** Zuletzt geöffnete Bereiche (neueste zuerst), als Komma-Liste gespeichert. */
object SettingsRecent {
    const val MAX = 3
    private const val PREFS = "settings_recent"
    private const val KEY = "sections"

    /** Setzt [name] nach vorn, ohne Dopplung, höchstens [MAX] Einträge. */
    fun push(list: String, name: String): String =
        (listOf(name) + list.split(',').filter { it.isNotEmpty() && it != name }).take(MAX).joinToString(",")

    /** Gespeicherte Namen als Bereiche; Unbekanntes fällt weg. */
    fun parse(list: String): List<SettingsSection> =
        list.split(',').mapNotNull { settingsSectionOrNull(it) }.distinct().take(MAX)

    fun load(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun record(context: Context, section: SettingsSection): String {
        val v = push(load(context), section.name)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, v).apply()
        return v
    }
}

/** Titel der Kopfzeile: Übersicht oder geöffneter Bereich. */
fun settingsHeaderTitle(open: SettingsSection?): String = open?.title ?: "Orbitly"

/** Liest einen gespeicherten Bereichsnamen; unbekannt oder leer ergibt null (Übersicht). */
fun settingsSectionOrNull(name: String): SettingsSection? =
    SettingsSection.entries.firstOrNull { it.name == name }

/** Einstiegs-Kachel: Titel als eigener Text (exakt), Kurzbeschreibung darunter. */
@Composable
fun SettingsTile(section: SettingsSection, hint: String? = null, area: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(section.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(settingsSummary(section), style = MaterialTheme.typography.bodySmall)
            if (area != null) Text("In: $area", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Text("›", style = MaterialTheme.typography.titleLarge)
    }
}

/** Treffer-Kachel für einen Abschnitt: "Bereich › Abschnitt", springt direkt dorthin. */
@Composable
fun SettingsGroupHitTile(hit: SettingsGroupHit, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(settingsHitLabel(hit), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("›", style = MaterialTheme.typography.titleLarge)
    }
}

/** Einklappbarer Bereich im fooView-Stil. Titel steht als eigener Text (exakt), der Pfeil getrennt. */
@Composable
fun CollapsibleSection(
    section: SettingsSection,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (expanded) "ausgeklappt" else "eingeklappt" }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                section.title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                if (expanded) "▾" else "▸",
                Modifier.semantics { contentDescription = if (expanded) "Bereich einklappen" else "Bereich ausklappen" },
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        }
    }
}

/**
 * Startet eine System-Einstellungsseite; fehlt sie auf dem Gerät, wird [fallback] versucht,
 * und wenn auch das scheitert, erscheint ein Hinweis. Gibt zurück, ob etwas geöffnet wurde.
 */
fun startSettingsSafely(context: Context, intent: Intent, fallback: Intent? = null): Boolean {
    fun tryStart(i: Intent): Boolean = try {
        if (context !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }
    if (tryStart(intent)) return true
    if (fallback != null && tryStart(fallback)) return true
    Toast.makeText(context, "Diese Einstellungsseite ist auf diesem Gerät nicht verfügbar.", Toast.LENGTH_LONG).show()
    return false
}
