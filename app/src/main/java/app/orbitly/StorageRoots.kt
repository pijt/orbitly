package app.orbitly

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File

/** Art eines Speicherorts in der Orte-Liste. */
enum class RootKind { INTERN, SD_KARTE, USB, SCHNELLZUGRIFF, LESEZEICHEN, PAPIERKORB, SHIZUKU }

/** Ein Eintrag der Orte-Liste. [viaShizuku] = Zugriff über [ShizukuFiles] statt [LocalFiles]. */
data class StorageRoot(
    val label: String,
    val path: String,
    val kind: RootKind,
    val viaShizuku: Boolean = false,
)

/** Reine Logik (ohne Android-Abhängigkeit), getrennt testbar. */
object StorageLogic {
    /** Schnellzugriffe wie in MiXplorer: Anzeigename zu Ordnername unterhalb des Speicher-Stamms. */
    val QUICK_FOLDERS: List<Pair<String, String>> = listOf(
        "Downloads" to "Download",
        "DCIM" to "DCIM",
        "Bilder" to "Pictures",
        "Dokumente" to "Documents",
        "Musik" to "Music",
        "Filme" to "Movies",
        "Klingeltöne" to "Ringtones",
    )

    const val TRASH_FOLDER = ".Orbitly-Papierkorb"

    /** Entfernt doppelte und abschließende Schrägstriche; leere Pfade bleiben leer. */
    fun normalize(path: String): String {
        val p = path.trim().replace(Regex("/+"), "/")
        return if (p.length > 1) p.trimEnd('/') else p
    }

    /** Aus einem app-eigenen Ordner (getExternalFilesDirs) den Stamm des Datenträgers ableiten. */
    fun rootFromAppDir(appDir: String): String? {
        val i = appDir.indexOf("/Android/")
        return if (i > 0) appDir.substring(0, i) else null
    }

    /** Art eines Datenträgers: Primärer = intern, sonst nach Bezeichnung USB oder SD-Karte. */
    fun classify(primary: Boolean, removable: Boolean, description: String): RootKind = when {
        primary -> RootKind.INTERN
        !removable -> RootKind.SD_KARTE
        description.contains("usb", ignoreCase = true) || description.contains("otg", ignoreCase = true) -> RootKind.USB
        else -> RootKind.SD_KARTE
    }

    /** Papierkorb-Ort eines Datenträgers. */
    fun trashDir(volumeRoot: String): String = normalize(volumeRoot) + "/" + TRASH_FOLDER

    /** Zu einem Pfad den längsten passenden Datenträger-Stamm finden (für den Papierkorb). */
    fun volumeFor(path: String, roots: List<String>): String? {
        val p = normalize(path)
        return roots.map(::normalize)
            .filter { p == it || p.startsWith("$it/") }
            .maxByOrNull { it.length }
    }

    /**
     * Anzeigename des Datenträgers zu [path]: längster passender Stamm aus [volumes]; ohne Treffer [fallback].
     * Reine Logik, ohne Android.
     */
    fun labelFor(path: String, volumes: List<StorageRoot>, fallback: String = "Interner Speicher"): String {
        val p = normalize(path)
        val hit = volumes.filter { val r = normalize(it.path); p == r || p.startsWith("$r/") }
            .maxByOrNull { it.path.length }
        return hit?.label ?: fallback
    }

    /** Bezeichnung für SD/USB: Volume-Beschreibung, sonst allgemeiner Name je Art. */
    fun volumeLabel(kind: RootKind, description: String): String = when {
        kind == RootKind.INTERN -> "Interner Speicher"
        description.isNotBlank() -> description.trim()
        kind == RootKind.USB -> "USB-Speicher"
        else -> "SD-Karte"
    }

    fun isInTrash(path: String): Boolean = normalize(path).split('/').contains(TRASH_FOLDER)

    /** Pfade, die nur über Shizuku lesbar sind (Android/data, Android/obb). */
    fun needsShizuku(path: String): Boolean {
        val p = canonicalStorage(path)
        return Regex("^/(storage/emulated/\\d+|sdcard|storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})/Android/(data|obb)(/.*)?$")
            .matches(p)
    }

