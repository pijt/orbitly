package app.orbitly

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ein Bild oder Video der Galerie. [entry] ist dasselbe Modell wie in der Medienbibliothek (für [MediaFolderFilter]). */
data class GalleryItem(val entry: MediaEntry, val isImage: Boolean) {
    val uri: String get() = entry.uri
    val name: String get() = entry.title
}

/** Ein Album = ein Ordner. [items] ist schon sortiert, das erste Medium ist das Titelbild. */
data class GalleryAlbum(val key: String, val name: String, val items: List<GalleryItem>) {
    val cover: GalleryItem get() = items.first()
    val imageCount: Int get() = items.count { it.isImage }
    val videoCount: Int get() = items.count { !it.isImage }
}

/** Ansichten der Galerie. Als Startansicht sind nur [ALBUMS] und [ALL] wählbar. */
enum class GalleryView(val label: String) { ALBUMS("Alben"), ALL("Alle"), RECENT("Zuletzt") }

/** Reine Logik der Galerie (ohne Android-Typen, testbar). */
object GalleryLogic {
    /** „Zuletzt“ zeigt die zuletzt hinzugefügten bzw. aufgenommenen Medien, höchstens so viele. */
    const val RECENT_MAX = 60

    /** Mindestbreite einer Kachel; die Spaltenzahl ergibt sich aus der Bildschirmbreite. */
    const val CELL_MIN_DP = 104

    /** Obergrenze der Bilderliste, die mit dem Intent an den Betrachter geht (Intent-Größe). */
    const val MAX_SIBLINGS = 1500

    /** Erlaubte Sortierschlüssel der Galerie. */
    val SORT_KEYS = listOf(MediaSortKey.DATE, MediaSortKey.NAME, MediaSortKey.SIZE)

    /** Standard: neueste zuerst. */
    val DEFAULT_SORT = MediaSort(MediaSortKey.DATE, ascending = false)

    /** Wendet Einbeziehen/Ausschließen/„versteckte zeigen“ der Ordner-Filter-Einstellung an. */
    fun applyFilter(items: List<GalleryItem>, cfg: FolderFilterConfig): List<GalleryItem> {
        val kept = MediaFolderFilter.apply(items.map { it.entry }, cfg).map { it.uri }.toHashSet()
        return items.filter { it.uri in kept }
    }

    /** Sortiert nach [sort]; bei Gleichstand nach Name. */
    fun sortItems(items: List<GalleryItem>, sort: MediaSort): List<GalleryItem> {
        val byUri = items.associateBy { it.uri }
        return MediaLibrary.sortEntries(items.map { it.entry }, sort).mapNotNull { byUri[it.uri] }
    }

    /** Gruppiert nach Ordner. Medien je Album und die Alben selbst werden nach [sort] geordnet (Name, neuestes Medium, Gesamtgröße). */
    fun albums(items: List<GalleryItem>, sort: MediaSort): List<GalleryAlbum> {
        val groups = items.groupBy { it.entry.folderKey }.map { (key, list) ->
            val name = list.first().entry.folderName
                .ifBlank { key.trimEnd('/').substringAfterLast('/').ifBlank { "Ohne Ordner" } }
            GalleryAlbum(key, name, sortItems(list, sort))
        }
        val nameCmp = compareBy<GalleryAlbum, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        val base: Comparator<GalleryAlbum> = when (sort.key) {
            MediaSortKey.DATE -> compareBy<GalleryAlbum> { a -> a.items.maxOf { it.entry.dateAddedSec } }.then(nameCmp)
            MediaSortKey.SIZE -> compareBy<GalleryAlbum> { a -> a.items.sumOf { it.entry.sizeBytes } }.then(nameCmp)
            else -> nameCmp
        }
        return groups.sortedWith(if (sort.ascending) base else base.reversed())
    }

    /** Die zuletzt hinzugefügten Medien, neueste zuerst, höchstens [max]. */
    fun recent(items: List<GalleryItem>, max: Int = RECENT_MAX): List<GalleryItem> =
        sortItems(items, DEFAULT_SORT).take(max)

    /** Medien einer Ansicht; [albumKey] gesetzt = Inhalt dieses Albums (unbekannter Schlüssel = leer). */
    fun itemsFor(view: GalleryView, items: List<GalleryItem>, sort: MediaSort, albumKey: String? = null): List<GalleryItem> = when {
        albumKey != null -> albums(items, sort).firstOrNull { it.key == albumKey }?.items.orEmpty()
        view == GalleryView.RECENT -> recent(items)
        else -> sortItems(items, sort)
    }

