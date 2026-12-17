package app.orbitly

import android.content.Context
import java.io.File

/**
 * Einstellungen der eigenen Übersicht (Medienbibliothek/Player-Startansicht).
 * [includes]/[excludes]: Ordnerschlüssel wie in [MediaEntry.folderKey] ("Movies/Urlaub/"); Unterordner zählen mit.
 * Leere [includes] = alle Ordner. [excludes] gewinnt gegenüber [includes].
 */
data class FolderFilterConfig(
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val showHidden: Boolean = false,
    val ignoreNomedia: Boolean = false,
) {
    /** Muss das Dateisystem zusätzlich zum MediaStore gelesen werden? */
    val needsScan: Boolean get() = showHidden || ignoreNomedia
}

/** Reine Logik (ohne Android-Typen, testbar). */
object MediaFolderFilter {
    /** Ordnerschlüssel: ohne führenden Schrägstrich, mit abschließendem; "" = oberste Ebene. */
    fun normalizeKey(raw: String): String {
        val parts = raw.trim().replace('\\', '/').split('/').filter { it.isNotBlank() }
        return if (parts.isEmpty()) "" else parts.joinToString("/") + "/"
    }

    /** Liegt [folderKey] in [rule] (gleich oder darunter, Groß-/Kleinschreibung egal)? Leere Regel trifft nichts. */
    fun matches(rule: String, folderKey: String): Boolean {
        val r = normalizeKey(rule).lowercase()
        if (r.isEmpty()) return false
        return normalizeKey(folderKey).lowercase().startsWith(r)
    }

    /** Hat der Ordnerschlüssel einen Teil mit Punkt am Anfang? */
    fun isHiddenKey(folderKey: String): Boolean =
        folderKey.split('/').any { it.startsWith(".") && it.length > 1 }

    fun isHiddenEntry(e: MediaEntry): Boolean = isHiddenKey(e.folderKey) || e.title.startsWith(".")

    fun allowsFolder(cfg: FolderFilterConfig, folderKey: String): Boolean {
        if (cfg.excludes.any { matches(it, folderKey) }) return false
        if (cfg.includes.isNotEmpty() && cfg.includes.none { matches(it, folderKey) }) return false
        return true
    }

    /** Wendet Einbeziehen/Ausschließen und „versteckte zeigen“ auf die Liste an. */
    fun apply(entries: List<MediaEntry>, cfg: FolderFilterConfig): List<MediaEntry> =
        entries.filter { (cfg.showHidden || !isHiddenEntry(it)) && allowsFolder(cfg, it.folderKey) }

    /** Fügt [key] normalisiert hinzu (ohne Duplikat, ohne leeren Schlüssel). */
    fun add(list: List<String>, key: String): List<String> {
        val k = normalizeKey(key)
        return if (k.isEmpty() || list.any { it.equals(k, ignoreCase = true) }) list else list + k
    }

    fun remove(list: List<String>, key: String): List<String> = list.filter { !it.equals(key, ignoreCase = true) }

    /**
     * Ordnerschlüssel aus der Dokument-ID einer Ordnerauswahl (OpenDocumentTree), z. B.
     * "primary:Movies/Urlaub" oder "1234-ABCD:Filme" -> "Movies/Urlaub/" bzw. "Filme/". Null: Wurzel/ungültig.
     */
    fun keyFromDocumentId(docId: String): String? {
        val rel = docId.substringAfter(':', "")
        return normalizeKey(rel).ifEmpty { null }
    }

    /** Ordnerschlüssel zu einem absoluten Pfad unterhalb von [volumeRoots]; null, wenn unter keinem Speicher. */
    fun keyFromPath(path: String, volumeRoots: List<String>): String? {
        val p = path.trimEnd('/')
        val root = volumeRoots.map { it.trimEnd('/') }.filter { p == it || p.startsWith("$it/") }.maxByOrNull { it.length }
            ?: return null
        return normalizeKey(p.removePrefix(root)).ifEmpty { null }
    }

    // Speicherformat: Listen als Zeilen; Schlüssel enthalten keinen Zeilenumbruch.
    fun encodeList(list: List<String>): String = list.joinToString("\n")
    fun decodeList(s: String?): List<String> = s.orEmpty().split('\n').map { normalizeKey(it) }.filter { it.isNotEmpty() }.distinct()