    /** Löst „.“ und „..“ in absoluten Pfaden auf („/a/b/../c“ wird „/a/c“); über die Wurzel hinaus bleibt „/“. */
    fun resolveDots(path: String): String {
        val p = normalize(path)
        if (!p.startsWith("/")) return p
        val out = ArrayList<String>()
        for (seg in p.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out += seg
            }
        }
        return "/" + out.joinToString("/")
    }

    /** Kurzformen des internen Speichers (/sdcard usw.) als /storage/emulated/0 schreiben. */
    fun canonicalStorage(path: String): String {
        val p = resolveDots(path)
        for (alias in listOf("/storage/self/primary", "/mnt/sdcard", "/sdcard")) {
            if (p == alias || p.startsWith("$alias/")) return "/storage/emulated/0" + p.removePrefix(alias)
        }
        return p
    }

    /** Ab Android 11 (API 30) sind Android/data und Android/obb für normale Apps gesperrt. */
    fun needsShizukuOnDevice(path: String, sdk: Int): Boolean = sdk >= 30 && needsShizuku(path)

    /** Mindestens ein Pfadteil beginnt mit „.“ (versteckter Ordner). */
    fun isHiddenPath(path: String): Boolean = normalize(path).split('/').any { it.startsWith(".") && it.length > 1 }

    /** Einträge „Android/data“ und „Android/obb“ für jeden Datenträger außer dem internen (der hat [StorageRoots.shizukuRoots]). */
    fun androidRootsFor(volumes: List<StorageRoot>): List<StorageRoot> =
        volumes.filter { it.kind != RootKind.INTERN }.flatMap { v ->
            val base = normalize(v.path)
            listOf(
                StorageRoot("Android/data (${v.label}, Shizuku)", "$base/Android/data", RootKind.SHIZUKU, viaShizuku = true),
                StorageRoot("Android/obb (${v.label}, Shizuku)", "$base/Android/obb", RootKind.SHIZUKU, viaShizuku = true),
            )
        }

    /** Ordner der Schnellzugriffe zu einem Stamm; [exists] prüft, ob der Ordner vorhanden ist. */
    fun quickAccess(volumeRoot: String, exists: (String) -> Boolean): List<StorageRoot> {
        val base = normalize(volumeRoot)
        return QUICK_FOLDERS.map { (label, dir) -> StorageRoot(label, "$base/$dir", RootKind.SCHNELLZUGRIFF) }
            .filter { exists(it.path) }
    }

    // --- Lesezeichen: Speicherformat "Name\tPfad" je Zeile ---

    fun parseBookmarks(raw: String?): List<StorageRoot> =
        raw.orEmpty().lines().mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size < 2 || parts[1].isBlank()) return@mapNotNull null
            StorageRoot(parts[0].ifBlank { parts[1].substringAfterLast('/') }, normalize(parts[1]), RootKind.LESEZEICHEN)
        }

    fun serializeBookmarks(list: List<StorageRoot>): String =
        list.joinToString("\n") { "${it.label.replace('\t', ' ').replace('\n', ' ')}\t${it.path}" }

    /** Fügt hinzu; ein bereits vorhandener Pfad wird nicht doppelt aufgenommen. */
    fun addBookmark(list: List<StorageRoot>, path: String, label: String? = null): List<StorageRoot> {
        val p = normalize(path)
        if (p.isEmpty() || list.any { it.path == p }) return list
        val name = label?.trim().takeUnless { it.isNullOrEmpty() } ?: p.substringAfterLast('/').ifEmpty { p }
        return list + StorageRoot(name, p, RootKind.LESEZEICHEN)
    }

    fun removeBookmark(list: List<StorageRoot>, path: String): List<StorageRoot> {
        val p = normalize(path)
        return list.filterNot { it.path == p }
    }

    fun renameBookmark(list: List<StorageRoot>, path: String, newLabel: String): List<StorageRoot> {
        val p = normalize(path)
        val name = newLabel.trim()
        if (name.isEmpty()) return list
        return list.map { if (it.path == p) it.copy(label = name) else it }
    }
}

/** Ermittelt die Speicherorte des Geräts (Android-Teil). */
object StorageRoots {
    private const val PREFS = "storage_roots"
    private const val KEY_BOOKMARKS = "fm_bookmarks"

    /** Start-Ordner aus [FileSettings]; leer oder nicht vorhanden: erster Datenträger bzw. null. */
    fun startPath(context: Context): String? {
        val s = FileSettings.startDir(context)
        if (s.isNotBlank() && java.io.File(s).isDirectory) return StorageLogic.normalize(s)
        return volumes(context).firstOrNull()?.path
    }

    /** Datenträger: intern, SD-Karte, USB-OTG. */
    fun volumes(context: Context): List<StorageRoot> {
        val result = mutableListOf<StorageRoot>()
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        for (v in sm?.storageVolumes.orEmpty()) {
            val dir = volumeDir(v) ?: continue
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
            val desc = v.getDescription(context).orEmpty()
            val kind = StorageLogic.classify(v.isPrimary, v.isRemovable, desc)
            result += StorageRoot(StorageLogic.volumeLabel(kind, desc), dir, kind)
        }
        if (result.none { it.kind == RootKind.INTERN }) {
            result.add(0, StorageRoot("Interner Speicher", LocalFiles.root, RootKind.INTERN))
        }
        knownVolumes = result.toList()
        return result
    }

    @Volatile private var knownVolumes: List<StorageRoot> = emptyList()

    /** Name des Datenträgers zu [path] (z. B. für die Pfadleiste); nutzt die zuletzt ermittelten Datenträger. */
    fun label(path: String): String =
        StorageLogic.labelFor(path, knownVolumes.ifEmpty { listOf(StorageRoot("Interner Speicher", LocalFiles.root, RootKind.INTERN)) })

