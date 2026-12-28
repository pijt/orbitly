package app.orbitly

import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/** Die vom Nutzer im privaten Bereich festgelegten Sichtbarkeitsregeln (ohne die privaten Ordner, die stehen in [PrivateAreas]). */
data class HideRuleSet(
    val files: List<String> = emptyList(),
    val patterns: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = files.isEmpty() && patterns.isEmpty() && domains.isEmpty()
}

/** Reine Logik der Sichtbarkeitsregeln (ohne Android, testbar). */
object HideRulesLogic {
    /** Letzter Pfadteil. */
    fun fileName(path: String): String = path.trimEnd('/').substringAfterLast('/')

    fun isGlob(pattern: String): Boolean = '*' in pattern || '?' in pattern

    /** Wie [Regex.escape] je Zeichen, `*` = beliebig viele Zeichen, `?` = genau eins. */
    fun globToRegex(glob: String): Regex {
        val sb = StringBuilder()
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                else -> sb.append(Regex.escape(ch.toString()))
            }
        }
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    /**
     * Passt [name] auf [pattern]?
     * - mit `*` oder `?`: ganzer Dateiname als Muster („*.private.mp4“)
     * - beginnt mit „.“: Endung bzw. Namensende („.mkv“)
     * - sonst: Namensteil, Groß-/Kleinschreibung egal („geheim“)
     */
    fun matchesName(name: String, pattern: String): Boolean {
        val p = pattern.trim()
        if (p.isEmpty() || name.isEmpty()) return false
        return when {
            isGlob(p) -> globToRegex(p).matches(name)
            p.startsWith(".") && '/' !in p -> name.endsWith(p, ignoreCase = true)
            else -> name.contains(p, ignoreCase = true)
        }
    }

    /** Wie viele feste Zeichen (ohne `*`, `?`, Punkt, Leerraum) ein Muster mindestens braucht, um nicht als sehr weit zu gelten. */
    private const val MIN_LITERALS = 3

    private fun literals(pattern: String): Int = pattern.count { it != '*' && it != '?' && it != '.' && !it.isWhitespace() }

    /** „*.mp4“ → „.mp4“; null, wenn das Muster keine reine Endung ist. */
    private fun suffixOf(pattern: String): String? {
        val rest = if (pattern.startsWith("*.")) pattern.substring(1) else pattern
        return rest.takeIf { it.startsWith(".") && !isGlob(it) && literals(it) > 0 }
    }

    /** Sehr weit gefasst: trifft (fast) alle Namen, z. B. „*“, „*.*“, „*a*“ oder ein einzelner Buchstabe. Reine Endungen gelten nicht als weit. */
    fun isBroadPattern(pattern: String): Boolean {
        val p = pattern.trim()
        if (p.isEmpty() || p.startsWith(".") && !isGlob(p) || suffixOf(p) != null) return false
        if (isGlob(p) && '*' !in p) return false
        return literals(p) < MIN_LITERALS
    }

    /** Sagt in einem Satz, was ein Muster trifft. */
    fun describePattern(pattern: String): String {
        val p = pattern.trim()
        val suffix = suffixOf(p)
        return when {
            p.isEmpty() -> ""
            p.all { it == '*' } -> "Trifft alle Dateien und Ordner."
            suffix != null -> "Trifft alle Dateien und Ordner, deren Name auf „$suffix“ endet."
            isGlob(p) -> "Trifft Dateien und Ordner, deren ganzer Name zu „$p“ passt."
            p.startsWith(".") -> "Trifft Dateien und Ordner, deren Name auf „$p“ endet."
            else -> "Trifft alle Dateien und Ordner mit „$p“ im Namen."
        }
    }

    /** Eingabe als Webseite brauchbar? (nicht leer, kein Leerraum) */
    fun isValidDomain(input: String): Boolean = normDomain(input).let { d -> d.isNotEmpty() && d.none { it.isWhitespace() } }

    /** Ohne Punkt („de“) trifft die Regel jede Webseite mit dieser Endung. */
    fun isBroadDomain(input: String): Boolean = isValidDomain(input) && '.' !in normDomain(input)

    fun matchesAnyName(name: String, patterns: List<String>): Boolean = patterns.any { matchesName(name, it) }

    /** Einzeldatei-Regel oder Namensmuster. Ordner-Regeln prüft [PrivateAreas]. */
    fun matchesPath(path: String, files: List<String>, patterns: List<String>): Boolean {
        if (path.isBlank()) return false
        val n = PrivateLogic.norm(path)
        if (files.any { PrivateLogic.norm(it) == n }) return true
        return matchesAnyName(fileName(n), patterns)
    }

    /** Rechnername aus Adresse oder Rechnername: ohne Schema, Zugang, Port, Pfad; kleingeschrieben. */
    fun hostOf(input: String): String {
        var s = input.trim()
        val scheme = s.indexOf("://")
        if (scheme >= 0) s = s.substring(scheme + 3)
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringAfterLast('@')
        s = s.substringBefore(':')
        return s.trim().trimEnd('.').lowercase()
    }

    /** Gespeicherte Form einer Domain-Regel: Rechnername ohne „www.“ und ohne führendes „*.“. */
    fun normDomain(input: String): String = hostOf(input.trim().removePrefix("*.")).removePrefix("www.")

    /** Passt der Rechner der Adresse auf eine Regel (gleich oder Unterdomain)? */
    fun matchesDomain(urlOrHost: String, domains: List<String>): Boolean {
        val host = hostOf(urlOrHost).removePrefix("www.")
        if (host.isEmpty()) return false
        return domains.any { d ->
            val n = normDomain(d)
            n.isNotEmpty() && (host == n || host.endsWith(".$n"))
        }
    }

    /** true, wenn [text] eine einzelne Adresse ist (Schema oder „www.“, kein Leerraum). */
    fun looksLikeUrl(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return false
        return "://" in t || t.startsWith("www.", ignoreCase = true)
    }

    /** Prozent-Kodierung (UTF-8) auflösen; ungültige Folgen bleiben stehen. */
    fun percentDecode(s: String): String {
        if ('%' !in s) return s
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) { out.write(v); i += 3; continue }
            }
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private val docId = Regex("""(?:^|/)(primary|[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}):(.+)$""")

    /** Mögliche Dateipfade zu einer Uri: `file://`, absoluter Pfad oder Dokument-Id („primary:DCIM/x.mp4“). */
    fun pathsFromUri(uri: String, primaryRoot: String): List<String> {
        val raw = uri.trim()
        if (raw.isEmpty()) return emptyList()
        val dec = percentDecode(raw)
        val out = ArrayList<String>()
        when {
            dec.startsWith("file://") -> out += dec.removePrefix("file://")
            dec.startsWith("/") -> out += dec
        }
        docId.find(dec)?.let { m ->
            val vol = m.groupValues[1]
            val rel = m.groupValues[2].trim('/')
            val base = if (vol == "primary") PrivateLogic.norm(primaryRoot) else "/storage/$vol"
            out += "$base/$rel"
        }
        return out
    }

    /** Dateiname zu einer Uri (letzter Teil des dekodierten Pfads, bei Dokument-Ids nach dem letzten „/“ oder „:“). */
    fun nameFromUri(uri: String): String {
        val dec = percentDecode(uri.trim()).substringBefore('?').trimEnd('/')
        return dec.substringAfterLast('/').substringAfterLast(':')
    }

    // ---- Speicherformat ----

    fun addRule(list: List<String>, value: String): List<String> {
        val v = value.trim()
        if (v.isEmpty()) return list
        return (list.filter { it != v } + v).sorted()
    }

    fun removeRule(list: List<String>, value: String): List<String> = list.filter { it != value }
}