    /** Playlist „Ordner abspielen“: alle Medien des Ordners in der Reihenfolge der Liste, Start bei 0. */
    fun folderPlayAll(folder: MediaFolder): List<MediaEntry> = folder.items.map { it.entry }
}

/** Liest das Dateisystem, um Medien zu finden, die der MediaStore nicht liefert (.nomedia, versteckte Ordner/Dateien). */
object MediaFolderScan {
    const val MAX_DEPTH = 12
    const val MAX_FILES = 5000

    /**
     * Sucht Medien unterhalb von [volumeRoot]. Versteckte Ordner/Dateien (Punkt) nur mit [FolderFilterConfig.showHidden];
     * Ordner mit .nomedia nur mit [FolderFilterConfig.ignoreNomedia]. Einbeziehen/Ausschließen gilt schon beim Abstieg.
     * [uriFor] bildet die Uri einer Datei (in der App: FileProvider).
     */
    fun scan(volumeRoot: File, cfg: FolderFilterConfig, nowSec: Long = 0L, uriFor: (File) -> String?): List<MediaEntry> {
        val out = ArrayList<MediaEntry>()
        val rootPath = volumeRoot.absolutePath.trimEnd('/')
        fun walk(dir: File, depth: Int) {
            if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
            val files = dir.listFiles() ?: return
            val rel = MediaFolderFilter.normalizeKey(dir.absolutePath.removePrefix(rootPath))
            for (f in files.sortedBy { it.name.lowercase() }) {
                if (out.size >= MAX_FILES) return
                val hidden = f.name.startsWith(".")
                if (hidden && !cfg.showHidden) continue
                if (f.isDirectory) {
                    if (depth == 0 && f.name == "Android") continue
                    if (!cfg.ignoreNomedia && File(f, ".nomedia").exists()) continue
                    val key = MediaFolderFilter.normalizeKey(f.absolutePath.removePrefix(rootPath))
                    if (cfg.excludes.any { MediaFolderFilter.matches(it, key) }) continue
                    walk(f, depth + 1)
                } else {
                    val kind = OpenType.classify(null, f.name)
                    if (kind != OpenType.Kind.VIDEO && kind != OpenType.Kind.AUDIO) continue
                    if (!MediaFolderFilter.allowsFolder(cfg, rel)) continue
                    // Ordner mit .nomedia ohne Option wurden schon beim Abstieg übersprungen; hier nur der Wurzelordner selbst.
                    if (!cfg.ignoreNomedia && File(dir, ".nomedia").exists()) continue
                    val uri = uriFor(f) ?: continue
                    out += MediaEntry(
                        uri = uri,
                        title = f.name,
                        folderKey = rel,
                        folderName = dir.name,
                        durationMs = 0L,
                        dateAddedSec = f.lastModified() / 1000,
                        sizeBytes = f.length(),
                        isVideo = kind == OpenType.Kind.VIDEO,
                        dataPath = f.absolutePath,
                    )
                }
            }
        }
        walk(volumeRoot, 0)
        return out
    }

    /** Ergänzt [base] um Scan-Treffer, die dort (nach Dateipfad) noch fehlen. */
    fun merge(base: List<MediaEntry>, scanned: List<MediaEntry>): List<MediaEntry> {
        val known = base.mapNotNull { it.dataPath.takeIf { p -> p.isNotEmpty() } }.toHashSet()
        return base + scanned.filter { it.dataPath !in known }
    }
}

/** Speichert die Einstellungen (SharedPreferences `mediafolderfilter`). */
class MediaFolderFilterStore(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("mediafolderfilter", Context.MODE_PRIVATE)

    fun load() = FolderFilterConfig(
        includes = MediaFolderFilter.decodeList(p.getString("includes", null)),
        excludes = MediaFolderFilter.decodeList(p.getString("excludes", null)),
        showHidden = p.getBoolean("showHidden", false),
        ignoreNomedia = p.getBoolean("ignoreNomedia", false),
    )

    fun save(c: FolderFilterConfig) {
        p.edit()
            .putString("includes", MediaFolderFilter.encodeList(c.includes))
            .putString("excludes", MediaFolderFilter.encodeList(c.excludes))
            .putBoolean("showHidden", c.showHidden)
            .putBoolean("ignoreNomedia", c.ignoreNomedia)
            .apply()
    }
}