    /** Wie [label], ermittelt die Datenträger bei Bedarf selbst (nicht im Composition-Pfad aufrufen). */
    fun label(context: Context, path: String): String {
        if (knownVolumes.isEmpty()) volumes(context)
        return label(path)
    }

    private fun volumeDir(v: StorageVolume): String? {
        if (Build.VERSION.SDK_INT >= 30) return v.directory?.absolutePath
        return try {
            StorageVolume::class.java.getMethod("getPath").invoke(v) as? String
        } catch (e: Exception) {
            null
        }
    }

    fun quickAccess(context: Context): List<StorageRoot> {
        val intern = volumes(context).firstOrNull { it.kind == RootKind.INTERN }?.path ?: LocalFiles.root
        return StorageLogic.quickAccess(intern) { File(it).isDirectory }
    }

    fun trash(context: Context): List<StorageRoot> =
        volumes(context).map { StorageRoot("Papierkorb (${it.label})", StorageLogic.trashDir(it.path), RootKind.PAPIERKORB) }

    /**
     * Einträge für Android/data und Android/obb. Ab Android 11 immer sichtbar (ohne Shizuku führt der Eintrag
     * zur Anleitung), davor nur mit Shizuku. [volumes] ergänzt SD-Karte/USB.
     */
    fun shizukuRoots(volumes: List<StorageRoot> = emptyList()): List<StorageRoot> {
        val ready = ShizukuBridge.isAvailable() && ShizukuBridge.hasPermission()
        if (!ready && Build.VERSION.SDK_INT < 30) return emptyList()
        val base = ShizukuFiles.root
        return listOf(
            StorageRoot("Android/data (Shizuku)", "$base/Android/data", RootKind.SHIZUKU, viaShizuku = true),
            StorageRoot("Android/obb (Shizuku)", "$base/Android/obb", RootKind.SHIZUKU, viaShizuku = true),
        ) + StorageLogic.androidRootsFor(volumes)
    }

    fun bookmarks(context: Context): List<StorageRoot> =
        StorageLogic.parseBookmarks(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PrivateMode.scopedKey(KEY_BOOKMARKS), null))

    fun saveBookmarks(context: Context, list: List<StorageRoot>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(PrivateMode.scopedKey(KEY_BOOKMARKS), StorageLogic.serializeBookmarks(list)).apply()
    }

    /** Alle Orte in Anzeigereihenfolge. */
    fun all(context: Context): List<StorageRoot> =
        volumes(context) + quickAccess(context) + bookmarks(context) + trash(context) + shizukuRoots(volumes(context))

    /** Passende Quelle zu einem Ort (Shizuku-Pfade über Shizuku, sonst lokal). */
    fun sourceFor(root: StorageRoot): FileSource = sourceForPath(root.path, root.viaShizuku)

    fun sourceForPath(path: String, viaShizuku: Boolean = false): FileSource =
        if (viaShizuku || (StorageLogic.needsShizuku(StorageLogic.canonicalStorage(path)) && ShizukuBridge.isAvailable() && ShizukuBridge.hasPermission())) {
            ShizukuFiles
        } else {
            LocalFiles
        }
}

/** Zustand von Shizuku und die passende Anleitung für den Nutzer (reine Logik). */
enum class ShizukuState { NICHT_AKTIV, BERECHTIGUNG_FEHLT, BEREIT }

object ShizukuGuide {
    fun state(available: Boolean, permission: Boolean): ShizukuState = when {
        !available -> ShizukuState.NICHT_AKTIV
        !permission -> ShizukuState.BERECHTIGUNG_FEHLT
        else -> ShizukuState.BEREIT
    }

    /** Text mit klarer Handlungsanweisung; [state]=BEREIT liefert einen leeren Text. */
    fun message(state: ShizukuState): String = when (state) {
        ShizukuState.NICHT_AKTIV ->
            "Shizuku läuft nicht. Android/data und Android/obb sind ab Android 11 für normale Apps gesperrt, " +
                "auch der Systemdialog zur Ordnerauswahl gibt sie nicht frei. So geht es: Shizuku-App installieren " +
                "und starten (per Wireless-Debugging oder Root), dann hier „Neu prüfen“ tippen."
        ShizukuState.BERECHTIGUNG_FEHLT ->
            "Shizuku läuft, aber diese App darf es noch nicht nutzen. Tippe auf „Berechtigung anfragen“ " +
                "und bestätige die Abfrage, dann „Neu prüfen“."
        ShizukuState.BEREIT -> ""
    }

    /** Beschriftung des Hauptknopfs. */
    fun actionLabel(state: ShizukuState): String = when (state) {
        ShizukuState.NICHT_AKTIV -> "Shizuku öffnen"
        ShizukuState.BERECHTIGUNG_FEHLT -> "Berechtigung anfragen"
        ShizukuState.BEREIT -> ""
    }

    const val PACKAGE = "moe.shizuku.privileged.api"
}
