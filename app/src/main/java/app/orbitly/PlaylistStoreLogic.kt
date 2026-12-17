package app.orbitly

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Eine gespeicherte, benannte Wiedergabeliste (nur Pfade, keine Dateien). */
data class SavedPlaylist(val name: String, val paths: List<String>)

/** Ergebnis einer Listen-Änderung: neue Listen oder eine Fehlermeldung (dann bleibt [lists] unverändert). */
data class PlaylistChange(val lists: List<SavedPlaylist>, val error: String? = null)

/** Ergebnis eines m3u/m3u8-Imports: übernommene Pfade und Anzahl der übersprungenen Zeilen (URLs, relative Pfade ohne Basis). */
data class M3uImport(val paths: List<String>, val skipped: Int)

/** Reine Logik für gespeicherte Wiedergabelisten, JSON und m3u/m3u8. Fasst nie Dateien auf der Platte an. */
object PlaylistStoreLogic {
    /** Name ohne Rand-Leerzeichen und mit einfachen Leerzeichen; null, wenn leer. */
    fun cleanName(raw: String): String? =
        raw.trim().replace(Regex("\\s+"), " ").ifEmpty { null }

    private fun same(a: String, b: String) = a.equals(b, ignoreCase = true)

    /** Speichert [paths] unter [rawName]; ein vorhandener Name (ohne Beachtung der Groß-/Kleinschreibung) wird überschrieben. */
    fun save(lists: List<SavedPlaylist>, rawName: String, paths: List<String>): PlaylistChange {
        val name = cleanName(rawName) ?: return PlaylistChange(lists, "Der Name ist leer.")
        val entry = SavedPlaylist(name, paths.toList())
        val i = lists.indexOfFirst { same(it.name, name) }
        return PlaylistChange(if (i >= 0) lists.toMutableList().also { it[i] = entry } else lists + entry)
    }

    /** Benennt [oldName] in [rawNew] um; Fehler bei leerem Namen, unbekannter Liste oder bereits vergebenem Namen. */
    fun rename(lists: List<SavedPlaylist>, oldName: String, rawNew: String): PlaylistChange {
        val name = cleanName(rawNew) ?: return PlaylistChange(lists, "Der Name ist leer.")
        val i = lists.indexOfFirst { it.name == oldName }
        if (i < 0) return PlaylistChange(lists, "Die Liste gibt es nicht mehr.")
        if (lists.indices.any { it != i && same(lists[it].name, name) }) {
            return PlaylistChange(lists, "Der Name „$name“ ist schon vergeben.")
        }
        return PlaylistChange(lists.toMutableList().also { it[i] = it[i].copy(name = name) })
    }

    /** Löscht die Liste [name] (nur aus dem Speicher der App; Mediendateien bleiben). */
    fun delete(lists: List<SavedPlaylist>, name: String): List<SavedPlaylist> = lists.filter { it.name != name }

    fun toJson(lists: List<SavedPlaylist>): String {
        val arr = JSONArray()
        lists.forEach { l ->
            arr.put(JSONObject().put("name", l.name).put("paths", JSONArray(l.paths)))
        }
        return JSONObject().put("version", 1).put("playlists", arr).toString()
    }

    /** Liest [text]; bei kaputtem JSON leere Liste. Doppelte oder leere Namen werden übersprungen. */
    fun fromJson(text: String): List<SavedPlaylist> {
        val out = ArrayList<SavedPlaylist>()
        try {
            val arr = JSONObject(text).optJSONArray("playlists") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = cleanName(o.optString("name", "")) ?: continue
                if (out.any { same(it.name, name) }) continue
                val p = o.optJSONArray("paths")
                val paths = if (p == null) emptyList() else (0 until p.length()).mapNotNull { p.optString(it, "").ifEmpty { null } }
                out.add(SavedPlaylist(name, paths))
            }
        } catch (_: JSONException) {
            return emptyList()
        }
        return out
    }

    /** m3u8-Text (UTF-8): "#EXTM3U", je Eintrag "#EXTINF:-1,Dateiname" und der Pfad. */
    fun toM3u(paths: List<String>): String = buildString {
        append("#EXTM3U\n")
        paths.forEach { p ->
            append("#EXTINF:-1,").append(p.substringAfterLast('/')).append('\n')
            append(p).append('\n')
        }
    }

    /**
     * Liest m3u/m3u8. Kommentare (#…) und leere Zeilen entfallen. Übernommen werden absolute Pfade und file://-Uris;
     * relative Pfade nur mit [baseDir]; alles andere (z. B. http://) zählt als übersprungen.
     */
    fun parseM3u(text: String, baseDir: String? = null): M3uImport {
        val paths = ArrayList<String>()
        var skipped = 0
        text.removePrefix("﻿").lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
            val p = when {
                line.startsWith("file://") -> java.net.URLDecoder.decode(line.removePrefix("file://").replace("+", "%2B"), "UTF-8")
                line.contains("://") -> null
                line.startsWith("/") -> line
                baseDir != null -> baseDir.trimEnd('/') + "/" + line
                else -> null
            }
            if (p == null) skipped++ else paths.add(p)
        }
        return M3uImport(paths, skipped)
    }

    /** Dateiname für den Export: Name ohne unzulässige Zeichen + ".m3u8". */
    fun exportFileName(rawName: String): String {
        val base = (cleanName(rawName) ?: "Wiedergabeliste").replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return "$base.m3u8"
    }
}
