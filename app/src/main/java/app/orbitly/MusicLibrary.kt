package app.orbitly

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import java.util.Random

/** Ein Musiktitel aus dem MediaStore (ohne Android-Typen, damit testbar). */
data class MusicTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    /** Titelnummer im Album (0 = unbekannt). */
    val trackNo: Int,
    val durationMs: Long,
    val dateAddedSec: Long,
    val sizeBytes: Long,
    /** Ordnerschlüssel (RELATIVE_PATH), z. B. "Music/Alben/". */
    val folderKey: String,
    val folderName: String,
    /** Dateiname mit Endung (für Sichtbarkeitsregeln); leer, wenn unbekannt. */
    val fileName: String = "",
)

/** Ansichten der Musik-Startseite. */
enum class MusicView(val label: String) {
    RECENT("Zuletzt"),
    TRACKS("Titel"),
    ALBUMS("Alben"),
    ARTISTS("Interpreten"),
    FOLDERS("Ordner"),
    LISTS("Listen"),
}

/** Startansicht: automatisch (Zuletzt, wenn vorhanden, sonst Titel) oder fest. */
enum class MusicStartView(val label: String, val view: MusicView?) {
    AUTO("Automatisch", null),
    RECENT("Zuletzt", MusicView.RECENT),
    TRACKS("Titel", MusicView.TRACKS),
    ALBUMS("Alben", MusicView.ALBUMS),
    ARTISTS("Interpreten", MusicView.ARTISTS),
    FOLDERS("Ordner", MusicView.FOLDERS),
    LISTS("Listen", MusicView.LISTS);

    companion object {
        fun parse(s: String?): MusicStartView = entries.firstOrNull { it.name == s } ?: AUTO
    }
}

enum class MusicSortKey(val label: String) {
    TITLE("Titel"), ARTIST("Interpret"), ALBUM("Album"), DATE("Hinzugefügt"), DURATION("Dauer")
}

data class MusicSort(val key: MusicSortKey = MusicSortKey.TITLE, val ascending: Boolean = true) {
    fun encode(): String = "${key.name}:${if (ascending) "A" else "D"}"

    companion object {
        fun decode(s: String?): MusicSort {
            val parts = s.orEmpty().split(':')
            val k = MusicSortKey.entries.firstOrNull { it.name == parts.getOrNull(0) } ?: MusicSortKey.TITLE
            return MusicSort(k, parts.getOrNull(1) != "D")
        }
    }
}

/** Eine Gruppe (Album, Interpret oder Ordner) mit ihren Titeln. */
data class MusicGroup(val key: String, val title: String, val subtitle: String, val tracks: List<MusicTrack>)

/** Ergebnis beim Öffnen einer gespeicherten Liste: vorhandene Pfade und Zahl der fehlenden Dateien. */
data class ResolvedPaths(val existing: List<String>, val missing: Int)

/** Reine Logik der Musik-Startseite. */
object MusicLogic {
    const val UNKNOWN_ARTIST = "Unbekannter Interpret"
    const val UNKNOWN_ALBUM = "Unbekanntes Album"
    const val VARIOUS_ARTISTS = "Verschiedene Interpreten"
    const val NOTHING_PLAYING = "Nichts in Wiedergabe"

    private val nameCmp = compareBy<String, String>(String.CASE_INSENSITIVE_ORDER) { it }
    private val titleCmp = Comparator<MusicTrack> { a, b -> nameCmp.compare(a.title, b.title) }
    private val uriCmp = compareBy<MusicTrack> { it.uri }

    /** MediaStore liefert "<unknown>" bzw. leer, wenn nichts hinterlegt ist. */
    fun cleanTag(raw: String?, fallback: String): String {
        val t = raw?.trim().orEmpty()
        return if (t.isEmpty() || t.equals("<unknown>", ignoreCase = true)) fallback else t
    }

    /** MediaStore-Titelnummer (z. B. 2005 = CD 2, Titel 5) auf die Nummer in der CD reduzieren. */
    fun trackNumber(raw: Int): Int = if (raw >= 1000) raw % 1000 else raw.coerceAtLeast(0)

    /** Sortiert Titel; bei Gleichstand nach Titel, dann Uri (stabil). */
    fun sortTracks(list: List<MusicTrack>, sort: MusicSort): List<MusicTrack> {
        val base: Comparator<MusicTrack> = when (sort.key) {
            MusicSortKey.TITLE -> titleCmp
            MusicSortKey.ARTIST -> Comparator<MusicTrack> { a, b -> nameCmp.compare(a.artist, b.artist) }.then(titleCmp)
            MusicSortKey.ALBUM -> Comparator<MusicTrack> { a, b -> nameCmp.compare(a.album, b.album) }
                .then(compareBy<MusicTrack> { it.trackNo }).then(titleCmp)
            MusicSortKey.DATE -> compareBy<MusicTrack> { it.dateAddedSec }.then(titleCmp)
            MusicSortKey.DURATION -> compareBy<MusicTrack> { it.durationMs }.then(titleCmp)
        }
        val ordered = if (sort.ascending) base else base.reversed()
        return list.sortedWith(ordered.then(uriCmp))
    }

