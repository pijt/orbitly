package app.orbitly

import java.net.URI

/** Eine Qualitätsstufe einer Master-Playlist. */
data class HlsVariant(val url: String, val bandwidth: Long)

/** Ein Medien-Segment; [url] ist bereits gegen die Playlist-Adresse aufgelöst. */
data class HlsSegment(val url: String, val hasByteRange: Boolean)

/** Ergebnis von [HlsPlaylist.parse]. */
sealed class HlsParsed {
    /** Master-Playlist mit Qualitätsstufen. */
    data class Master(val variants: List<HlsVariant>) : HlsParsed()

    /**
     * Medien-Playlist. [encryptedMethod] ist die Verschlüsselung (z. B. AES-128), null = unverschlüsselt.
     * [initUrl] ist das Initialisierungssegment (fMP4, EXT-X-MAP). [ended] = EXT-X-ENDLIST (kein Live-Stream).
     */
    data class Media(
        val segments: List<HlsSegment>,
        val encryptedMethod: String?,
        val initUrl: String?,
        val ended: Boolean,
    ) : HlsParsed()

    /** Kein HLS-Inhalt. */
    object Invalid : HlsParsed()
}

/** Reine Auswertung von m3u8-Playlisten (ohne Android, ohne Netz). */
object HlsPlaylist {
    /** Adresse sieht nach HLS aus (Pfad endet auf .m3u8, Abfrage und Anker werden ignoriert). */
    fun isHlsUrl(url: String): Boolean =
        url.substringBefore('#').substringBefore('?').endsWith(".m3u8", ignoreCase = true)

    /** Löst [ref] gegen [base] auf. Gibt null zurück, wenn die Adresse unbrauchbar ist. */
    fun resolve(base: String, ref: String): String? {
        val r = ref.trim()
        if (r.isEmpty()) return null
        return try {
            URI(base.trim()).resolve(URI(r.replace(" ", "%20"))).toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun attr(line: String, name: String): String? {
        val m = Regex("""(?:^|[:,])$name=("([^"]*)"|[^,]*)""").find(line) ?: return null
        return m.groupValues[2].ifEmpty { m.groupValues[1].trim('"') }
    }

    fun parse(text: String, baseUrl: String): HlsParsed {
        val lines = text.removePrefix("﻿").lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.firstOrNull() != "#EXTM3U") return HlsParsed.Invalid
        val variants = ArrayList<HlsVariant>()
        val segments = ArrayList<HlsSegment>()
        var method: String? = null
        var initUrl: String? = null
        var ended = false
        var pendingBandwidth: Long? = null
        var pendingByteRange = false
        for (line in lines) {
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> pendingBandwidth = attr(line, "BANDWIDTH")?.toLongOrNull() ?: 0L
                line.startsWith("#EXT-X-KEY") -> {
                    val m = attr(line, "METHOD")?.uppercase()
                    if (m != null && m != "NONE") method = m
                }
                line.startsWith("#EXT-X-MAP") -> initUrl = attr(line, "URI")?.let { resolve(baseUrl, it) }
                line.startsWith("#EXT-X-BYTERANGE") -> pendingByteRange = true
                line.startsWith("#EXT-X-ENDLIST") -> ended = true
                line.startsWith("#") -> Unit
                else -> {
                    val abs = resolve(baseUrl, line)
                    if (abs != null) {
                        if (pendingBandwidth != null) variants.add(HlsVariant(abs, pendingBandwidth))
                        else segments.add(HlsSegment(abs, pendingByteRange))
                    }
                    pendingBandwidth = null
                    pendingByteRange = false
                }
            }
        }
        if (variants.isNotEmpty()) return HlsParsed.Master(variants)
        if (segments.isEmpty()) return HlsParsed.Invalid
        return HlsParsed.Media(segments, method, initUrl, ended)
    }

    /** Wählt die Stufe mit der höchsten Bandbreite. */
    fun best(variants: List<HlsVariant>): HlsVariant? = variants.maxByOrNull { it.bandwidth }

    /** Dateiname der Ausgabe: Endung .m3u8 (oder andere) weg, dann .ts bzw. .mp4 (fMP4). */
    fun outputName(rawName: String, fragmentedMp4: Boolean): String {
        var n = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
        val i = n.lowercase().indexOf(".m3u8")
        n = if (i > 0) n.substring(0, i) else n.substringBeforeLast('.', n)
        if (n.isBlank()) n = "stream"
        return n + if (fragmentedMp4) ".mp4" else ".ts"
    }

    const val MSG_ENCRYPTED = "Dieses Video ist verschlüsselt und kann nicht heruntergeladen werden."
    const val MSG_LIVE = "Das ist eine laufende Live-Übertragung. Sie kann nicht heruntergeladen werden."
    const val MSG_BYTERANGE = "Dieses Video liegt in einer Form vor, die die App nicht herunterladen kann."
    const val MSG_INVALID = "Unter dieser Adresse wurde kein Video gefunden. Bitte die Seite neu laden und noch einmal versuchen."
    const val MAX_SEGMENTS = 20_000
}
