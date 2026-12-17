package app.orbitly

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

/** Ein Medium aus der MediaStore-Abfrage (ohne Android-Typen, damit testbar). */
data class MediaEntry(
    val uri: String,
    val title: String,
    /** Ordnerschlüssel, z. B. "Movies/Urlaub/" (RELATIVE_PATH). */
    val folderKey: String,
    val folderName: String,
    val durationMs: Long,
    val dateAddedSec: Long,
    val sizeBytes: Long,
    val isVideo: Boolean,
    /** Bildbreite/-höhe in Pixel (nur Video, sonst 0). */
    val width: Int = 0,
    val height: Int = 0,
    /** Dateipfad (MediaColumns.DATA) für Vorschaubilder; leer, wenn unbekannt. */
    val dataPath: String = "",
)

/** Filter für die Liste: alles, nur Video oder nur Audio. */
enum class MediaKind(val label: String) { ALL("Alle"), VIDEO("Video"), AUDIO("Audio") }

/** Ein Medium mit abgeleiteten Anzeigewerten. */
data class MediaItemView(
    val entry: MediaEntry,
    val isNew: Boolean,
    /** 0f..1f, 0f = nicht begonnen. */
    val progress: Float,
)

data class MediaFolder(
    val key: String,
    val name: String,
    val items: List<MediaItemView>,
) {
    val newCount: Int get() = items.count { it.isNew }
}

enum class MediaSortKey(val label: String) { NAME("Name"), DATE("Datum"), SIZE("Größe"), DURATION("Dauer"), ASPECT("Seitenverhältnis") }

data class MediaSort(val key: MediaSortKey = MediaSortKey.NAME, val ascending: Boolean = true) {
    fun encode(): String = "${key.name}:${if (ascending) "A" else "D"}"

    companion object {
        fun decode(s: String?): MediaSort {
            val parts = s.orEmpty().split(':')
            val k = MediaSortKey.values().firstOrNull { it.name == parts.getOrNull(0) } ?: MediaSortKey.NAME
            return MediaSort(k, parts.getOrNull(1) != "D")
        }
    }
}

object MediaLibrary {
    const val NEW_DAYS = 7
    const val RECENT_MAX = 30

