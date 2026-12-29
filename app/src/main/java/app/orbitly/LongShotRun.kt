package app.orbitly

/** Warum ein langer Screenshot zu Ende ging. */
enum class LongShotEnd {
    PAGE_END, STOPPED, FRAME_LIMIT, INTERRUPTED, ROTATED, CAPTURE_LOST, FAILED,
}

/** Alles, was der Ablauf vom Gerät braucht. [F] ist ein Bild; so lässt sich der Ablauf ohne Android testen. */
interface LongShotPorts<F> {
    fun post(delayMs: Long, block: () -> Unit)
    fun scroll(onDone: (Boolean) -> Unit)

    /** Anzeige für das nächste Bild unsichtbar machen. */
    fun hideBar()
    fun showBar(frames: Int)

    /** Wahr, wenn seit [hideBar] ein neues Bild angekommen ist, die Anzeige also nicht mehr darin steht. */
    fun frameIsFresh(): Boolean

    /** Falsch, sobald der Dienst des Buttons beendet ist. */
    fun alive(): Boolean
    fun grab(): F?
    fun release(frame: F)
    fun fits(first: F, next: F): Boolean
    fun same(last: F, next: F): Boolean

    /** Kommt genau einmal, egal wie der Ablauf endet. */
    fun finished(frames: List<F>, end: LongShotEnd)
}

/**
 * Ablauf des langen Screenshots: ankündigen, Bild holen, scrollen, Bild holen, …
 * Jeder Weg (Stopp, Fehler, Zeitlimit, beendeter Dienst) führt zu genau einem [LongShotPorts.finished] mit den Bildern
 * bis dahin. Alle Aufrufe auf demselben Thread.
 */
class LongShotRun<F>(private val ports: LongShotPorts<F>) {

    companion object {
        const val MAX_FRAMES = 12
        const val ANNOUNCE_MS = 1800L

        /** So lange bleibt die Anzeige vor jedem Bild unsichtbar. */
        const val HIDE_MS = 300L

        /** Nach dem Wischen bis zum Ausblenden; zusammen mit [HIDE_MS] kommt die Seite zur Ruhe. */
        const val SETTLE_MS = 400L

        /** Meldet Android das Ende einer Wischgeste nicht, geht es nach dieser Zeit mit den Bildern bis dahin zu Ende. */
        const val SWIPE_TIMEOUT_MS = 3000L

        /** Eine Berührung bricht das Wischen ab, bevor das Tippen auf „Stopp“ fertig ist: kurz darauf warten. */
        const val STOP_GRACE_MS = 400L
        private const val FRESH_RETRY_MS = 100L
        private const val FRESH_RETRIES = 6
    }

    private val frames = mutableListOf<F>()
    private var ended = false

    fun start() = later(ANNOUNCE_MS) { capture() }

    /** Behält, was bis hierher aufgenommen ist. */
    fun stop() = end(LongShotEnd.STOPPED)

    private fun later(delayMs: Long, block: () -> Unit) {
        ports.post(delayMs) {
            if (!ended) {
                try {
                    if (ports.alive()) block() else end(LongShotEnd.FAILED)
                } catch (e: Throwable) {
                    end(LongShotEnd.FAILED)
                }
            }
        }
    }

    private fun capture() {
        ports.hideBar()
        later(HIDE_MS) { takeWhenFresh(0) }
    }

    private fun takeWhenFresh(tries: Int) {
        when {
            ports.frameIsFresh() -> take()
            tries >= FRESH_RETRIES -> end(LongShotEnd.CAPTURE_LOST)
            else -> later(FRESH_RETRY_MS) { takeWhenFresh(tries + 1) }
        }
    }

    private fun take() {
        val next = ports.grab() ?: return end(LongShotEnd.CAPTURE_LOST)
        if (frames.isNotEmpty()) {
            val reason = when {
                !ports.fits(frames.first(), next) -> LongShotEnd.ROTATED
                ports.same(frames.last(), next) -> LongShotEnd.PAGE_END
                else -> null
            }
            if (reason != null) {
                ports.release(next)
                return end(reason)
            }
        }
        frames.add(next)
        if (frames.size >= MAX_FRAMES) return end(LongShotEnd.FRAME_LIMIT)
        ports.showBar(frames.size)
        scroll()
    }

    private fun scroll() {
        // Genau eine Antwort je Wisch zählt: die der Geste oder das Zeitlimit.
        var answered = false
        later(SWIPE_TIMEOUT_MS) {
            if (!answered) {
                answered = true
                end(LongShotEnd.INTERRUPTED)
            }
        }
        ports.scroll { ok ->
            if (!answered) {
                answered = true
                if (ok) later(SETTLE_MS) { capture() } else later(STOP_GRACE_MS) { end(LongShotEnd.INTERRUPTED) }
            }
        }
    }

    private fun end(reason: LongShotEnd) {
        if (ended) return
        ended = true
        ports.finished(frames.toList(), reason)
    }
}

/** Meldungen nach dem langen Screenshot. Kurz, weil Android längere Hinweise abschneidet; deshalb mehrere. */
object LongShotText {
    const val ANNOUNCE = "Langer Screenshot: Die Seite scrollt gleich von selbst."

    fun progress(frames: Int): String = "Bild $frames von höchstens ${LongShotRun.MAX_FRAMES}"

    fun nothing(end: LongShotEnd): String =
        if (end == LongShotEnd.STOPPED) "Langer Screenshot abgebrochen, nichts gespeichert"
        else "Der lange Screenshot hat nicht geklappt, bitte nochmal versuchen"

    /**
     * [frames]: Bilder im Ergebnis, [unsureSeams]: geschätzte Übergänge,
     * [cutAtHeight]: weitere Bilder passten nicht mehr in die Höhe [maxHeight].
     */
    fun saved(end: LongShotEnd, frames: Int, unsureSeams: Int, cutAtHeight: Boolean, maxHeight: Int): List<String> {
        val out = mutableListOf(
            if (end == LongShotEnd.STOPPED) "Gestoppt. Das Bild bis hierher liegt in Bilder/Orbitly"
            else "Langer Screenshot gespeichert in Bilder/Orbitly",
        )
        if (unsureSeams > 0) {
            out += if (unsureSeams == 1) "Ein Übergang im Bild ist nur geschätzt. Bitte prüfen."
            else "$unsureSeams Übergänge im Bild sind nur geschätzt. Bitte prüfen."
        }
        val note = when {
            cutAtHeight -> "Obergrenze erreicht: Höher als $maxHeight Pixel wird das Bild nicht, der Rest fehlt."
            end == LongShotEnd.FRAME_LIMIT -> "Obergrenze von ${LongShotRun.MAX_FRAMES} Bildern erreicht. Die Seite kann weitergehen."
            end == LongShotEnd.INTERRUPTED -> "Das Scrollen wurde unterbrochen, das Bild endet dort."
            end == LongShotEnd.ROTATED -> "Der Bildschirm wurde gedreht, das Bild endet dort."
            end == LongShotEnd.CAPTURE_LOST || end == LongShotEnd.FAILED -> "Die Aufnahme brach vorzeitig ab, das Bild endet dort."
            end == LongShotEnd.PAGE_END && frames == 1 -> "Hier ließ sich nichts scrollen, es ist nur ein Bild."
            else -> null
        }
        if (note != null) out += note
        return out
    }
}