    /** Alle Wörter der Eingabe müssen in Titel, Interpret oder Album vorkommen (Groß-/Kleinschreibung egal); leer = alles. */
    fun filter(list: List<MusicTrack>, query: String): List<MusicTrack> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return list
        return list.filter { t ->
            val hay = (t.title + " " + t.artist + " " + t.album).lowercase()
            words.all { it in hay }
        }
    }

    private fun byName(groups: List<MusicGroup>): List<MusicGroup> =
        groups.sortedWith(Comparator<MusicGroup> { a, b -> nameCmp.compare(a.title, b.title) }.then(compareBy<MusicGroup> { it.key }))

    /** Alben; Titel in Albumreihenfolge. Untertitel: der Interpret, bei mehreren "Verschiedene Interpreten". */
    fun albums(list: List<MusicTrack>): List<MusicGroup> = byName(
        list.groupBy { it.album.lowercase() }.map { (key, ts) ->
            val ordered = ts.sortedWith(compareBy<MusicTrack> { it.trackNo }.then(titleCmp).then(uriCmp))
            val artists = ordered.map { it.artist }.distinct()
            MusicGroup(key, ordered.first().album, if (artists.size == 1) artists[0] else VARIOUS_ARTISTS, ordered)
        }
    )

    fun albumCount(n: Int): String = if (n == 1) "1 Album" else "$n Alben"

    /** Interpreten; Titel nach Album, Titelnummer. */
    fun artists(list: List<MusicTrack>): List<MusicGroup> = byName(
        list.groupBy { it.artist.lowercase() }.map { (key, ts) ->
            val ordered = sortTracks(ts, MusicSort(MusicSortKey.ALBUM))
            MusicGroup(key, ordered.first().artist, albumCount(ordered.map { it.album.lowercase() }.distinct().size), ordered)
        }
    )

    /** Ordner; Titel nach Titel. */
    fun folders(list: List<MusicTrack>): List<MusicGroup> = byName(
        list.groupBy { it.folderKey }.map { (key, ts) ->
            val name = ts.first().folderName.ifBlank { key.trimEnd('/').substringAfterLast('/').ifBlank { "Ohne Ordner" } }
            MusicGroup(key, name, key.trimEnd('/'), sortTracks(ts, MusicSort()))
        }
    )

    /** "3 Titel · 12:05"; Gesamtdauer entfällt, wenn sie unbekannt ist. */
    fun countLine(tracks: List<MusicTrack>): String {
        val total = tracks.sumOf { it.durationMs.coerceAtLeast(0L) }
        val n = if (tracks.size == 1) "1 Titel" else "${tracks.size} Titel"
        return if (total > 0) "$n · ${MediaLibrary.formatDuration(total)}" else n
    }

    /** Zweite Zeile eines Titels: "Interpret · Album" (gleiche Teile nur einmal). */
    fun trackSubtitle(t: MusicTrack): String = listOf(t.artist, t.album).distinct().joinToString(" · ")

    /** Wort zum Zustand des aktuellen Titels (Liste und Mini-Player). */
    fun stateWord(playing: Boolean): String = if (playing) "Läuft gerade" else "Pausiert"

    /** Zweite Zeile in der Liste; beim aktuellen Titel steht der Zustand davor. [playing] = null: nicht der aktuelle Titel. */
    fun withState(subtitle: String?, playing: Boolean?): String =
        listOfNotNull(playing?.let { stateWord(it) }, subtitle?.takeIf { it.isNotBlank() }).joinToString(" · ")

    /** Hinweis, wenn Dateien einer gespeicherten Liste fehlen. */
    fun missingText(missing: Int): String =
        if (missing == 1) "1 Datei der Liste fehlt und wird übersprungen."
        else "$missing Dateien der Liste fehlen und werden übersprungen."

    /** Zufällige Reihenfolge; mit festem [random] reproduzierbar. */
    fun shuffled(list: List<MusicTrack>, random: Random = Random()): List<MusicTrack> =
        list.toMutableList().also { java.util.Collections.shuffle(it, random) }

    /** Ab [index] abspielen: Liste und Startindex; bei Zufall zuerst der angetippte Titel, dann der Rest gemischt. */
    fun playRequest(list: List<MusicTrack>, index: Int, shuffle: Boolean, random: Random = Random()): Pair<List<MusicTrack>, Int>? {
        if (list.isEmpty()) return null
        val i = index.coerceIn(0, list.lastIndex)
        if (!shuffle) return list to i
        val rest = shuffled(list.filterIndexed { n, _ -> n != i }, random)
        return (listOf(list[i]) + rest) to 0
    }

    /** Startansicht laut Einstellung; "Automatisch": Zuletzt, wenn es Einträge gibt, sonst Titel. */
    fun startView(pref: MusicStartView, hasRecents: Boolean): MusicView =
        pref.view ?: if (hasRecents) MusicView.RECENT else MusicView.TRACKS

    /** Gespeicherte Liste: Pfade, die es noch gibt, und Anzahl der fehlenden. */
    fun resolvePaths(paths: List<String>, exists: (String) -> Boolean): ResolvedPaths {
        val ok = paths.filter(exists)
        return ResolvedPaths(ok, paths.size - ok.size)
    }

    /** Anzeigetitel im Mini-Player: Metadaten-Titel, sonst Titel aus der Bibliothek, sonst aus der Uri. */
    fun miniTitle(metaTitle: String?, uri: String?, known: Map<String, MusicTrack>): String {
        metaTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (uri == null) return NOTHING_PLAYING
        return known[uri]?.title ?: PlayerHomeLogic.titleFromUri(uri)
    }

    fun playLabel(isPlaying: Boolean): String = if (isPlaying) "Pause" else "Wiedergabe"

    /** 0f..1f; unbekannte Dauer = 0f. */
    fun progress(positionMs: Long, durationMs: Long): Float =
        if (durationMs <= 0) 0f else (positionMs.coerceAtLeast(0L).toFloat() / durationMs).coerceIn(0f, 1f)

    /** Sprechtext für Bedienhilfen: "Titel, Interpret, spielt, 1:05 von 4:07". */
    fun miniSpoken(title: String, artist: String?, isPlaying: Boolean, positionMs: Long, durationMs: Long): String {
        val time = if (durationMs > 0) "${MediaLibrary.formatDuration(positionMs)} von ${MediaLibrary.formatDuration(durationMs)}" else null
        return listOfNotNull(title, artist?.takeIf { it.isNotBlank() }, if (isPlaying) "spielt" else "pausiert", time).joinToString(", ")
    }

    /** Welche Liste in der Ansicht gezeigt wird: bei aktiver Suche immer die Titeltreffer. */
    fun showsSearchResults(query: String): Boolean = query.isNotBlank()
}

