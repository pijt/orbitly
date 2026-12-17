package app.orbitly

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/** Ein Eintrag auf einem Netz-Laufwerk (SMB, SFTP). [path] ist der volle Pfad ab der Freigabe/Wurzel mit „/“. */
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    /** Millisekunden seit 1970, 0 = unbekannt. */
    val modified: Long,
)

/** Fehler eines Netz-Clients mit verständlicher deutscher Meldung (für die Oberfläche). */
class RemoteException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Gemeinsame Schnittstelle der Netz-Clients SMB ([SmbClient]) und SFTP ([SftpClient]).
 * Alle Methoden blockieren und gehören nicht auf den Hauptthread. Fehler als [RemoteException].
 */
interface RemoteClient : Closeable {
    fun list(path: String): List<RemoteEntry>
    fun stat(path: String): RemoteEntry?
    /** Streamt die Datei in [out]; meldet die bisher gelesenen Bytes; bricht bei [isCancelled] mit [RemoteException] ab. */
    fun download(remotePath: String, out: OutputStream, progress: (Long) -> Unit = {}, isCancelled: () -> Boolean = { false })
    /** Schreibt zuerst in eine „.part“-Datei neben dem Ziel und benennt danach um; bei Abbruch/Fehler wird „.part“ gelöscht. */
    fun upload(remotePath: String, input: InputStream, length: Long, progress: (Long) -> Unit = {}, isCancelled: () -> Boolean = { false })
    fun mkdir(path: String)
    /** Nur wenn das Ziel nicht existiert, sonst [RemoteException]. */
    fun rename(from: String, to: String)
    fun delete(path: String, recursive: Boolean = false)
}
