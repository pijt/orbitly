package app.orbitly

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reine Rechenlogik für Screenshot-Serien, Aufnahme-Bereich und Ton. Ohne Android-Klassen, damit sie sich testen lässt. */
object RecordingLogic {

    const val MIN_COUNT = 2
    const val MAX_COUNT = 50
    const val DEFAULT_COUNT = 5
    const val MIN_INTERVAL_MS = 500L
    const val MAX_INTERVAL_MS = 60_000L
    const val DEFAULT_INTERVAL_MS = 2_000L

    /** Kleinste Kantenlänge eines Aufnahme-Bereichs in Pixeln. */
    const val MIN_REGION_PX = 64

    fun clampCount(value: Int): Int = value.coerceIn(MIN_COUNT, MAX_COUNT)

    fun clampIntervalMs(value: Long): Long = value.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)

    /** Bereich in Bildschirm-Pixeln; links/oben inklusive, rechts/unten exklusive. */
    data class Region(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /**
     * Begrenzt den Bereich auf den Bildschirm und macht Breite und Höhe gerade (H.264 braucht gerade Maße).
     * Gibt null zurück, wenn eine Kante kürzer als [MIN_REGION_PX] ist.
     */
    fun alignRegion(left: Int, top: Int, right: Int, bottom: Int, screenW: Int, screenH: Int): Region? {
        if (screenW <= 0 || screenH <= 0) return null
        val l = minOf(left, right).coerceIn(0, screenW)
        val t = minOf(top, bottom).coerceIn(0, screenH)
        val r = maxOf(left, right).coerceIn(0, screenW)
        val b = maxOf(top, bottom).coerceIn(0, screenH)
        val w = (r - l) and 1.inv()
        val h = (b - t) and 1.inv()
        if (w < MIN_REGION_PX || h < MIN_REGION_PX) return null
        return Region(l, t, l + w, t + h)
    }

    /** Ob der Bereich praktisch den ganzen Bildschirm deckt (dann ist kein Zuschnitt nötig). */
    fun isFullScreen(region: Region, screenW: Int, screenH: Int): Boolean =
        region.left <= 1 && region.top <= 1 && region.right >= screenW - 1 && region.bottom >= screenH - 1

    /**
     * Zuschnitt in normierten Gerätekoordinaten (-1..1) für Media3 `Crop(left, right, bottom, top)`.
     * Rückgabe: left, right, bottom, top. In diesen Koordinaten zeigt y nach oben.
     */
    fun cropNdc(region: Region, screenW: Int, screenH: Int): FloatArray {
        val l = -1f + 2f * region.left / screenW
        val r = -1f + 2f * region.right / screenW
        val t = 1f - 2f * region.top / screenH
        val b = 1f - 2f * region.bottom / screenH
        return floatArrayOf(l, r, b, t)
    }

    /** Dateiname eines Bildes der Serie, z. B. Orbitly_20261214_093005_03von10.png. */
    fun burstName(date: Date, index: Int, total: Int): String {
        val width = total.toString().length.coerceAtLeast(2)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(date)
        return "Orbitly_${stamp}_" + index.toString().padStart(width, '0') + "von" + total + ".png"
    }

    /** Hinweis vor dem Start, wenn der Button während der Aufnahme ausgeblendet ist. */
    fun startHint(notificationVisible: Boolean): String =
        if (notificationVisible) {
            "Aufnahme startet gleich. Zum Stoppen die Statusleiste herunterziehen und „Aufnahme stoppen“ antippen."
        } else {
            "Aufnahme startet gleich. Zum Stoppen Orbitly öffnen und in den Einstellungen „Bildschirmaufnahme stoppen“ antippen."
        }

    /** Meldung nach dem Speichern einer Aufnahme oder eines zugeschnittenen Bereichs. */
    fun savedText(what: String, notificationVisible: Boolean): String =
        if (notificationVisible) "$what gespeichert. Ansehen und Teilen in der Benachrichtigung"
        else "$what gespeichert in Filme/Orbitly"

    /** Was beim Start einer Aufnahme mit dem Ton geschieht. */
    enum class AudioPlan { NONE, MIC, MIC_DENIED }

    fun audioPlan(wanted: Boolean, micPermissionGranted: Boolean): AudioPlan = when {
        !wanted -> AudioPlan.NONE
        micPermissionGranted -> AudioPlan.MIC
        else -> AudioPlan.MIC_DENIED
    }
}