/**
 * Sichtbarkeitsregeln: Ordner ([PrivateAreas]), einzelne Dateien, Namensmuster und Browser-Domains.
 * Im Normalbetrieb ist jeder Treffer aus allen Listen und Verläufen gefiltert, im Privat-Modus ist alles sichtbar.
 * Die `isHidden…`-Funktionen sind die zentralen Prüfungen für alle Orbitly-Apps.
 */
object HideRules {
    private const val PREFS = "hide_rules"
    private const val K_FILES = "files"
    private const val K_PATTERNS = "patterns"
    private const val K_DOMAINS = "domains"
    private const val K_AUTO = "auto_forget"

    @Volatile private var rules: HideRuleSet = HideRuleSet()
    @Volatile private var inited = false
    @Volatile private var auto = true

    private val primaryRoot: String
        get() = android.os.Environment.getExternalStorageDirectory().absolutePath

    fun init(context: Context) {
        if (inited) return
        reload(context)
        inited = true
    }

    private fun reload(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        rules = HideRuleSet(
            files = PrivateLogic.decode(p.getString(K_FILES, null)),
            patterns = PrivateLogic.decode(p.getString(K_PATTERNS, null)),
            domains = PrivateLogic.decode(p.getString(K_DOMAINS, null)),
        )
        auto = p.getBoolean(K_AUTO, true)
    }

