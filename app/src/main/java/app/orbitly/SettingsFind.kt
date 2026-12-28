package app.orbitly

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Ein Abschnitt einer Einstellungsseite: [id] ist der Sprungname, [keywords] sind kleingeschrieben. */
data class SettingsGroup(val id: String, val title: String, val keywords: List<String> = emptyList())

/** Reine Such- und Sprunglogik für die Einstellungsseiten der Anwendungen (ohne Android-Abhängigkeit außer Intent). */
object SettingsFindLogic {
    /** Leere Eingabe trifft jede Gruppe; sonst Titel oder Suchbegriff (ohne Groß-/Kleinschreibung). */
    fun matches(query: String, group: SettingsGroup): Boolean {
        return textMatches(query = query, title = group.title, keywords = group.keywords)
    }

    /** Kleinschreibung, Umlaute wie ae/oe/ue und ß wie ss, damit „Groesse“ auch „Größe“ findet. */
    fun fold(text: String): String =
        text.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")

    /** Jedes Wort der Suche muss im Titel oder in einem Suchbegriff vorkommen; leere Suche trifft immer. */
    fun textMatches(query: String, title: String, keywords: List<String>): Boolean {
        val texts = (keywords + title).map { fold(it) }
        return fold(query).split(' ').filter { it.isNotBlank() }.all { word -> texts.any { word in it } }
    }

    /** Ids der sichtbaren Gruppen in der Reihenfolge der Seite. */
    fun visibleIds(query: String, groups: List<SettingsGroup>): List<String> =
        groups.filter { matches(query, it) }.map { it.id }

    fun isVisible(query: String, groups: List<SettingsGroup>, id: String): Boolean =
        groups.firstOrNull { it.id == id }?.let { matches(query, it) } ?: false

    /** Nur ohne Suche wird gesprungen (bei Suche steht die Trefferliste oben) und nur zu einer bekannten Gruppe. */
    fun shouldJump(query: String, groups: List<SettingsGroup>, jumpTo: String?): Boolean =
        !jumpTo.isNullOrBlank() && query.isBlank() && groups.any { it.id == jumpTo }

    fun noHits(query: String, groups: List<SettingsGroup>): Boolean =
        query.isNotBlank() && visibleIds(query, groups).isEmpty()
}

/** Einsprung in die Einstellungen: Bereich der Startseite plus optional ein Abschnitt darin. */
object SettingsJump {
    const val EXTRA_SECTION = "app.orbitly.settings_section"
    const val EXTRA_GROUP = "app.orbitly.settings_group"

    data class Target(val section: SettingsSection, val group: String?)

    /** Intent, der die Startseite mit dem Bereich (und Abschnitt) öffnet. */
    fun intent(context: Context, section: SettingsSection, group: String? = null): Intent =
        Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_SECTION, section.name)
            .apply { if (!group.isNullOrBlank()) putExtra(EXTRA_GROUP, group) }

    /** Liest das Ziel; unbekannter oder fehlender Bereich ergibt null, leerer Abschnitt wird zu null. */
    fun parse(intent: Intent?): Target? {
        val name = intent?.getStringExtra(EXTRA_SECTION) ?: return null
        val section = SettingsSection.entries.firstOrNull { it.name == name } ?: return null
        val group = intent.getStringExtra(EXTRA_GROUP)?.takeIf { it.isNotBlank() }
        return Target(section, group)
    }

    fun open(context: Context, section: SettingsSection, group: String? = null) {
        val i = intent(context, section, group)
        if (context !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    }
}

/** Zustand von Suchfeld und Sprungziel einer Einstellungsseite. */
@Stable
class SettingsFindState(val groups: List<SettingsGroup>, val jumpTo: String?) {
    var query by mutableStateOf("")
    fun show(id: String): Boolean = SettingsFindLogic.isVisible(query, groups, id)
}

@Composable
fun rememberSettingsFind(groups: List<SettingsGroup>, jumpTo: String?): SettingsFindState =
    remember(groups, jumpTo) { SettingsFindState(groups, jumpTo) }

/** Suchfeld oben auf einer Einstellungsseite; zeigt bei null Treffern einen Hinweis. */
@Composable
fun SettingsSearchField(state: SettingsFindState) {
    SettingsQueryField(query = state.query, label = "In diesen Einstellungen suchen", onChange = { state.query = it })
    if (SettingsFindLogic.noHits(state.query, state.groups)) {
        Text("Keine Einstellung gefunden.", style = MaterialTheme.typography.bodyMedium)
    }
}

/** Ein Abschnitt: erscheint nur bei passender Suche; springt bei [SettingsFindState.jumpTo] ins Bild. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsGroupBlock(
    state: SettingsFindState,
    id: String,
    spacing: Dp = 8.dp,
    content: @Composable () -> Unit,
) {
    if (!state.show(id)) return
    val requester = remember { BringIntoViewRequester() }
    if (state.jumpTo == id) {
        LaunchedEffect(state.jumpTo) {
            if (SettingsFindLogic.shouldJump(state.query, state.groups, state.jumpTo)) {
                androidx.compose.runtime.withFrameNanos { }
                requester.bringIntoView()
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().bringIntoViewRequester(requester),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) { content() }
}

/** Einstellungs-Symbol für Leisten der Anwendungen: öffnet die Einstellungen am passenden Abschnitt. */
@Composable
fun SettingsJumpButton(section: SettingsSection, group: String? = null, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    IconButton(
        onClick = { SettingsJump.open(context, section, group) },
        modifier = modifier.semantics { contentDescription = "Einstellungen: ${section.title}" },
    ) { Text("⚙") }
}

/** Menüeintrag „Einstellungen“ für Überlaufmenüs der Anwendungen. */
@Composable
fun SettingsJumpMenuItem(section: SettingsSection, group: String? = null, onDone: () -> Unit = {}) {
    val context = LocalContext.current
    DropdownMenuItem(
        text = { Text("Einstellungen") },
        onClick = { onDone(); SettingsJump.open(context, section, group) },
    )
}