    /**
     * Bilder, zwischen denen der Betrachter wischt: die Bilder der sichtbaren Liste in deren Reihenfolge (Videos entfallen).
     * Bei mehr als [max] Bildern ein Fenster um [tapped], damit der Intent klein bleibt.
     * Rückgabe: Uri-Strings und Index des angetippten Bildes darin.
     */
    fun viewerSiblings(visible: List<GalleryItem>, tapped: GalleryItem, max: Int = MAX_SIBLINGS): Pair<List<String>, Int> {
        val images = visible.filter { it.isImage }.map { it.uri }
        val idx = images.indexOf(tapped.uri)
        if (idx < 0) return listOf(tapped.uri) to 0
        if (images.size <= max) return images to idx
        val from = (idx - max / 2).coerceIn(0, images.size - max)
        return images.subList(from, from + max) to (idx - from)
    }

    /** Videos der sichtbaren Liste für den Player und der Startindex des angetippten Videos. */
    fun playerList(visible: List<GalleryItem>, tapped: GalleryItem): Pair<List<String>, Int> {
        val videos = visible.filter { !it.isImage }.map { it.uri }
        val idx = videos.indexOf(tapped.uri)
        return if (idx < 0) listOf(tapped.uri) to 0 else videos to idx
    }

    // --- Mehrfachauswahl ---

    fun toggle(selected: Set<String>, uri: String): Set<String> = if (uri in selected) selected - uri else selected + uri

    fun selectAll(visible: List<GalleryItem>): Set<String> = visible.map { it.uri }.toSet()

    /** Nach einem Neuladen nur Auswahl behalten, die es noch gibt. */
    fun pruneSelection(selected: Set<String>, items: List<GalleryItem>): Set<String> {
        val all = items.map { it.uri }.toHashSet()
        return selected.filter { it in all }.toSet()
    }

    /** MIME-Typ fürs Teilen: nur Bilder, nur Videos oder gemischt. */
    fun shareMime(items: List<GalleryItem>): String = when {
        items.isNotEmpty() && items.all { it.isImage } -> "image/*"
        items.isNotEmpty() && items.none { it.isImage } -> "video/*"
        else -> "*/*"
    }

    fun deleteTitle(count: Int): String = if (count == 1) "1 Datei löschen?" else "$count Dateien löschen?"

    fun deleteMessage(items: List<GalleryItem>, trash: Boolean): String = deleteText(names = items.map { it.name }, trash = trash)

    /** Text der Rückfrage; [trash] = die Dateien kommen in den System-Papierkorb und sind nicht sofort endgültig weg. */
    fun deleteText(names: List<String>, trash: Boolean): String {
        val shown = names.take(3).joinToString(", ")
        val more = if (names.size > 3) " und ${names.size - 3} weitere" else ""
        val one = names.size == 1
        return if (trash) {
            "$shown$more ${if (one) "kommt" else "kommen"} in den Papierkorb des Geräts. " +
                "„Rückgängig“ holt ${if (one) "die Datei" else "die Dateien"} direkt danach zurück. Android leert den Papierkorb nach einiger Zeit von selbst."
        } else {
            "$shown$more ${if (one) "wird" else "werden"} vom Gerät gelöscht. Das lässt sich nicht rückgängig machen."
        }
    }

    private fun files(n: Int) = if (n == 1) "1 Datei" else "$n Dateien"