    private val nameOrder = compareBy<MediaEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.title }

    /** Seitenverhältnis Breite/Höhe mal 10000; Medien ohne Bildmaße (Audio) = 0, stehen also vorn bzw. bei Absteigend hinten. */
    fun aspectOf(e: MediaEntry): Long =
        if (e.width > 0 && e.height > 0) e.width.toLong() * 10000L / e.height.toLong() else 0L

    /** Sortiert Medien; bei Gleichstand nach Name. */
    fun sortEntries(list: List<MediaEntry>, sort: MediaSort): List<MediaEntry> {
        val base: Comparator<MediaEntry> = when (sort.key) {
            MediaSortKey.NAME -> nameOrder
            MediaSortKey.DATE -> compareBy<MediaEntry> { it.dateAddedSec }.then(nameOrder)
            MediaSortKey.SIZE -> compareBy<MediaEntry> { it.sizeBytes }.then(nameOrder)
            MediaSortKey.DURATION -> compareBy<MediaEntry> { it.durationMs }.then(nameOrder)
            MediaSortKey.ASPECT -> compareBy<MediaEntry> { aspectOf(it) }.then(nameOrder)
        }
        return list.sortedWith(if (sort.ascending) base else base.reversed())
    }

    /** Sortiert Ordner: Name, neuestes Medium, Gesamtgröße bzw. Gesamtdauer. */
    fun sortFolders(list: List<MediaFolder>, sort: MediaSort): List<MediaFolder> {
        val nameCmp = compareBy<MediaFolder, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        val base: Comparator<MediaFolder> = when (sort.key) {
            MediaSortKey.NAME -> nameCmp
            MediaSortKey.DATE -> compareBy<MediaFolder> { f -> f.items.maxOfOrNull { it.entry.dateAddedSec } ?: 0L }.then(nameCmp)
            MediaSortKey.SIZE -> compareBy<MediaFolder> { f -> f.items.sumOf { it.entry.sizeBytes } }.then(nameCmp)
            MediaSortKey.DURATION -> compareBy<MediaFolder> { f -> f.items.sumOf { it.entry.durationMs } }.then(nameCmp)
            MediaSortKey.ASPECT -> nameCmp
        }
        return list.sortedWith(if (sort.ascending) base else base.reversed())
    }

    /** Alle Medien flach (Dateiansicht), sortiert. */
    fun flatten(folders: List<MediaFolder>, sort: MediaSort): List<MediaItemView> {
        val views = folders.flatMap { it.items }
        val order = sortEntries(views.map { it.entry }, sort).withIndex().associate { it.value.uri to it.index }
        return views.sortedBy { order[it.entry.uri] ?: Int.MAX_VALUE }
    }

    /** Setzt [uri] an den Anfang der Zuletzt-gespielt-Liste (ohne Duplikat, begrenzt). */
    fun pushRecent(recent: List<String>, uri: String, max: Int = RECENT_MAX): List<String> =
        (listOf(uri) + recent.filter { it != uri }).take(max)

    /** Zuletzt gespielte Medien in Reihenfolge der Liste; unbekannte Uris entfallen. */
    fun recentItems(folders: List<MediaFolder>, recent: List<String>): List<MediaItemView> {
        val byUri = folders.flatMap { it.items }.associateBy { it.entry.uri }
        return recent.mapNotNull { byUri[it] }
    }

    /** Prüft die Eingabe für „Netzwerk-Stream öffnen“; null = ungültig. */
    fun normalizeStreamUrl(input: String): String? {
        val t = input.trim()
        val scheme = t.substringBefore("://", "").lowercase()
        if (scheme !in setOf("http", "https", "rtsp", "rtmp", "ftp", "smb")) return null
        if (t.substringAfter("://").isBlank() || t.any { it.isWhitespace() }) return null
        return t
    }

    /**
     * Wiedergabeliste beim Start aus der Bibliothek: alle Medien derselben Art im Ordner von [selected]
     * (in Ordnerreihenfolge) und der Startindex. Ist der Ordner unbekannt: nur [selected].
     */
    fun folderPlaylist(folders: List<MediaFolder>, selected: MediaEntry): Pair<List<MediaEntry>, Int> {
        val list = folders.firstOrNull { it.key == selected.folderKey }
            ?.items?.map { it.entry }?.filter { it.isVideo == selected.isVideo }.orEmpty()
        val idx = list.indexOfFirst { it.uri == selected.uri }
        return if (idx < 0) listOf(selected) to 0 else list to idx
    }

    /** Gruppiert nach Ordner. Ordner alphabetisch, Medien je Ordner nach Titel. [positions]: Uri -> Wiedergabeposition in ms. */
    fun group(
        entries: List<MediaEntry>,
        nowSec: Long,
        positions: Map<String, Long> = emptyMap(),
        newDays: Int = NEW_DAYS,
        sort: MediaSort = MediaSort(),
    ): List<MediaFolder> = sortFolders(
        entries.groupBy { it.folderKey }
            .map { (key, list) ->
                MediaFolder(
                    key = key,
                    name = list.first().folderName.ifBlank { key.trimEnd('/').substringAfterLast('/').ifBlank { "Ohne Ordner" } },
                    items = sortEntries(list, sort)
                        .map { MediaItemView(it, isNew(it, nowSec, newDays), progress(positions[it.uri], it.durationMs)) },
                )
            },
            sort,
        )

    fun isNew(e: MediaEntry, nowSec: Long, newDays: Int = NEW_DAYS): Boolean =
        e.dateAddedSec > 0 && nowSec - e.dateAddedSec in 0..(newDays * 86400L)

    fun progress(positionMs: Long?, durationMs: Long): Float {
        if (positionMs == null || positionMs <= 0 || durationMs <= 0) return 0f
        return (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** Behält Medien der gewünschten Art. */
    fun filterKind(list: List<MediaItemView>, kind: MediaKind): List<MediaItemView> = when (kind) {
        MediaKind.ALL -> list
        MediaKind.VIDEO -> list.filter { it.entry.isVideo }
        MediaKind.AUDIO -> list.filter { !it.entry.isVideo }
    }

    /** Suche im Titel (Groß-/Kleinschreibung egal, alle Wörter müssen vorkommen); leere Eingabe = alles. */
    fun filterQuery(list: List<MediaItemView>, query: String): List<MediaItemView> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return list
        return list.filter { v -> val t = v.entry.title.lowercase(); words.all { it in t } }
    }

    /** Ordner nur mit passenden Medien; leere Ordner entfallen. */
    fun filterFolders(folders: List<MediaFolder>, kind: MediaKind, query: String): List<MediaFolder> =
        folders.mapNotNull { f ->
            val items = filterQuery(filterKind(f.items, kind), query)
            if (items.isEmpty()) null else f.copy(items = items)
        }

    /** "1920×1080" bzw. leer ohne Angabe. */
    fun resolutionLabel(width: Int, height: Int): String =
        if (width > 0 && height > 0) "${width}×$height" else ""

    /** "1,4 GB", "532 MB", "12 KB". */
    fun formatSize(bytes: Long): String {
        if (bytes < 0) return ""
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        val num = if (i == 0 || v >= 100) "%.0f".format(java.util.Locale.GERMANY, v) else "%.1f".format(java.util.Locale.GERMANY, v)
        return "$num ${units[i]}"
    }

    /** Infozeile: Auflösung · Größe (leere Teile entfallen). */
    fun infoLine(e: MediaEntry): String =
        listOf(resolutionLabel(e.width, e.height), formatSize(e.sizeBytes)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** Nach einer Abfrage ohne Erlaubnis und ohne Erklär-Hinweis des Systems gilt die Ablehnung als dauerhaft. */
    fun permanentlyDenied(requested: Boolean, granted: Boolean, showRationale: Boolean): Boolean =
        requested && !granted && !showRationale

    /** "1:05:09" oder "4:07". */
    fun formatDuration(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** Liest Videos und Audio aus dem MediaStore. Benötigt Medienrechte (READ_MEDIA_VIDEO/AUDIO bzw. READ_EXTERNAL_STORAGE). */
    fun query(resolver: ContentResolver): List<MediaEntry> =
        (queryTable(resolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true) +
            queryTable(resolver, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false))
            .filterNot { HideRules.isHiddenMedia(it.folderKey, it.title, it.dataPath) }

    private fun queryTable(resolver: ContentResolver, table: Uri, video: Boolean): List<MediaEntry> {
        val projection = (listOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DATA,
        ) + if (video) listOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT) else emptyList()).toTypedArray()
        val out = ArrayList<MediaEntry>()
        try {
            resolver.query(table, projection, null, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iDur = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
                val iAdd = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iPath = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val iData = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                val iW = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val iH = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                while (c.moveToNext()) {
                    val path = c.getString(iPath).orEmpty()
                    out += MediaEntry(
                        uri = ContentUris.withAppendedId(table, c.getLong(iId)).toString(),
                        title = c.getString(iName).orEmpty(),
                        folderKey = path,
                        folderName = c.getString(iBucket).orEmpty(),
                        durationMs = c.getLong(iDur),
                        dateAddedSec = c.getLong(iAdd),
                        sizeBytes = c.getLong(iSize),
                        isVideo = video,
                        width = if (iW >= 0) c.getInt(iW) else 0,
                        height = if (iH >= 0) c.getInt(iH) else 0,
                        dataPath = if (iData >= 0) c.getString(iData).orEmpty() else "",
                    )
                }
            }
        } catch (e: SecurityException) {
            // Recht fehlt: leere Liste, die Oberfläche fragt das Recht ab.
        }
        return out
    }
}
