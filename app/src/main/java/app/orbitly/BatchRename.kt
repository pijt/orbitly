package app.orbitly

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class CaseMode { KEEP, LOWER, UPPER, CAPITALIZE }

/**
 * Regel für Stapel-Umbenennen. Die Endung bleibt unverändert.
 * Ablauf: Muster → Suchen/Ersetzen → Groß/Klein.
 * Muster-Platzhalter: {name} alter Name ohne Endung, {n} oder {n:3} Zähler (3 = Stellen),
 * {date} oder {date:yyyyMMdd} Änderungsdatum der Datei.
 */
data class RenameRule(
    val pattern: String = "{name}",
    val counterStart: Int = 1,
    val counterStep: Int = 1,
    val search: String = "",
    val replace: String = "",
    val useRegex: Boolean = false,
    val ignoreCase: Boolean = false,
    val caseMode: CaseMode = CaseMode.KEEP,
)

data class RenamePreview(
    val oldName: String,
    val newName: String,
    /** null = in Ordnung, sonst Grund (deutsch). */
    val problem: String?,
) {
    val changed: Boolean get() = oldName != newName
}

object BatchRename {
    private val token = Regex("\\{(name|n|date)(?::([^}]*))?\\}")
    private const val REGEX_PROBLEM = "Ungültiger regulärer Ausdruck"
    private const val ILLEGAL = "/\u0000"

