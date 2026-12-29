package app.orbitly

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.widget.Toast
import android.media.MediaScannerConnection
import java.io.File

/**
 * Eigener Downloader auf Basis des System-DownloadManagers. Ziel: Einstellung „Download-Ordner“
 * ([BrowserSettings.downloadDir]); Standard Downloads/Orbitly. Mit „Vor jedem Download fragen“ erscheint
 * zuerst [DownloadTargetActivity].
 */
object Downloader {

    /** Standard-Zielordner: öffentlicher Ordner Downloads/Orbitly. */
    fun defaultDir(): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path + "/Orbitly"

    /**
     * Wählt den Zielordner. null = Standardordner (Standardweg über DownloadManager/MediaStore). Ein eigener
     * Ordner wird bei Bedarf angelegt; ist er nicht beschreibbar, kommt eine Meldung und der Standardordner gilt.
     */
    internal fun customDirOrNull(context: Context, requested: String?): File? {
        val default = defaultDir()
        val dir = DownloadTargetLogic.initialDir(requested, null, false, default)
        if (dir == default) return null
        val f = File(dir)
        if (DownloadTargetLogic.ensureWritableDir(f)) return f
        toast(context, "In den gewählten Ordner kann nicht gespeichert werden. Die Datei kommt nach Downloads/Orbitly.")
        return null
    }

    /**
     * Startet [spec] über die Job-Schicht und merkt ihn für „Wiederholen“. Gibt die Job-Nummer zurück.
     * [isPrivate]: Titel, Fortschritt und Ergebnis (und damit die Benachrichtigungen) nennen keinen Dateinamen.
     */
    fun startJob(context: Context, spec: DownloadSpec, isPrivate: Boolean = PrivateMode.active): Long {
        val app = context.applicationContext
        val hls = HlsPlaylist.isHlsUrl(spec.url)
        val work = if (hls) HlsJobs.download(spec) else DownloadJobs.download(spec)
        val id = Jobs.submit(
            context = app,
            kind = JobKind.DOWNLOAD,
            title = when {
                isPrivate -> DownloadPrivateLogic.TITLE
                hls -> HlsJobs.title(spec)
                else -> DownloadJobs.title(spec)
            },
            work = if (isPrivate) DownloadPrivateLogic.withoutNames(spec.fileName, work) else work,
            onDone = { info, outcome ->
                val path = outcome?.payload as? String
                if (path != null) {
                    runCatching { MediaScannerConnection.scanFile(app, arrayOf(path), null, null) }
                }
                if (info.state == JobState.DONE && path != null) {
                    toast(app, "Download fertig. Gespeichert in: ${DownloadsLogic.friendlyFolder(path)}")
                }
                if (info.state == JobState.FAILED) toast(app, info.message.ifEmpty { "Download fehlgeschlagen." })
            },
        )
        DownloadRegistry.put(id, spec)
        return id
    }

    /** Wiederholt einen beendeten Job-Download mit denselben Angaben; der alte Eintrag verschwindet. */
    fun retryJob(context: Context, oldId: Long): Boolean {
        val spec = DownloadRegistry.get(oldId) ?: return false
        val info = JobRunner.shared.info(oldId)
        if (info != null && !info.state.finished) return false
        val isPrivate = PrivateMode.active || (info != null && DownloadPrivateLogic.isNeutral(info.title))
        JobRunner.shared.dismiss(oldId)
        DownloadRegistry.remove(oldId)
        startJob(context, spec, isPrivate)
        return true
    }

