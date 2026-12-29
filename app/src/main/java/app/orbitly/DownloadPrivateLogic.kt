package app.orbitly

/** Downloads aus dem Privat-Modus: Benachrichtigungen ohne Dateinamen (ohne Android, testbar). */
object DownloadPrivateLogic {
    /** Titel statt des Dateinamens; verrät auch nicht, dass der Privat-Modus an ist. */
    const val TITLE = "Download"

    private val quotedStart = Regex("^„[^“]*“")
    private val quoted = Regex(" ?„[^“]*“")

    fun isNeutral(title: String): Boolean = title == TITLE

    /** Titel in der Download-Liste: Im Privat-Modus darf dort der echte Name stehen, sonst bleibt es beim neutralen. */
    fun listTitle(title: String, fileName: String?, privateActive: Boolean): String =
        if (isNeutral(title) && privateActive && !fileName.isNullOrBlank()) fileName else title

    /** Ergebnistext ohne Datei- und Ordnernamen. */
    fun message(text: String, failed: Boolean, fileName: String): String {
        if (!failed) return "Heruntergeladen"
        val clean = text.replace(quotedStart, "Die Datei").replace(quoted, "")
        // Der Name kann selbst Anführungszeichen enthalten oder ohne sie im Text stehen.
        val stem = fileName.substringBeforeLast('.').ifBlank { fileName }
        return if (stem.length >= 3 && clean.contains(stem, ignoreCase = true)) "Download fehlgeschlagen." else clean
    }

    /** Dieselbe Arbeit, aber Fortschritt und Ergebnis nennen keinen Namen. Der Zielpfad (payload) bleibt für „Öffnen“. */
    fun withoutNames(fileName: String, work: JobWork): JobWork = { ctx ->
        val quiet = JobContext(
            id = ctx.id,
            sink = { p -> ctx.report(p.copy(current = "")) },
            cancelledFlag = { ctx.isCancelled },
            clock = { System.currentTimeMillis() },
        )
        val r = work(quiet)
        JobOutcome(
            message = message(r.message, r.failed, fileName),
            errors = r.errors.map { message(it, true, fileName) },
            payload = r.payload,
            failed = r.failed,
        )
    }
}
