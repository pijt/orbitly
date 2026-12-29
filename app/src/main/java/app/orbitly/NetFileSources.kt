package app.orbitly

import android.util.Base64
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.xml.parsers.DocumentBuilderFactory

object NetFileSources {
    fun create(c: NetConnection, password: String): FileSource = when (c.type) {
        NetType.FTP -> FtpFileSource(c.host, c.port, c.user, password)
        NetType.WEBDAV -> WebDavFileSource(false, c.host, c.port, c.user, password)
        NetType.WEBDAVS -> WebDavFileSource(true, c.host, c.port, c.user, password)
    }

    /** Abbruch einer Übertragung durch den Benutzer. */
    class CancelledException : IOException("Übertragung abgebrochen")

    private fun source(c: NetConnection, password: String): FileSource = create(c, password)

    /**
     * Lädt [remotePath] streamend nach [localFile] (erst in eine .part-Datei, bei Fehler/Abbruch wird sie gelöscht).
     * Das Passwort steht nicht in [conn], daher [password].
     */
    fun download(
        conn: NetConnection, remotePath: String, localFile: File,
        progress: ((done: Long, total: Long) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        password: String = "",
    ): Result<Unit> = runCatching {
        when (val src = source(conn, password)) {
            is FtpFileSource -> src.download(remotePath, localFile, progress, isCancelled)
            is WebDavFileSource -> src.download(remotePath, localFile, progress, isCancelled)
            else -> throw IOException("Nicht unterstützt")
        }
    }

    /** Lädt [localFile] streamend nach [remotePath] hoch. */
    fun upload(
        conn: NetConnection, localFile: File, remotePath: String,
        progress: ((done: Long, total: Long) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        password: String = "",
    ): Result<Unit> = runCatching {
        if (!localFile.isFile) throw IOException("Lokale Datei nicht gefunden")
        when (val src = source(conn, password)) {
            is FtpFileSource -> src.upload(localFile, remotePath, progress, isCancelled)
            is WebDavFileSource -> src.upload(localFile, remotePath, progress, isCancelled)
            else -> throw IOException("Nicht unterstützt")
        }
    }

    /** Legt den Ordner [remotePath] an. Das Passwort steht nicht in [conn], daher [password]. */
    fun mkdir(conn: NetConnection, remotePath: String, password: String = ""): Result<Unit> = runCatching {
        requireSafePath(remotePath)
        when (val src = source(conn, password)) {
            is FtpFileSource -> src.mkdir(remotePath)
            is WebDavFileSource -> src.mkdir(remotePath)
            else -> throw IOException("Nicht unterstützt")
        }
    }

    /** Benennt [fromPath] in [toPath] um/verschiebt. Ein vorhandenes Ziel wird nie überschrieben. */
    fun rename(conn: NetConnection, fromPath: String, toPath: String, password: String = ""): Result<Unit> = runCatching {
        requireSafePath(fromPath)
        requireSafePath(toPath)
        when (val src = source(conn, password)) {
            is FtpFileSource -> src.rename(fromPath, toPath)
            is WebDavFileSource -> src.rename(fromPath, toPath)
            else -> throw IOException("Nicht unterstützt")
        }
    }

    /** Löscht [remotePath] (Ordner rekursiv). */
    fun delete(conn: NetConnection, remotePath: String, password: String = ""): Result<Unit> = runCatching {
        requireSafePath(remotePath)
        if (remotePath.trimEnd('/').isEmpty()) throw IOException("Wurzel kann nicht gelöscht werden")
        val err = source(conn, password).delete(remotePath)
        if (err != null) throw IOException(err)
    }

    private fun requireSafePath(p: String) {
        if (!isSafeRemotePath(p)) throw IOException("Ungültiger Pfad")
    }

    /** Kein Zeilenumbruch/NUL im Pfad (Befehlseinschleusung bei FTP/HTTP). */
    fun isSafeRemotePath(p: String): Boolean = p.isNotEmpty() && p.none { it == '\r' || it == '\n' || it == '\u0000' }

    /** Prüft einen neuen Datei-/Ordnernamen; Fehlermeldung oder null. */
    fun validateRemoteName(name: String): String? = when {
        name.isBlank() -> "Name fehlt"
        name == "." || name == ".." -> "Name ungültig"
        name.any { it == '/' || it == '\\' || it == '\r' || it == '\n' || it == '\u0000' } -> "Name enthält ungültige Zeichen"
        name.length > 255 -> "Name zu lang"
        else -> null
    }

    /** Pfad von [name] unter [dir] (Serverpfad mit '/'). */
    fun childPath(dir: String, name: String): String = (if (dir.endsWith("/")) dir else "$dir/") + name

    /** Absoluter Ziel-URL-Wert für den WebDAV-MOVE-Header (Pfad segmentweise kodiert). */
    fun webDavDestination(https: Boolean, host: String, port: Int, path: String): String {
        val defaultPort = if (https) 443 else 80
        val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return (if (https) "https" else "http") + "://" + h + (if (port != defaultPort) ":$port" else "") +
            encodePath(if (path.startsWith("/")) path else "/$path")
    }

    /** Kopiert [ins] nach [out]; prüft [isCancelled] je Block. Gibt die Bytezahl zurück. */
    internal fun copy(
        ins: InputStream, out: OutputStream, total: Long,
        progress: ((Long, Long) -> Unit)?, isCancelled: () -> Boolean,
    ): Long {
        val buf = ByteArray(32 * 1024)
        var done = 0L
        while (true) {
            if (isCancelled()) throw CancelledException()
            val n = ins.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            progress?.invoke(done, total)
        }
        out.flush()
        return done
    }

    /** Schreibt über eine .part-Datei; bei jedem Fehler bleibt keine halbe Zieldatei zurück. */
    internal fun writeLocal(target: File, block: (OutputStream) -> Unit) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        try {
            tmp.outputStream().buffered().use(block)
            if (target.exists() && !target.delete()) throw IOException("Zieldatei nicht ersetzbar")
            if (!tmp.renameTo(target)) throw IOException("Zieldatei nicht anlegbar")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Prüft, ob das Zertifikat der Sitzung zum Hostnamen passt (Standard-Verifizierer der Plattform). */
    internal fun hostMatches(
        host: String, session: SSLSession,
        verifier: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(),
    ): Boolean = runCatching { verifier.verify(host, session) }.getOrDefault(false)

    /** Header-Block einer HTTP-Antwort (Statuszeile + Zeilen); liest byteweise bis zur Leerzeile. */
    internal fun readHttpHead(ins: InputStream): List<String> {
        val b = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val c = ins.read()
            if (c < 0) throw IOException("Ungültige HTTP-Antwort")
            b.write(c)
            last4 = (last4 shl 8) or c
            if (last4 == 0x0D0A0D0A) break
            if (b.size() > 64 * 1024) throw IOException("HTTP-Kopf zu groß")
        }
        return b.toString("ISO-8859-1").trimEnd('\r', '\n').split("\r\n")
    }

    private fun sorted(l: List<FileItem>) =
        l.sortedWith(compareByDescending<FileItem> { it.isDir }.thenBy { it.name.lowercase() })

    // ---------- Parser (ohne Android-Abhängigkeit, getestet) ----------

    private val UNIX_LIST = Regex(
        """^([-dlbcps])[rwxsStT-]{9}[+@.]?\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\w{3})\s+(\d{1,2})\s+(\d{4}|\d{1,2}:\d{2})\s+(.+)$"""
    )
    private val DOS_LIST = Regex("""^(\d{2})-(\d{2})-(\d{2,4})\s+(\d{1,2}):(\d{2})([AP]M)?\s+(<DIR>|\d+)\s+(.+)$""")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** Parst eine FTP-LIST-Antwort (Unix- und DOS-Format). [dir] ist der Elternpfad. */
    fun parseFtpList(text: String, dir: String, nowMillis: Long = System.currentTimeMillis()): List<FileItem> {
        val base = if (dir.endsWith("/")) dir else "$dir/"
        val out = ArrayList<FileItem>()
        for (raw in text.lines()) {
            val line = raw.trimEnd('\r', '\n')
            if (line.isBlank()) continue
            val u = UNIX_LIST.find(line)
            if (u != null) {
                val (type, size, mon, day, yearOrTime, nameRaw) = u.destructured
                var name = nameRaw
                if (type == "l") name = name.substringBefore(" -> ")
                if (name == "." || name == "..") continue
                val isDir = type == "d"
                out += FileItem(name, base + name, isDir, if (isDir) 0L else size.toLongOrNull() ?: 0L,
                    unixDate(mon, day.toInt(), yearOrTime, nowMillis))
                continue
            }
            val d = DOS_LIST.find(line)
            if (d != null) {
                val (mm, dd, yy, hh, mi, ampm, sizeOrDir, name) = d.destructured
                if (name == "." || name == "..") continue
                var year = yy.toInt()
                if (yy.length == 2) year += if (year < 70) 2000 else 1900
                var hour = hh.toInt() % 12 + if (ampm == "PM") 12 else 0
                if (ampm.isEmpty()) hour = hh.toInt()
                val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                cal.clear()
                cal.set(year, mm.toInt() - 1, dd.toInt(), hour, mi.toInt())
                val isDir = sizeOrDir == "<DIR>"
                out += FileItem(name, base + name, isDir, if (isDir) 0L else sizeOrDir.toLong(), cal.timeInMillis)
            }
        }
        return sorted(out)
    }

    private fun unixDate(mon: String, day: Int, yearOrTime: String, now: Long): Long {
        val m = MONTHS.indexOf(mon.lowercase())
        if (m < 0) return 0L
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val nowCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }
        cal.clear()
        if (yearOrTime.contains(':')) {
            val (h, mi) = yearOrTime.split(':').map { it.toInt() }
            cal.set(nowCal.get(Calendar.YEAR), m, day, h, mi)
            // Datum in der Zukunft (> 1 Tag) gehört zum Vorjahr
            if (cal.timeInMillis > now + 86_400_000L) cal.add(Calendar.YEAR, -1)
        } else {
            cal.set(yearOrTime.toInt(), m, day)
        }
        return cal.timeInMillis
    }

    /** Port aus der FTP-227-Antwort (PASV) oder null. */
    fun parsePasvPort(reply: String): Int? {
        val m = Regex("""\((\d+),(\d+),(\d+),(\d+),(\d+),(\d+)\)""").find(reply)
            ?: Regex("""(\d+),(\d+),(\d+),(\d+),(\d+),(\d+)""").find(reply) ?: return null
        val g = m.groupValues
        return g[5].toInt() * 256 + g[6].toInt()
    }

    /**
     * Parst eine PROPFIND-Multistatus-Antwort. Der Eintrag für [requestPath] selbst wird ausgelassen.
     * Pfade der Ergebnisse sind dekodierte Server-Pfade (Ordner ohne abschließenden Slash).
     */
    fun parsePropfind(xml: String, requestPath: String): List<FileItem> {
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = f.newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8))
        val self = requestPath.trimEnd('/')
        val out = ArrayList<FileItem>()
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        for (i in 0 until responses.length) {
            val r = responses.item(i) as Element
            val hrefRaw = r.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
            var path = if (hrefRaw.contains("://")) "/" + hrefRaw.substringAfter("://").substringAfter('/', "") else hrefRaw
            path = URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
            val clean = path.trimEnd('/')
            if (clean == self) continue
            val isDir = r.getElementsByTagNameNS("DAV:", "collection").length > 0
            val size = r.getElementsByTagNameNS("DAV:", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull() ?: 0L
            val mod = r.getElementsByTagNameNS("DAV:", "getlastmodified").item(0)?.textContent?.trim()?.let(::parseHttpDate) ?: 0L
            val name = clean.substringAfterLast('/')
            if (name.isEmpty()) continue
            out += FileItem(name, clean, isDir, if (isDir) 0L else size, mod)
        }
        return sorted(out)
    }