    fun current(): HideRuleSet = rules

    /** „Beim Verlassen automatisch vergessen“ (Standard: an). */
    fun autoForget(context: Context): Boolean {
        init(context)
        return auto
    }

    fun setAutoForget(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_AUTO, on).apply()
        auto = on
    }

    private fun save(context: Context, next: HideRuleSet) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_FILES, PrivateLogic.encode(next.files))
            .putString(K_PATTERNS, PrivateLogic.encode(next.patterns))
            .putString(K_DOMAINS, PrivateLogic.encode(next.domains))
            .apply()
        rules = next
    }

    fun addFile(context: Context, path: String) {
        init(context)
        val n = PrivateLogic.norm(path)
        if (n == "/" || n.isBlank()) return
        save(context, rules.copy(files = HideRulesLogic.addRule(rules.files, n)))
    }

    fun removeFile(context: Context, path: String) { init(context); save(context, rules.copy(files = HideRulesLogic.removeRule(rules.files, path))) }

    fun addPattern(context: Context, pattern: String) {
        init(context)
        save(context, rules.copy(patterns = HideRulesLogic.addRule(rules.patterns, pattern)))
    }

    fun removePattern(context: Context, pattern: String) { init(context); save(context, rules.copy(patterns = HideRulesLogic.removeRule(rules.patterns, pattern))) }

    fun addDomain(context: Context, domain: String) {
        init(context)
        val d = HideRulesLogic.normDomain(domain)
        if (d.isEmpty()) return
        save(context, rules.copy(domains = HideRulesLogic.addRule(rules.domains, d)))
    }

    fun removeDomain(context: Context, domain: String) { init(context); save(context, rules.copy(domains = HideRulesLogic.removeRule(rules.domains, domain))) }

    // ---- Treffer ohne Rücksicht auf den Privat-Modus (für das Vergessen) ----

    /** Pfad: privater Ordner, einzelne Datei oder Namensmuster. */
    fun matchesPathRaw(path: String): Boolean =
        PrivateAreas.coversPath(path) || HideRulesLogic.matchesPath(path, rules.files, rules.patterns)

    fun matchesDomainRaw(urlOrHost: String): Boolean = HideRulesLogic.matchesDomain(urlOrHost, rules.domains)

    /** Uri oder Adresse ([name] = Anzeigename, falls bekannt; [resolvedPath] = aufgelöster Pfad, falls bekannt). */
    fun matchesUriRaw(uri: String, name: String? = null, resolvedPath: String? = null): Boolean {
        if (uri.isBlank()) return false
        if (uri.startsWith("http://", true) || uri.startsWith("https://", true)) return matchesDomainRaw(uri)
        if (resolvedPath != null && matchesPathRaw(resolvedPath)) return true
        for (p in HideRulesLogic.pathsFromUri(uri, primaryRoot)) if (matchesPathRaw(p)) return true
        val n = name?.takeIf { it.isNotBlank() } ?: HideRulesLogic.nameFromUri(uri)
        return HideRulesLogic.matchesAnyName(n, rules.patterns)
    }

    /** Zwischenablage-Text: Adresse (Domain-Regel) oder einzelner Pfad (Datei-/Ordner-/Namensregel). */
    fun matchesClipRaw(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || '\n' in t) return false
        if (HideRulesLogic.looksLikeUrl(t)) {
            if (t.startsWith("file://", true)) return matchesPathRaw(HideRulesLogic.percentDecode(t.removePrefix("file://")))
            return matchesDomainRaw(t)
        }
        return if (t.startsWith("/")) matchesPathRaw(t) else false
    }

    /** Merker mit Schlüssel/Beschriftung/Art (Meistgenutzt-Zähler). Ordnerschlüssel, Pfade, Uris und Dateinamen. */
    fun matchesUsageRaw(key: String, label: String, kind: String): Boolean {
        if ("://" in key || key.startsWith("/")) return matchesUriRaw(key, label)
        if (PrivateAreas.coversKey(key)) return true
        return (kind.equals("file", true) || kind.equals("track", true)) &&
            HideRulesLogic.matchesAnyName(label, rules.patterns)
    }

    /** Wie [matchesUriRaw], aber mit Auflösung von MediaStore-Uris (`content://media/…`) auf Ordner und Dateiname. */
    fun matchesUriResolvedRaw(context: Context, uri: String, name: String? = null): Boolean =
        matchesUriRaw(uri, name, resolveMediaPath(context, uri))

    fun resolveMediaPath(context: Context, uri: String): String? {
        if (!uri.startsWith("content://media/")) return null
        return runCatching {
            context.applicationContext.contentResolver.query(
                Uri.parse(uri),
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val rel = c.getString(0).orEmpty()
                val name = c.getString(1).orEmpty()
                if (name.isEmpty()) null else primaryRoot + "/" + rel.trim('/').let { if (it.isEmpty()) "" else "$it/" } + name
            }
        }.getOrNull()
    }

    // ---- Zentrale Prüfungen für die Oberflächen: nur im Normalbetrieb versteckt ----

    /** Dateipfad: privater Ordner, Einzeldatei oder Namensmuster. */
    fun isHiddenPath(path: String): Boolean = !PrivateMode.active && matchesPathRaw(path)

    /** MediaStore-Ordnerschlüssel („DCIM/Privat/“). Schließt [PrivateAreas.isHiddenKey] ein. */
    fun isHiddenKey(folderKey: String): Boolean = PrivateAreas.isHiddenKey(folderKey)

    /** Medium aus dem MediaStore: Ordner, Dateipfad (falls bekannt), Einzeldatei, Namensmuster. [fileName] = Anzeigename mit Endung. */
    fun isHiddenMedia(folderKey: String, fileName: String, dataPath: String = ""): Boolean {
        if (PrivateMode.active) return false
        if (PrivateAreas.isHiddenKey(folderKey)) return true
        if (dataPath.isNotEmpty() && matchesPathRaw(dataPath)) return true
        if (fileName.isEmpty()) return false
        if (HideRulesLogic.matchesAnyName(fileName, rules.patterns)) return true
        if (rules.files.isEmpty()) return false
        val rel = folderKey.trim('/')
        val path = primaryRoot + "/" + (if (rel.isEmpty()) "" else "$rel/") + fileName
        return HideRulesLogic.matchesPath(path, rules.files, emptyList())
    }

    /** Uri aus einem Verlauf (Zuletzt gespielt usw.), ohne Auflösung. */
    fun isHiddenUri(uri: String, title: String? = null): Boolean = !PrivateMode.active && matchesUriRaw(uri, title)

    /** Wie [isHiddenUri], aber MediaStore-Uris werden über den ContentResolver auf Pfad und Dateiname aufgelöst. */
    fun isHiddenUri(context: Context, uri: String, title: String? = null): Boolean =
        !PrivateMode.active && matchesUriResolvedRaw(context, uri, title)

    /** Adresse oder Rechnername im Browser. */
    fun isHiddenDomain(urlOrHost: String): Boolean = !PrivateMode.active && matchesDomainRaw(urlOrHost)

    fun isHiddenClip(text: String): Boolean = !PrivateMode.active && matchesClipRaw(text)

    fun isHiddenUsage(key: String, label: String, kind: String): Boolean = !PrivateMode.active && matchesUsageRaw(key, label, kind)

    /** Gibt es Domain-Regeln? (Browser holt dann ohne Limit und filtert danach.) */
    fun hasDomainRules(): Boolean = !PrivateMode.active && rules.domains.isNotEmpty()

    /** Kann im Zwischenablageverlauf etwas ausgeblendet sein? (Dann ohne SQL-Limit holen und danach filtern.) */
    fun hasClipRules(): Boolean = !PrivateMode.active && (!rules.isEmpty || PrivateAreas.all().isNotEmpty())
}