    /**
     * Startet einen fehlgeschlagenen System-Download neu; der alte Eintrag verschwindet erst, wenn der neue läuft.
     * Die ursprüngliche Herkunftsseite (Referer) ist nicht mehr bekannt.
     */
    fun retryDownload(context: Context, item: DownloadItem): Boolean {
        val url = validHttpUrl(item.url) ?: return false
        val ua = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
        // Privater Download: Der Titel ist neutral, der Dateiname steht nur im Zielpfad (oder in der Adresse).
        val neutral = DownloadPrivateLogic.isNeutral(item.title)
        val name = if (neutral) item.localPath?.substringAfterLast('/')?.takeIf { it.isNotBlank() } else item.title
        if (!enqueue(context, url, ua, null, null, nameOverride = name, skipAsk = true, isPrivate = PrivateMode.active || neutral)) return false
        runCatching { (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(item.id) }
        return true
    }

    /** Private Downloads, die noch auf Name und Ordner warten ([DownloadTargetActivity]). */
    private val privateRequests = java.util.concurrent.CopyOnWriteArraySet<Int>()

    /** Beim Beenden des Privat-Modus: Wartende private Downloads verwerfen, sonst liefen sie als normale weiter. */
    fun dropPrivateRequests(context: Context) {
        val open = privateRequests.count { DownloadPending.take(it) != null }
        privateRequests.clear()
        if (open > 0) toast(context, "Ein noch nicht bestätigter Download wurde verworfen.")
    }

    /** Dateiname aus Adresse/Kopfzeile, bereinigt (für die Abfrage und den Download). */
    fun guessName(url: String, contentDisposition: String?, mimeType: String?): String =
        safeFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))

    /** [isPrivate]: aus einem privaten Tab. Benachrichtigungen nennen dann keinen Dateinamen, und es gelten die privaten Cookies. */
    fun enqueue(
        context: Context, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?,
        referer: String? = null, dir: String? = null, nameOverride: String? = null, skipAsk: Boolean = false,
        isPrivate: Boolean = PrivateMode.active,
    ): Boolean {
        val uri = Uri.parse(url)
        val scheme = uri.scheme
        if (scheme != "http" && scheme != "https") {
            Toast.makeText(context, "Diese Adresse kann nicht heruntergeladen werden.", Toast.LENGTH_LONG).show()
            return false
        }
        BrowserSettings.load(context)
        if (!skipAsk && BrowserSettings.askBeforeDownload) {
            val id = DownloadPending.put(
                DownloadPending.Request(url, userAgent, contentDisposition, mimeType, referer, null,
                    guessName(url, contentDisposition, mimeType)),
            )
            if (isPrivate) privateRequests.add(id)
            return try {
                DownloadTargetActivity.start(context, id)
                true
            } catch (e: Exception) {
                DownloadPending.take(id)
                Toast.makeText(context, "Der Download wurde nicht gestartet: Die Frage nach Name und Ordner konnte nicht angezeigt werden.", Toast.LENGTH_LONG).show()
                false
            }
        }
        return try {
            val baseName = nameOverride?.let { safeFileName(it) } ?: guessName(url, contentDisposition, mimeType)
            // HLS (.m3u8): immer als Job (Segmente laden und zusammenfügen). Ohne eigenen Ordner landet die Datei im
            // app-eigenen Ordner Downloads (kein Schreibrecht auf den öffentlichen Ordner nötig).
            val hls = HlsPlaylist.isHlsUrl(url)
            val custom = customDirOrNull(context, dir ?: BrowserSettings.downloadDir)
                ?: if (hls) context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) else null
            if (custom != null) {
                // Eigener Zielordner: Job-Schicht (Fortschritt, Abbrechen, Wiederholen). DownloadManager nur im Rückfall.
                val spec = DownloadSpec(
                    url = url, destDir = custom, fileName = baseName,
                    userAgent = userAgent?.takeIf { it.isNotBlank() },
                    cookie = PrivateBrowser.cookieFor(url, isPrivate)?.takeIf { it.isNotBlank() },
                    referer = referer?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
                )
                startJob(context, spec, isPrivate)
                Toast.makeText(context, "Download gestartet: $baseName", Toast.LENGTH_SHORT).show()
                return true
            }
            val name = baseName
            val request = DownloadManager.Request(uri)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setTitle(if (isPrivate) DownloadPrivateLogic.TITLE else name)
            if (!mimeType.isNullOrBlank()) request.setMimeType(mimeType)
            if (custom != null) {
                request.setDestinationUri(Uri.fromFile(java.io.File(custom.absolutePath, name)))
            } else {
                // Standardordner: öffentliches Downloads/Orbitly (für DownloadManager auch unter Scoped
                // Storage ohne Berechtigung erlaubt), sonst app-eigener Ordner ohne Berechtigung.
                try {
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Orbitly/$name")
                } catch (e: Exception) {
                    request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
                }
            }
            val ua = if (!userAgent.isNullOrBlank()) userAgent else null
            if (ua != null) request.addRequestHeader("User-Agent", ua)
            if (!referer.isNullOrBlank() && (referer.startsWith("http://") || referer.startsWith("https://"))) {
                request.addRequestHeader("Referer", referer)
            }
            val cookie = PrivateBrowser.cookieFor(url, isPrivate)
            if (!cookie.isNullOrBlank()) request.addRequestHeader("Cookie", cookie)
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(context, "Download gestartet: $name", Toast.LENGTH_SHORT).show()
            true
        } catch (e: Exception) {
            Toast.makeText(context, errorText(e), Toast.LENGTH_LONG).show()
            false
        }
    }


    /** Gültige http(s)-Adresse (max. 2048 Zeichen, mit Host) oder null. Kein file://, content://, data:. */
    internal fun validHttpUrl(raw: String?): String? {
        val s = raw?.trim() ?: return null
        if (s.isEmpty() || s.length > MAX_URL_LENGTH) return null
        if (s.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = try { Uri.parse(s) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return s
    }

    /** Erste http(s)-Adresse aus einem geteilten Text, ohne angehängte Satzzeichen; geprüft oder null. */
    internal fun firstUrlIn(text: String?): String? {
        if (text == null) return null
        val m = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE).find(text.take(MAX_SHARED_TEXT)) ?: return null
        return validHttpUrl(m.value.trimEnd('.', ',', ';', ')', ']', '!', '?', '\''))
    }

    /** Ergebnis von [parseDataUrl]. */
    internal class DataUrl(val mime: String, val bytes: ByteArray)

    /** Zerlegt "data:<mime>[;base64],<daten>"; null bei ungültiger Form. */
    internal fun parseDataUrl(url: String): DataUrl? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val header = url.substring(5, comma)
        val payload = url.substring(comma + 1)
        val parts = header.split(';').map { it.trim() }
        val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }
        val mime = parts.firstOrNull()?.takeIf { it.contains('/') }?.lowercase() ?: "text/plain"
        return try {
            val bytes = if (isBase64) {
                java.util.Base64.getDecoder().decode(java.net.URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").filter { !it.isWhitespace() })
            } else {
                java.net.URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray(Charsets.UTF_8)
            }
            DataUrl(mime, bytes)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** Ergänzt fehlende Dateiendung aus dem MIME-Typ ([ext] ohne Punkt, kann null sein). */
    internal fun nameWithExtension(name: String, ext: String?): String {
        val n = safeFileName(name)
        return if (n.substringAfterLast('.', "").isEmpty() && !ext.isNullOrBlank()) "$n.$ext" else n
    }

    /**
     * Speichert [bytes] als Datei im Download-Ordner (Standard Downloads/Orbitly über MediaStore, ohne Berechtigung ab API 29).
     * Rückgabe: Uri der Datei oder null bei Fehler (Hinweis wird angezeigt) bzw. wenn zuerst gefragt wird (dann speichert [DownloadTargetActivity]). Aufruf nicht auf dem Hauptthread
     * bei großen Daten; der Hinweis (Toast) wird auf dem Hauptthread gezeigt.
     */
    fun saveBytes(context: Context, bytes: ByteArray, name: String, mime: String?, dir: String? = null, skipAsk: Boolean = false): Uri? {
        val m = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') } ?: "application/octet-stream"
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(m)
        val fileName = nameWithExtension(name, ext)
        BrowserSettings.load(context)
        if (!skipAsk && BrowserSettings.askBeforeDownload) {
            val id = DownloadPending.put(DownloadPending.Request(null, null, null, m, null, bytes, fileName))
            try {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try {
                        DownloadTargetActivity.start(context.applicationContext, id)
                    } catch (e: Exception) {
                        DownloadPending.take(id)
                        toast(context, "Der Download wurde nicht gestartet: Die Frage nach Name und Ordner konnte nicht angezeigt werden.")
                    }
                }
            } catch (e: Exception) {
                DownloadPending.take(id)
            }
            return null
        }
        val custom = customDirOrNull(context, dir ?: BrowserSettings.downloadDir)
        if (custom != null) {
            try {
                val target = File(custom, DownloadTargetLogic.uniqueName(fileName) { File(custom, it).exists() })
                target.outputStream().use { it.write(bytes) }
                runCatching { MediaScannerConnection.scanFile(context.applicationContext, arrayOf(target.path), arrayOf(m), null) }
                toast(context, "${target.name} gespeichert in: ${DownloadsLogic.friendlyFolder(target.path)}")
                return Uri.fromFile(target)
            } catch (e: Exception) {
                toast(context, "In den gewählten Ordner kann nicht gespeichert werden. Die Datei kommt nach Downloads/Orbitly.")
            }
        }
        return try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, m)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Orbitly")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Speicher nicht verfügbar")
            try {
                resolver.openOutputStream(target)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Datei nicht beschreibbar")
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(target, done, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(target, null, null) }
                throw e
            }
            toast(context, "$fileName gespeichert in: Downloads/Orbitly")
            target
        } catch (e: Exception) {
            toast(context, errorText(e))
            null
        }
    }

    /** Speichert eine data:-Adresse (Base64 oder Prozent-kodiert). Name ohne Endung bekommt eine aus dem MIME-Typ. */
    fun saveDataUrl(context: Context, dataUrl: String, name: String?): Uri? {
        val parsed = parseDataUrl(dataUrl)
        if (parsed == null) {
            toast(context, "Diese Daten können nicht gespeichert werden.")
            return null
        }
        return saveBytes(context, parsed.bytes, name?.takeIf { it.isNotBlank() } ?: "download", parsed.mime)
    }

    private fun toast(context: Context, text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }
    }

    private const val MAX_URL_LENGTH = 2048
    private const val MAX_SHARED_TEXT = 8192

    /** Verständliche Fehlermeldung statt roher Ausnahmetexte. */
    internal fun errorText(e: Exception): String = when (e) {
        is SecurityException -> "Download nicht möglich: Der Speicherort ist nicht erlaubt."
        is IllegalArgumentException -> "Download nicht möglich: Die Adresse ist ungültig."
        is IllegalStateException -> "Download nicht möglich: Der Download-Dienst ist gerade nicht verfügbar."
        else -> "Download nicht möglich. Versuche es später erneut."
    }

    /** Entfernt Pfadanteile und unzulässige Zeichen; nie leer. */
    internal fun safeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.replace(Regex("[\\u0000-\\u001F:*?\"<>|]"), "_").trim().trim('.')
        return cleaned.ifBlank { "download" }.take(120)
    }
}
