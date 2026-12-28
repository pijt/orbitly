package app.orbitly

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalDensity
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Ein Eintrag für „Meistgenutzt“: wie oft eine Datei, ein Ordner oder eine Liste geöffnet wurde. */
data class UsageEntry(val key: String, val label: String, val kind: String, val count: Int, val last: Long)

/** Reine Logik für „Meistgenutzt“ (ohne Android, testbar). */
object UsageLogic {
    const val MAX_ENTRIES = 200
    /** Erst ab dieser Zahl an Öffnungen gilt etwas als „meistgenutzt“. */
    const val MIN_COUNT = 2

    private val order = compareByDescending<UsageEntry> { it.count }.thenByDescending { it.last }

    fun hit(list: List<UsageEntry>, key: String, label: String, kind: String, now: Long): List<UsageEntry> {
        val old = list.firstOrNull { it.key == key && it.kind == kind }
        val shown = label.ifBlank { old?.label ?: key }
        val updated = UsageEntry(key, shown, kind, (old?.count ?: 0) + 1, now)
        val merged = list.filterNot { it.key == key && it.kind == kind } + updated
        return if (merged.size > MAX_ENTRIES) merged.sortedWith(order).take(MAX_ENTRIES) else merged
    }

    /** Die [n] meistgenutzten Einträge (optional nur einer Art), mindestens [UsageLogic.MIN_COUNT] Öffnungen. */
    fun top(list: List<UsageEntry>, n: Int, kind: String? = null): List<UsageEntry> =
        list.filter { (kind == null || it.kind == kind) && it.count >= MIN_COUNT }.sortedWith(order).take(n)

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    fun encode(list: List<UsageEntry>): String =
        list.joinToString("\n") { listOf(clean(it.key), clean(it.label), clean(it.kind), it.count.toString(), it.last.toString()).joinToString("\t") }

    fun decode(text: String?): List<UsageEntry> {
        if (text.isNullOrBlank()) return emptyList()
        return text.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 5) return@mapNotNull null
            val c = p[3].toIntOrNull() ?: return@mapNotNull null
            val l = p[4].toLongOrNull() ?: return@mapNotNull null
            UsageEntry(p[0], p[1], p[2], c, l)
        }
    }

    /** Beschriftung einer Kachel, z. B. „5× geöffnet“. */
    fun detail(count: Int): String = "$count× geöffnet"
}

/** Speichert die Öffnungszähler je Player ([scope], z. B. "video"). */
class UsageStore(context: Context, scope: String) {
    private val p = context.applicationContext.getSharedPreferences(PrivateMode.scopedKey("usage_$scope"), Context.MODE_PRIVATE)

    fun all(): List<UsageEntry> = UsageLogic.decode(p.getString("entries", null))
        .filterNot { HideRules.isHiddenUsage(it.key, it.label, it.kind) }

    fun hit(key: String, label: String, kind: String) {
        if (key.isBlank()) return
        p.edit().putString("entries", UsageLogic.encode(UsageLogic.hit(all(), key, label, kind, System.currentTimeMillis()))).apply()
    }

    fun top(n: Int, kind: String? = null): List<UsageEntry> = UsageLogic.top(all(), n, kind)

    fun clear() { p.edit().remove("entries").apply() }
}

/** Waagerechte Reihe mit Überschrift (wie bei Streaming-Seiten); leer = nichts anzeigen. */
@Composable
fun <T> MediaRow(title: String, items: List<T>, key: (T) -> Any, modifier: Modifier = Modifier, itemContent: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = key) { itemContent(it) }
        }
    }
}

/** Große Schrift: Knöpfe gehören dann unter den Text statt daneben. */
@Composable
internal fun mediaLargeFont(): Boolean = LocalDensity.current.fontScale >= 1.3f

/** Ordnerzeile der Bibliothek und der Ordneransicht; „Ordner abspielen“ rückt bei großer Schrift unter den Namen. */
@Composable
internal fun MediaFolderRow(name: String, detail: String?, newLabel: String?, onOpen: () -> Unit, onPlay: (() -> Unit)?) {
    val label: @Composable (Modifier) -> Unit = { m ->
        Column(
            m.clickable(onClickLabel = "Öffnen", onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
            if (newLabel != null) Text(newLabel, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
    }
    val play: @Composable () -> Unit = {
        if (onPlay != null) {
            TextButton(
                onClick = onPlay,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Ordner abspielen: $name" },
            ) { Text("Ordner abspielen") }
        }
    }
    if (mediaLargeFont()) {
        Column(Modifier.fillMaxWidth()) {
            label(Modifier.fillMaxWidth())
            play()
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            label(Modifier.weight(1f))
            play()
        }
    }
}

/** Karte mit großem Vorschaubild (16:9), optionalem Fortschrittsbalken, Titel und Zeile darunter. */
@Composable
fun MediaCard(
    title: String,
    subtitle: String?,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 168.dp,
    thumb: @Composable () -> Unit,
) {
    Column(
        modifier
            .width(width)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Abspielen", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(title, subtitle).joinToString(", ") },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF222222))) {
            thumb()
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                )
            }
        }
        Text(
            title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        if (subtitle != null) {
            Text(
                subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 4.dp),
            )
        }
    }
}

/** Kachel für „Meistgenutzt“ (Ordner, Liste oder Datei). */
@Composable
fun UsageTile(icon: String, label: String, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        modifier = modifier
            .width(150.dp)
            .heightIn(min = 80.dp)
            .semantics(mergeDescendants = true) { contentDescription = label + ", " + UsageLogic.detail(count) },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(icon, style = MaterialTheme.typography.titleLarge)
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(UsageLogic.detail(count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
