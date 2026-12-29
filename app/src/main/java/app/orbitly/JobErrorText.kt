package app.orbitly

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Fehler in Alltagssprache: was ist passiert, was kann man tun. Ohne Android, testbar.
 * Eigene (schon deutsche) Meldungen der App bleiben unverändert, nur Systemtexte werden übersetzt.
 */
object JobErrorText {
    const val UNKNOWN = "Unbekannter Fehler. Bitte noch einmal versuchen."

    private val noSpace = Regex("\\b(ENOSPC|EDQUOT)\\b|No space left|Disk quota", RegexOption.IGNORE_CASE)
    private val readOnly = Regex("\\bEROFS\\b|Read-only file system", RegexOption.IGNORE_CASE)
    private val denied = Regex("\\b(EACCES|EPERM)\\b|Permission denied|Operation not permitted", RegexOption.IGNORE_CASE)
    private val missing = Regex("\\bENOENT\\b|No such file or directory", RegexOption.IGNORE_CASE)
    private val nameTooLong = Regex("\\bENAMETOOLONG\\b|File name too long", RegexOption.IGNORE_CASE)

    fun describe(t: Throwable): String = when (t) {
        is UnknownHostException -> "Server nicht gefunden. Bitte Internetverbindung und Adresse prüfen."
        is SocketTimeoutException -> "Der Server antwortet nicht. Bitte Verbindung prüfen und später noch einmal versuchen."
        is ConnectException, is NoRouteToHostException ->
            "Keine Verbindung zum Server. Bitte WLAN, Adresse und Port prüfen und ob der Server läuft."
        is SSLException -> "Keine sichere Verbindung zum Server möglich. Bitte Adresse und Zertifikat des Servers prüfen."
        is SocketException -> "Die Verbindung wurde unterbrochen. Bitte noch einmal versuchen."
        else -> text(t.message)
    }

    /** Übersetzt bekannte Systemtexte; alles andere bleibt, Leeres wird zu [UNKNOWN]. */
    fun text(raw: String?): String {
        val m = raw?.trim().orEmpty()
        return known(m) ?: m.ifEmpty { UNKNOWN }
    }

    /** Ausgabe eines Shell-Befehls: Bekanntes übersetzt, alles andere ohne den Rohtext. */
    fun shell(raw: String?): String =
        known(raw.orEmpty()) ?: "Das hat nicht geklappt. Bitte prüfen, ob Shizuku noch läuft, und noch einmal versuchen."

    private fun known(m: String): String? {
        return when {
            noSpace.containsMatchIn(m) -> "Nicht genug freier Speicherplatz. Bitte Platz schaffen und noch einmal versuchen."
            readOnly.containsMatchIn(m) -> "Der Speicher ist schreibgeschützt."
            denied.containsMatchIn(m) -> "Kein Zugriff. Dieser Ordner oder diese Datei ist geschützt."
            missing.containsMatchIn(m) -> "Datei oder Ordner nicht gefunden."
            nameTooLong.containsMatchIn(m) -> "Der Name ist zu lang."
            else -> null
        }
    }

    /** Fehler beim Umwandeln, der nicht von Media3 selbst kommt: Bekanntes übersetzt, nie der Rohtext. */
    fun conversion(t: Throwable): String = known(t.message.orEmpty()) ?: media(0)

    /** Wie [describe], dazu die kurzen Meldungen der Netzwerkquellen mit dem nächsten Schritt. */
    fun network(t: Throwable): String {
        val m = t.message?.trim().orEmpty()
        return when {
            m == "Anmeldung fehlgeschlagen" -> "Anmeldung abgelehnt. Bitte Benutzer und Passwort prüfen."
            m == "FTP-Server nicht bereit" || m.startsWith("Ungültige Antwort") || m == "Ungültige HTTP-Antwort" ->
                "Der Server antwortet nicht wie erwartet. Bitte Verbindungsart und Port prüfen."
            m == "Verbindung beendet" -> "Der Server hat die Verbindung beendet. Bitte Verbindungsart und Port prüfen."
            m.startsWith("Serverfehler") -> "Der Server meldet ein Problem ($m). Bitte später noch einmal versuchen."
            else -> describe(t)
        }
    }

    /** Text zu einem HTTP-Fehlercode; der Code bleibt für Rückfragen sichtbar. */
    fun http(code: Int): String = when (code) {
        401, 403 -> "Kein Zugriff (Fehler $code). Vielleicht ist zuerst eine Anmeldung auf der Seite nötig."
        404, 410 -> "Die Datei gibt es unter dieser Adresse nicht (Fehler $code)."
        429 -> "Zu viele Anfragen (Fehler $code). Bitte später noch einmal versuchen."
        in 500..599 -> "Der Server hat gerade ein Problem (Fehler $code). Bitte später noch einmal versuchen."
        else -> "Der Server hat den Download abgelehnt (Fehler $code)."
    }

    /** Text zum Fehlercode einer Umwandlung (Media3 `ExportException.errorCode`, gruppiert nach Tausendern). */
    fun media(code: Int): String = when (code / 1000) {
        2 -> "Die Originaldatei ließ sich nicht lesen. Bitte prüfen, ob sie noch vorhanden ist."
        3 -> "Das Format der Originaldatei wird auf diesem Gerät nicht unterstützt, oder die Datei ist beschädigt."
        4 -> "Das Gerät kann in dieser Einstellung nicht speichern. Bitte eine kleinere Auflösung oder ein anderes Format wählen."
        7 -> "Die neue Datei ließ sich nicht schreiben. Bitte freien Speicherplatz prüfen."
        else -> "Die Umwandlung ist fehlgeschlagen. Bitte noch einmal versuchen."
    }

    /** Fehler in einem Satz: einer wird genannt, bei mehreren zusätzlich die Anzahl. */
    fun summary(errors: List<String>): String = when (errors.size) {
        0 -> ""
        1 -> "Fehler: ${errors[0]}"
        else -> "${errors.size} Fehler, der erste: ${errors[0]}"
    }
}