    fun parseHttpDate(s: String): Long = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(s)!!.time
    }.getOrDefault(0L)

    /** Kodiert einen Serverpfad segmentweise für die Anfragezeile. */
    fun encodePath(path: String): String =
        path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
}

// ---------- FTP ----------

class FtpFileSource(
    private val host: String, private val port: Int,
    private val user: String, private val password: String,
) : FileSource {
    override val root: String = "/"

    private class Session(val sock: Socket, val host: String) {
        val input = sock.getInputStream()
        val output = sock.getOutputStream()

        fun readLine(): String {
            val b = ByteArrayOutputStream()
            while (true) {
                val c = input.read()
                if (c < 0) throw IOException("Verbindung beendet")
                if (c == '\n'.code) break
                if (c != '\r'.code) b.write(c)
            }
            return b.toString("UTF-8")
        }

        fun reply(): Pair<Int, String> {
            val first = readLine()
            val code = first.take(3).toIntOrNull() ?: throw IOException("Ungültige Antwort: $first")
            val sb = StringBuilder(first)
            if (first.length > 3 && first[3] == '-') {
                while (true) {
                    val l = readLine()
                    sb.append('\n').append(l)
                    if (l.startsWith("$code ")) break
                }
            }
            return code to sb.toString()
        }

        fun cmd(c: String): Pair<Int, String> {
            if (c.contains('\r') || c.contains('\n')) throw IOException("Ungültiger Befehl")
            output.write((c + "\r\n").toByteArray(Charsets.UTF_8))
            output.flush()
            return reply()
        }
    }

    private fun <T> withSession(block: (Session) -> T): T {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), TIMEOUT)
        sock.soTimeout = TIMEOUT
        try {
            val s = Session(sock, host)
            if (s.reply().first != 220) throw IOException("FTP-Server nicht bereit")
            val u = s.cmd("USER ${user.ifEmpty { "anonymous" }}")
            if (u.first == 331) {
                if (s.cmd("PASS ${password.ifEmpty { "anonymous@" }}").first != 230) throw IOException("Anmeldung fehlgeschlagen")
            } else if (u.first != 230) throw IOException("Anmeldung fehlgeschlagen")
            s.cmd("TYPE I")
            val r = block(s)
            runCatching { s.cmd("QUIT") }
            return r
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun listRaw(s: Session, path: String): String {
        if (s.cmd("CWD $path").first != 250) throw IOException("Ordner nicht lesbar")
        val pasv = s.cmd("PASV")
        val dport = (if (pasv.first == 227) NetFileSources.parsePasvPort(pasv.second) else null)
            ?: throw IOException("PASV nicht unterstützt")
        val data = Socket()
        try {
            data.connect(InetSocketAddress(s.host, dport), TIMEOUT)
            data.soTimeout = TIMEOUT
            val pre = s.cmd("LIST")
            if (pre.first != 125 && pre.first != 150) throw IOException("Listen fehlgeschlagen")
            val text = readAll(data.getInputStream()).toString(Charsets.UTF_8)
            data.close()
            s.reply() // 226
            return text
        } finally {
            runCatching { data.close() }
        }
    }

    /** Öffnet die Datenverbindung (PASV) und startet [command]; Aufrufer schließt den Socket. */
    private fun openData(s: Session, command: String): Socket {
        val pasv = s.cmd("PASV")
        val dport = (if (pasv.first == 227) NetFileSources.parsePasvPort(pasv.second) else null)
            ?: throw IOException("PASV nicht unterstützt")
        val data = Socket()
        try {
            data.connect(InetSocketAddress(s.host, dport), TIMEOUT)
            data.soTimeout = TIMEOUT
            val pre = s.cmd(command)
            if (pre.first != 125 && pre.first != 150) throw IOException("Übertragung abgelehnt")
            return data
        } catch (e: Throwable) {
            runCatching { data.close() }
            throw e
        }
    }

    fun download(
        remotePath: String, local: File,
        progress: ((Long, Long) -> Unit)?, isCancelled: () -> Boolean,
    ) {
        withSession { s ->
            val size = s.cmd("SIZE $remotePath").let { if (it.first == 213) it.second.substringAfter(' ').trim().toLongOrNull() else null } ?: -1L
            val data = openData(s, "RETR $remotePath")
            try {
                // Vollständigkeit prüfen, solange es noch die Teildatei ist: sonst ersetzte eine halbe Datei das Ziel
                NetFileSources.writeLocal(local) { os ->
                    val n = NetFileSources.copy(data.getInputStream(), os, size, progress, isCancelled)
                    runCatching { data.close() }
                    val r = s.reply()
                    if ((r.first != 226 && r.first != 250) || n < size) throw IOException("Download unvollständig")
                }
            } finally {
                runCatching { data.close() }
            }
        }
    }

    fun upload(
        local: File, remotePath: String,
        progress: ((Long, Long) -> Unit)?, isCancelled: () -> Boolean,
    ) {
        withSession { s ->
            val data = openData(s, "STOR $remotePath")
            var ok = false
            try {
                local.inputStream().buffered().use { ins ->
                    NetFileSources.copy(ins, data.getOutputStream(), local.length(), progress, isCancelled)
                }
                ok = true
            } finally {
                runCatching { data.close() }
                if (!ok) runCatching { s.cmd("DELE $remotePath") } // halbe Datei entfernen
            }
            val r = s.reply()
            if (r.first != 226 && r.first != 250) throw IOException("Upload unvollständig")
        }
    }

    override fun list(path: String): Result<List<FileItem>> = runCatching {
        val p = path.ifEmpty { "/" }
        NetFileSources.parseFtpList(withSession { listRaw(it, p) }, p)
    }

    fun mkdir(path: String) {
        withSession { s ->
            val r = s.cmd("MKD $path").first
            if (r != 257 && r != 250) throw IOException("Ordner nicht anlegbar")
        }
    }

    fun rename(from: String, to: String) {
        withSession { s ->
            // Vorhandenes Ziel nie überschreiben (RNTO würde je nach Server ersetzen)
            if (s.cmd("SIZE $to").first == 213 || s.cmd("CWD $to").first == 250) throw IOException("Ziel existiert bereits")
            if (s.cmd("RNFR $from").first != 350) throw IOException("Quelle nicht gefunden")
            if (s.cmd("RNTO $to").first != 250) throw IOException("Umbenennen fehlgeschlagen")
        }
    }

    override fun delete(path: String): String? = runCatching {
        withSession { s -> if (deleteRec(s, path)) null else "Löschen fehlgeschlagen" }
    }.getOrElse { it.message ?: "Löschen fehlgeschlagen" }

    private fun deleteRec(s: Session, path: String, depth: Int = 0): Boolean {
        if (s.cmd("DELE $path").first == 250) return true
        if (depth > 20) return false
        val kids = runCatching { NetFileSources.parseFtpList(listRaw(s, path), path) }.getOrNull() ?: return false
        kids.forEach { if (!deleteRec(s, it.path, depth + 1)) return false }
        return s.cmd("RMD $path").first == 250
    }

    private companion object {
        const val TIMEOUT = 15_000
    }
}