/** Merkt die Startoptionen der Musik-Startseite (SharedPreferences `musichome`). */
class MusicPrefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("musichome", Context.MODE_PRIVATE)

    var startView: MusicStartView
        get() = MusicStartView.parse(p.getString("start_view", null))
        set(v) { p.edit().putString("start_view", v.name).apply() }

    var sort: MusicSort
        get() = MusicSort.decode(p.getString("sort", null))
        set(v) { p.edit().putString("sort", v.encode()).apply() }

    /** true = „Alle abspielen“ und Antippen eines Titels mischen den Rest der Liste. */
    var shuffle: Boolean
        get() = p.getBoolean("shuffle", false)
        set(v) { p.edit().putBoolean("shuffle", v).apply() }
}

/** MediaStore-Abfrage der Audiodateien. */
object MusicQuery {
    /** Liest Musik (ohne Klingeltöne, Benachrichtigungen, Wecker). Ohne Medienrecht: leere Liste. */
    fun query(resolver: ContentResolver): List<MusicTrack> {
        val table = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.BUCKET_DISPLAY_NAME,
        )
        val selection = "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND ${MediaStore.Audio.Media.IS_ALARM} = 0"
        val out = ArrayList<MusicTrack>()
        try {
            resolver.query(table, projection, selection, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iTrack = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iAdd = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val iPath = c.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.Audio.Media.BUCKET_DISPLAY_NAME)
                while (c.moveToNext()) {
                    val name = c.getString(iName).orEmpty()
                    out += MusicTrack(
                        uri = ContentUris.withAppendedId(table, c.getLong(iId)).toString(),
                        title = c.getString(iTitle)?.trim()?.takeIf { it.isNotEmpty() } ?: name.substringBeforeLast('.'),
                        artist = MusicLogic.cleanTag(c.getString(iArtist), MusicLogic.UNKNOWN_ARTIST),
                        album = MusicLogic.cleanTag(c.getString(iAlbum), MusicLogic.UNKNOWN_ALBUM),
                        trackNo = MusicLogic.trackNumber(c.getInt(iTrack)),
                        durationMs = c.getLong(iDur),
                        dateAddedSec = c.getLong(iAdd),
                        sizeBytes = c.getLong(iSize),
                        folderKey = c.getString(iPath).orEmpty(),
                        folderName = c.getString(iBucket).orEmpty(),
                        fileName = name,
                    )
                }
            }
        } catch (e: SecurityException) {
            // Recht fehlt: leere Liste, die Oberfläche fragt das Recht ab.
        }
        return out.filterNot { HideRules.isHiddenMedia(it.folderKey, it.fileName) }
    }
}
