package app.orbitly

/** Eingabeprüfung für den Namensdialog ([NameDialog]), ohne Android. */
object FopNames {
    private const val MAX_BYTES = 255
    private const val RISKY = "\\:*?\"<>|"

    /** Grund, warum der Name nicht geht, oder null. */
    fun problem(name: String): String? {
        val clean = name.trim()
        return when {
            clean.isEmpty() -> "Bitte einen Namen eingeben."
            clean == "." || clean == ".." -> "Dieser Name ist nicht erlaubt."
            '/' in clean -> "Der Schrägstrich / ist in Namen nicht erlaubt."
            clean.any { it.isISOControl() } -> "Der Name enthält ein unsichtbares Zeichen, das nicht erlaubt ist."
            clean.toByteArray(Charsets.UTF_8).size > MAX_BYTES -> "Der Name ist zu lang."
            else -> null
        }
    }

    /** Hinweis, der das Speichern nicht verhindert, oder null. [keepExtension]: beim Umbenennen auf die Endung achten. */
    fun hint(old: String, new: String, keepExtension: Boolean): String? {
        val clean = new.trim()
        val risky = clean.filter { it in RISKY && it !in old }.toSet()
        val oldExt = extension(old)
        return when {
            keepExtension && oldExt.isNotEmpty() && !extension(clean).equals(oldExt, ignoreCase = true) ->
                "Die Endung .$oldExt fehlt oder ist geändert. Die Datei lässt sich dann vielleicht nicht mehr öffnen."
            risky.isNotEmpty() -> "Zeichen wie ${risky.joinToString(" ")} gehen auf manchen Speicherkarten nicht."
            clean.startsWith(".") && !old.startsWith(".") -> "Namen mit einem Punkt am Anfang sind normalerweise ausgeblendet."
            else -> null
        }
    }

    /** Ende des Namensteils ohne Endung (für die Vorauswahl beim Umbenennen). */
    fun stemEnd(name: String): Int {
        val ext = extension(name)
        return if (ext.isEmpty()) name.length else name.length - ext.length - 1
    }

    /** Endung ohne Punkt; leer, wenn der Teil hinter dem letzten Punkt nicht wie eine Endung aussieht (z. B. "Version 1.2"). */
    internal fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return ""
        val ext = name.substring(dot + 1)
        val looksLikeExt = ext.length in 1..8 && ext.all { it.isLetterOrDigit() } && ext.any { it.isLetter() }
        return if (looksLikeExt) ext else ""
    }
}