internal fun readAll(i: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = i.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

// ---------- WebDAV ----------

/**
 * WebDAV über eigenen HTTP/1.0-Aufruf auf Socket, weil HttpURLConnection PROPFIND nicht zuverlässig erlaubt.
 * HTTPS über SSLSocketFactory (Systemzertifikate, Host-Prüfung durch Standard-Verifizierung der Plattform).
 */
class WebDavFileSource(
    private val https: Boolean, private val host: String, private val port: Int,
    private val user: String, private val password: String,
) : FileSource {
    override val root: String = "/"

    private class Resp(val status: Int, val body: ByteArray)

    private fun connect(): Socket {
        val raw = Socket()
        raw.connect(InetSocketAddress(host, port), TIMEOUT)
        raw.soTimeout = TIMEOUT
        if (!https) return raw
        try {
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
            ssl.startHandshake()
            if (!NetFileSources.hostMatches(host, ssl.session)) {
                runCatching { ssl.close() }
                throw IOException("Zertifikat passt nicht zum Host $host")
            }
            return ssl
        } catch (e: Throwable) {
            runCatching { raw.close() }
            throw e
        }
    }

    private fun authLine(): String =
        if (user.isNotEmpty())
            "Authorization: Basic " + Base64.encodeToString("$user:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP) + "\r\n"
        else ""

    private fun request(method: String, path: String, extra: String = "", body: ByteArray = ByteArray(0)): Resp {
        val sock = connect()
        try {
            val head = "$method ${NetFileSources.encodePath(path)} HTTP/1.0\r\nHost: $host\r\n${authLine()}$extra" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            sock.getOutputStream().apply { write(head.toByteArray(Charsets.UTF_8)); write(body); flush() }
            return parseResponse(readAll(sock.getInputStream()))
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun statusOf(head: List<String>): Int =
        head[0].split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Ungültige HTTP-Antwort")

    private fun httpError(status: Int): IOException = IOException(
        when (status) {
            401, 403 -> "Anmeldung fehlgeschlagen"
            404 -> "Datei nicht gefunden"
            in 300..399 -> "Weiterleitung wird nicht unterstützt"
            else -> "Serverfehler $status"
        }
    )

    fun download(
        remotePath: String, local: File,
        progress: ((Long, Long) -> Unit)?, isCancelled: () -> Boolean,
    ) {
        val sock = connect()
        try {
            val head = "GET ${NetFileSources.encodePath(remotePath)} HTTP/1.0\r\nHost: $host\r\n${authLine()}Connection: close\r\n\r\n"
            sock.getOutputStream().apply { write(head.toByteArray(Charsets.UTF_8)); flush() }
            val ins = sock.getInputStream()
            val h = NetFileSources.readHttpHead(ins)
            val status = statusOf(h)
            if (status != 200) throw httpError(status)
            val len = h.firstOrNull { it.lowercase().startsWith("content-length:") }
                ?.substringAfter(':')?.trim()?.toLongOrNull() ?: -1L
            val chunked = h.any { it.lowercase().startsWith("transfer-encoding:") && it.lowercase().contains("chunked") }
            val body: InputStream = if (chunked) ChunkedInputStream(ins) else ins
            NetFileSources.writeLocal(local) { os ->
                val n = NetFileSources.copy(body, os, len, progress, isCancelled)
                if (len >= 0 && n != len) throw IOException("Download unvollständig")
            }
        } finally {
            runCatching { sock.close() }
        }
    }

    fun upload(
        local: File, remotePath: String,
        progress: ((Long, Long) -> Unit)?, isCancelled: () -> Boolean,
    ) {
        val sock = connect()
        var ok = false
        try {
            val size = local.length()
            val head = "PUT ${NetFileSources.encodePath(remotePath)} HTTP/1.0\r\nHost: $host\r\n${authLine()}" +
                "Content-Type: application/octet-stream\r\nContent-Length: $size\r\nConnection: close\r\n\r\n"
            val out = sock.getOutputStream()
            out.write(head.toByteArray(Charsets.UTF_8))
            local.inputStream().buffered().use { NetFileSources.copy(it, out, size, progress, isCancelled) }
            out.flush()
            val status = statusOf(NetFileSources.readHttpHead(sock.getInputStream()))
            if (status !in 200..299) throw httpError(status)
            ok = true
        } finally {
            runCatching { sock.close() }
            if (!ok) runCatching { request("DELETE", remotePath) } // halb hochgeladene Datei entfernen
        }
    }

    private fun parseResponse(data: ByteArray): Resp {
        val s = String(data, Charsets.ISO_8859_1)
        val end = s.indexOf("\r\n\r\n")
        if (end < 0) throw IOException("Ungültige HTTP-Antwort")
        val lines = s.substring(0, end).split("\r\n")
        val status = lines[0].split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Ungültige HTTP-Antwort")
        var body = data.copyOfRange(end + 4, data.size)
        if (lines.any { it.lowercase().startsWith("transfer-encoding:") && it.lowercase().contains("chunked") }) body = dechunk(body)
        return Resp(status, body)
    }

    private fun dechunk(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var p = 0
        while (p < b.size) {
            var e = p
            while (e + 1 < b.size && !(b[e] == '\r'.code.toByte() && b[e + 1] == '\n'.code.toByte())) e++
            val len = String(b, p, e - p, Charsets.ISO_8859_1).substringBefore(';').trim().toIntOrNull(16) ?: break
            if (len == 0) break
            p = e + 2
            out.write(b, p, minOf(len, b.size - p))
            p += len + 2
        }
        return out.toByteArray()
    }

    override fun list(path: String): Result<List<FileItem>> = runCatching {
        val p = path.ifEmpty { "/" }
        val dirPath = if (p.endsWith("/")) p else "$p/"
        val xml = "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop>" +
            "<d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"
        val r = request("PROPFIND", dirPath, "Depth: 1\r\nContent-Type: application/xml; charset=utf-8\r\n", xml.toByteArray(Charsets.UTF_8))
        when (r.status) {
            207 -> {}
            401 -> throw IOException("Anmeldung fehlgeschlagen")
            404 -> throw IOException("Ordner nicht gefunden")
            else -> throw IOException("Serverfehler ${r.status}")
        }
        NetFileSources.parsePropfind(String(r.body, Charsets.UTF_8), p)
    }

    fun mkdir(path: String) {
        val r = request("MKCOL", path.trimEnd('/') + "/")
        when (r.status) {
            in 200..299 -> {}
            405 -> throw IOException("Ordner existiert bereits")
            409 -> throw IOException("Übergeordneter Ordner fehlt")
            else -> throw httpError(r.status)
        }
    }

    fun rename(from: String, to: String) {
        val dest = NetFileSources.webDavDestination(https, host, port, to)
        val r = request("MOVE", from, "Destination: $dest\r\nOverwrite: F\r\n")
        when (r.status) {
            in 200..299 -> {}
            412 -> throw IOException("Ziel existiert bereits")
            else -> throw httpError(r.status)
        }
    }

    override fun delete(path: String): String? = runCatching {
        val r = request("DELETE", path)
        if (r.status in 200..299) null else "Löschen fehlgeschlagen (${r.status})"
    }.getOrElse { it.message ?: "Löschen fehlgeschlagen" }

    private companion object {
        const val TIMEOUT = 15_000
    }
}

/** Liest einen HTTP-Chunked-Körper streamend (Chunk-Erweiterungen und Trailer werden ignoriert). */
internal class ChunkedInputStream(private val src: InputStream) : InputStream() {
    private var left = 0L
    private var finished = false

    private fun line(): String {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = src.read()
            if (c < 0) throw IOException("Chunk-Daten abgeschnitten")
            if (c == '\n'.code) break
            if (c != '\r'.code) b.write(c)
            if (b.size() > 1024) throw IOException("Ungültiger Chunk")
        }
        return b.toString("ISO-8859-1")
    }

    private fun nextChunk() {
        val size = line().substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("Ungültiger Chunk")
        if (size < 0) throw IOException("Ungültiger Chunk")
        if (size == 0L) finished = true else left = size
    }

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (finished) return -1
        if (left == 0L) {
            nextChunk()
            if (finished) return -1
        }
        val n = src.read(b, off, minOf(len.toLong(), left).toInt())
        if (n < 0) throw IOException("Chunk-Daten abgeschnitten")
        left -= n
        if (left == 0L) line() // abschließendes CRLF
        return n
    }
}