    fun newName(
        oldName: String, index: Int, modified: Long, rule: RenameRule,
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val dot = oldName.lastIndexOf('.')
        val base = if (dot > 0) oldName.substring(0, dot) else oldName
        val ext = if (dot > 0) oldName.substring(dot) else ""

        var s = token.replace(rule.pattern) { m ->
            val arg = m.groupValues[2]
            when (m.groupValues[1]) {
                "name" -> base
                "n" -> {
                    val digits = arg.toIntOrNull() ?: 1
                    (rule.counterStart + index * rule.counterStep).toString().padStart(digits, '0')
                }
                else -> {
                    val fmt = SimpleDateFormat(arg.ifEmpty { "yyyy-MM-dd" }, Locale.ROOT)
                    fmt.timeZone = zone
                    fmt.format(Date(modified))
                }
            }
        }
        if (rule.search.isNotEmpty()) {
            s = if (rule.useRegex) {
                val opts = if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
                s.replace(Regex(rule.search, opts), rule.replace)
            } else {
                s.replace(rule.search, rule.replace, ignoreCase = rule.ignoreCase)
            }
        }
        s = when (rule.caseMode) {
            CaseMode.KEEP -> s
            CaseMode.LOWER -> s.lowercase(Locale.ROOT)
            CaseMode.UPPER -> s.uppercase(Locale.ROOT)
            CaseMode.CAPITALIZE -> s.split(' ').joinToString(" ") { w ->
                w.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase(Locale.ROOT) }
            }
        }
        return s + ext
    }

    /**
     * Vorschau für eine Auswahl. [modified] ist optional (gleiche Reihenfolge wie [names]).
     * [otherNames]: übrige Namen im Ordner, die nicht umbenannt werden (für Konflikte).
     */
    fun preview(
        names: List<String>, rule: RenameRule,
        modified: List<Long> = emptyList(), otherNames: Collection<String> = emptyList(),
        zone: TimeZone = TimeZone.getDefault(),
    ): List<RenamePreview> {
        val results = names.mapIndexed { i, old ->
            try {
                old to newName(old, i, modified.getOrElse(i) { 0L }, rule, zone)
            } catch (e: Exception) {
                old to old // ungültiges Regex o. Ä. → Fehler unten
            }
        }
        val counts = results.groupingBy { it.second }.eachCount()
        val others = otherNames.toSet()
        val regexBad = rule.useRegex && rule.search.isNotEmpty() &&
            runCatching { Regex(rule.search) }.isFailure
        return results.map { (old, new) ->
            val problem = when {
                regexBad -> REGEX_PROBLEM
                new.isBlank() -> "Name ist leer"
                new == "." || new == ".." -> "Ungültiger Name"
                new.any { it in ILLEGAL } -> "Ungültiges Zeichen"
                new.toByteArray().size > 255 -> "Name zu lang"
                (counts[new] ?: 0) > 1 -> "Doppelter neuer Name"
                new in others -> "Name existiert bereits"
                else -> null
            }
            RenamePreview(old, new, problem)
        }
    }

    /** Eine Zeile über der Vorschau: wie viele umbenannt werden bzw. was noch im Weg steht. */
    fun summary(previews: List<RenamePreview>): String {
        val changed = previews.filter { it.changed }
        val bad = changed.count { it.problem != null }
        return when {
            previews.any { it.problem == REGEX_PROBLEM } -> "Der reguläre Ausdruck im Suchfeld ist ungültig."
            changed.isEmpty() -> "Noch keine Änderung. Bitte Muster, Suchen oder Schreibung anpassen."
            bad == 1 -> "1 Name geht so nicht. Bitte die Eingaben anpassen."
            bad > 1 -> "$bad Namen gehen so nicht. Bitte die Eingaben anpassen."
            else -> "${changed.size} von ${previews.size} werden umbenannt."
        }
    }

    /**
     * Führt die Umbenennung aus. Nur Einträge mit [RenamePreview.changed] ohne Problem. Ketten (a→b, b→c) laufen
     * von hinten; nur bei einem Tausch bekommt eine Datei kurz einen Zwischennamen. So bleibt auch nach einem Absturz
     * jede Datei erkennbar. Gibt die Anzahl umbenannter Dateien zurück; bei Fehler Exception. Bereits Umbenanntes
     * wird dann zurückgesetzt, nichts wird überschrieben.
     */
    fun apply(dir: File, previews: List<RenamePreview>): Int = execute(dir, previews).first

    /**
     * Wie [apply], liefert aber die Rückgängig-Einträge für [FileOps.undo] (in Ausführungsreihenfolge,
     * enthält auch Zwischenschritte; [FileOps.undo] arbeitet sie rückwärts ab).
     */
    fun applyWithUndo(dir: File, previews: List<RenamePreview>): List<UndoEntry> = execute(dir, previews).second

    private class Item(val old: String, val new: String) {
        var source = old
        var onPath = false
    }

    private fun execute(dir: File, previews: List<RenamePreview>): Pair<Int, List<UndoEntry>> {
        val todo = previews.filter { it.changed && it.problem == null }.map { Item(it.oldName, it.newName) }
        if (todo.isEmpty()) return 0 to emptyList()
        val done = mutableListOf<UndoEntry>()
        fun step(from: File, to: File) {
            if (lexists(to)) throw java.io.IOException("Den Namen „${to.name}“ gibt es schon.")
            if (!from.renameTo(to)) throw java.io.IOException("„${from.name}“ ließ sich nicht umbenennen.")
            done += UndoEntry(from = from.absolutePath, to = to.absolutePath)
        }
        // Wer belegt noch welchen Namen? Klein geschrieben, weil viele Speicher Groß- und Kleinschreibung nicht unterscheiden.
        val exact = todo.associateByTo(HashMap()) { it.old }
        val folded = todo.associateByTo(HashMap()) { it.old.lowercase(Locale.ROOT) }
        fun blocker(name: String): Item? =
            if (!lexists(File(dir, name))) null else exact[name] ?: folded[name.lowercase(Locale.ROOT)]
        try {
            for (first in todo) {
                if (exact[first.old] !== first) continue
                val path = ArrayList<Item>()
                var cur = first
                while (true) {
                    path += cur
                    cur.onPath = true
                    val next = blocker(cur.new) ?: break
                    if (next.onPath) {
                        val tmp = FopSide.file(File(dir, next.old), ".umbenennen")
                        step(File(dir, next.source), tmp)
                        next.source = tmp.name
                        break
                    }
                    cur = next
                }
                for (item in path.asReversed()) {
                    step(File(dir, item.source), File(dir, item.new))
                    item.onPath = false
                    exact.remove(item.old)
                    folded.remove(item.old.lowercase(Locale.ROOT), item)
                }
            }
        } catch (e: Exception) {
            val stuck = done.asReversed().filterNot { u ->
                val back = File(u.from)
                !lexists(back) && File(u.to).renameTo(back)
            }
            if (stuck.isEmpty()) throw e
            throw java.io.IOException(
                "${e.message} Nicht zurückgesetzt: " + stuck.joinToString(", ") { "„${File(it.from).name}“ heißt jetzt „${File(it.to).name}“" },
            )
        }
        return todo.size to done
    }
}