    /** Rückmeldung nach dem Löschen; [cancelled] = die Rückfrage des Systems wurde abgelehnt, [trash] = in den Papierkorb gelegt. */
    fun deleteResult(deleted: Int, failed: Int, cancelled: Boolean = false, trash: Boolean = false): String {
        val done = if (deleted > 0) "${files(deleted)} ${if (trash) "in den Papierkorb gelegt" else "gelöscht"}." else ""
        val rest = when {
            failed <= 0 -> ""
            cancelled -> "Löschen abgebrochen, ${files(failed)} bleib${if (failed == 1) "t" else "en"} erhalten."
            else -> "${files(failed)} ${if (failed == 1) "konnte" else "konnten"} nicht gelöscht werden. Versuche es im Dateimanager."
        }
        return listOf(done, rest).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** Rückmeldung nach „Rückgängig“; [cancelled] = die Rückfrage des Systems wurde abgelehnt. */
    fun restoreResult(restored: Int, failed: Int, cancelled: Boolean = false): String {
        val done = if (restored > 0) "${files(restored)} wiederhergestellt." else ""
        val rest = when {
            failed <= 0 -> ""
            cancelled -> "Wiederherstellen abgebrochen, ${files(failed)} bleib${if (failed == 1) "t" else "en"} im Papierkorb."
            else -> "${files(failed)} ${if (failed == 1) "konnte" else "konnten"} nicht wiederhergestellt werden."
        }
        return listOf(done, rest).filter { it.isNotEmpty() }.joinToString(" ")
    }

    // --- Texte (auch für TalkBack) ---

    fun selectionTitle(count: Int): String = if (count == 1) "1 ausgewählt" else "$count ausgewählt"

    fun countLabel(images: Int, videos: Int): String {
        val parts = ArrayList<String>()
        if (images > 0) parts += if (images == 1) "1 Bild" else "$images Bilder"
        if (videos > 0) parts += if (videos == 1) "1 Video" else "$videos Videos"
        return parts.joinToString(", ")
    }

    fun sortKeyLabel(key: MediaSortKey): String = when (key) {
        MediaSortKey.DATE -> "Datum"
        MediaSortKey.NAME -> "Name"
        MediaSortKey.SIZE -> "Größe"
        else -> key.label
    }

    fun sortLabel(sort: MediaSort): String {
        val key = sortKeyLabel(sort.key)
        val dir = when (sort.key) {
            MediaSortKey.DATE -> if (sort.ascending) "älteste zuerst" else "neueste zuerst"
            MediaSortKey.NAME -> if (sort.ascending) "A–Z" else "Z–A"
            else -> if (sort.ascending) "kleinste zuerst" else "größte zuerst"
        }
        return "$key, $dir"
    }

    /** Wahl desselben Schlüssels kehrt die Richtung um, ein anderer Schlüssel startet mit der üblichen Richtung (Datum/Größe absteigend, Name aufsteigend). */
    fun pickSort(current: MediaSort, key: MediaSortKey): MediaSort =
        if (current.key == key) current.copy(ascending = !current.ascending)
        else MediaSort(key, ascending = key == MediaSortKey.NAME)

    private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d. MMMM yyyy", Locale.GERMANY)

    fun dateLabel(epochSec: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        if (epochSec <= 0) "" else dateFormat.format(Instant.ofEpochSecond(epochSec).atZone(zone))

    /** TalkBack-Text einer Kachel, z. B. „Video, Urlaub.mp4, Dauer 1:05, 3. Mai 2025“. */
    fun itemDescription(item: GalleryItem, zone: ZoneId = ZoneId.systemDefault()): String {
        val e = item.entry
        val parts = ArrayList<String>()
        parts += if (item.isImage) "Bild" else "Video"
        parts += e.title
        if (!item.isImage && e.durationMs > 0) parts += "Dauer ${MediaLibrary.formatDuration(e.durationMs)}"
        dateLabel(e.dateAddedSec, zone).takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(", ")
    }

    fun albumDescription(album: GalleryAlbum): String =
        "Album ${album.name}, ${countLabel(album.imageCount, album.videoCount)}"

    /** Hinweis, wenn nichts angezeigt wird. */
    fun emptyText(view: GalleryView, inAlbum: Boolean, filterActive: Boolean): String = when {
        filterActive -> "Keine Bilder oder Videos in den gewählten Ordnern. Der Ordner-Filter lässt sich in der Medienbibliothek ändern."
        inAlbum -> "Dieses Album ist leer."
        view == GalleryView.RECENT -> "Noch keine Bilder oder Videos."
        else -> "Keine Bilder oder Videos gefunden."
    }

    /** Nächster Schritt unter dem Leer-Text; leer, wenn der Leer-Text ihn schon nennt. */
    fun emptyHint(inAlbum: Boolean, filterActive: Boolean, partialAccess: Boolean): String = when {
        filterActive -> ""
        inAlbum -> "Mit „Zurück“ geht es zu den anderen Alben."
        partialAccess -> "Über „Mehr freigeben“ lassen sich weitere Fotos und Videos auswählen."
        else -> "Neue Fotos und Videos auf diesem Gerät erscheinen hier von selbst."
    }

    /** Gibt es einen aktiven Ordner-Filter (Einbeziehen/Ausschließen)? Versteckte-zeigen allein zählt nicht. */
    fun filterActive(cfg: FolderFilterConfig): Boolean = cfg.includes.isNotEmpty() || cfg.excludes.isNotEmpty()
}
