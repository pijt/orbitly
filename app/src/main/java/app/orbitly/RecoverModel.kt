package app.orbitly

import java.io.Closeable

/**
 * Gemeinsame Typen der Datei-Wiederherstellung. Reines Kotlin, ohne Android.
 * Grundsatz: Auf den Datenträger, der durchsucht wird, wird nie geschrieben. Deshalb kennt [RecBlockSource] kein Schreiben.
 */
interface RecBlockSource : Closeable {
    val name: String
    val sizeBytes: Long
    val sectorSize: Int

    /**
     * Liest ab [offset] bis zu [length] Bytes nach [buffer] (ab [bufferOffset]); beliebige Grenzen erlaubt.
     * Gibt die gelesene Anzahl zurück, -1 am Ende. Unlesbare Sektoren werfen [java.io.IOException].
     */
    fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int
}

enum class RecKind(val label: String) {
    IMAGE("Bilder"),
    VIDEO("Videos"),
    AUDIO("Audio"),
    DOCUMENT("Dokumente"),
    ARCHIVE("Archive"),
    OTHER("Sonstige"),
}

/** Woher ein Fund stammt. */
enum class RecOrigin(val label: String) {
    /** Gelöschter Eintrag im Dateisystem: Name und Größe sind bekannt. */
    DELETED_ENTRY("Gelöschter Eintrag"),

    /** Am Dateiinhalt erkannt: kein Name, kein Ordner. */
    CARVED("Am Inhalt erkannt"),

    /** Noch vorhandene Datei, z. B. System-Papierkorb oder Vorschaubild. */
    LEFTOVER("Auffindbarer Rest"),
}

/** Einschätzung, keine Garantie: Erst das Öffnen der geretteten Datei zeigt, ob sie heil ist. */
enum class RecQuality(val label: String) {
    GOOD("Vermutlich vollständig"),
    PARTIAL("Vermutlich beschädigt"),
    UNKNOWN("Ungewiss"),
}

/** Zusammenhängender Abschnitt auf der Quelle, in Bytes ab deren Anfang. */
data class RecExtent(val offset: Long, val length: Long)

sealed interface RecLocation {
    data class Extents(val list: List<RecExtent>) : RecLocation
    data class ContentUri(val uri: String) : RecLocation
    data class FilePath(val path: String) : RecLocation

    /** Datei, die nur über Shizuku lesbar ist (z. B. unter Android/data). Lesen über [RecShell.copyTo]. */
    data class ShellPath(val path: String) : RecLocation
}

data class RecFound(
    /** Eindeutig innerhalb einer Suche und stabil für dieselbe Fundstelle. */
    val id: String,
    /** Bekannter Name oder null (dann vergibt die Oberfläche einen). */
    val name: String?,
    /** Endung ohne Punkt, klein geschrieben. */
    val extension: String,
    val kind: RecKind,
    val sizeBytes: Long,
    val origin: RecOrigin,
    val quality: RecQuality,
    val location: RecLocation,
    /** Früherer Ordner, falls bekannt. */
    val folder: String? = null,
    val modifiedAt: Long? = null,
    /** Kurzer Hinweis für Menschen, z. B. „Nur ein Vorschaubild in kleiner Größe“. */
    val note: String? = null,
)

interface RecSink {
    val isCancelled: Boolean
    fun found(item: RecFound)

    /** [total] kleiner oder gleich 0 bedeutet unbekannt. */
    fun progress(done: Long, total: Long)

    /** Abschnitt war nicht lesbar und wurde übersprungen. */
    fun unreadable(offset: Long, length: Long)
}

/** Durchsucht eine Quelle; blockierend, prüft regelmäßig [RecSink.isCancelled]. */
interface RecScanner {
    fun scan(source: RecBlockSource, sink: RecSink)
}

/** Auswählbare Quelle in der Oberfläche. */
data class RecSourceInfo(
    val id: String,
    val title: String,
    val type: RecSourceType,
    val sizeBytes: Long,
    /** null = nutzbar, sonst der Grund in Alltagssprache samt nächstem Schritt. */
    val blockedReason: String? = null,
)

enum class RecSourceType { USB_STORAGE, SD_CARD_ROOT, IMAGE_FILE }

sealed interface RecOpenResult {
    class Opened(val source: RecBlockSource) : RecOpenResult

    /** Die Systemfrage läuft; nach der Antwort erneut öffnen. */
    data object PermissionRequested : RecOpenResult
    data class Failed(val message: String) : RecOpenResult
}
