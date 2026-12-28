package app.orbitly

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Reine Logik der Sicherung: Prefs-Dateien (Name -> Schlüssel -> Wert) <-> JSON. */
object BackupLogic {
    const val VERSION = 1
    val excludedPrefixes = listOf("com.google", "androidx", "WebView", "mlkit", "com.android")

    class InvalidBackup(message: String) : Exception(message)

    /** Dateiname ohne ".xml" gehört zur App (nicht zu einer Fremdbibliothek). */
    fun isAppPrefs(name: String): Boolean =
        name.isNotEmpty() && '/' !in name && excludedPrefixes.none { name.startsWith(it) }

    fun fileToPrefsName(fileName: String): String? =
        if (fileName.endsWith(".xml")) fileName.removeSuffix(".xml").takeIf { isAppPrefs(it) } else null

    fun suggestedName(date: String) = "orbitly-sicherung-$date.json"

    fun toJson(prefs: Map<String, Map<String, Any?>>, createdAt: Long): String {
        val files = JSONObject()
        for ((file, values) in prefs.toSortedMap()) {
            val o = JSONObject()
            for ((key, v) in values.toSortedMap()) {
                val e = JSONObject()
                when (v) {
                    is String -> e.put("t", "string").put("v", v)
                    is Int -> e.put("t", "int").put("v", v)
                    is Long -> e.put("t", "long").put("v", v)
                    is Float -> e.put("t", "float").put("v", v.toDouble())
                    is Boolean -> e.put("t", "boolean").put("v", v)
                    is Set<*> -> e.put("t", "stringset").put("v", JSONArray(v.map { it.toString() }.sorted()))
                    else -> continue
                }
                o.put(key, e)
            }
            files.put(file, o)
        }
        return JSONObject().put("version", VERSION).put("app", "app.orbitly")
            .put("created", createdAt).put("prefs", files).toString(2)
    }

    /** Liest eine Sicherung; wirft [InvalidBackup] mit deutscher Meldung. */
    fun parse(json: String): Map<String, Map<String, Any>> {
        try {
            val root = JSONObject(json)
            if (!root.has("version") || !root.has("prefs")) throw InvalidBackup("Das ist keine Sicherung von Orbitly. Wähle eine Datei, deren Name mit „orbitly-sicherung“ beginnt.")
            if (root.optInt("version", -1) != VERSION) throw InvalidBackup("Diese Sicherung stammt aus einer anderen Version von Orbitly und kann hier nicht gelesen werden.")
            val files = root.getJSONObject("prefs")
            val out = LinkedHashMap<String, Map<String, Any>>()
            for (file in files.keys()) {
                if (!isAppPrefs(file)) throw InvalidBackup("Die Sicherung ist beschädigt und wurde nicht übernommen (sie enthält einen ungültigen Dateinamen).")
                val o = files.getJSONObject(file)
                val values = LinkedHashMap<String, Any>()
                for (key in o.keys()) {
                    val e = o.getJSONObject(key)
                    values[key] = when (e.getString("t")) {
                        "string" -> e.getString("v")
                        "int" -> e.getInt("v")
                        "long" -> e.getLong("v")
                        "float" -> e.getDouble("v").toFloat()
                        "boolean" -> e.getBoolean("v")
                        "stringset" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                        else -> throw InvalidBackup("Die Sicherung ist beschädigt und wurde nicht übernommen (unbekannter Werttyp).")
                    }
                }
                out[file] = values
            }
            return out
        } catch (e: JSONException) {
            throw InvalidBackup("Die Datei ist keine gültige Sicherung oder sie ist beschädigt. Wähle eine Datei, deren Name mit „orbitly-sicherung“ beginnt.")
        }
    }
}
