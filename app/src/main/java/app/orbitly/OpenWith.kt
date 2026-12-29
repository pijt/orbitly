package app.orbitly

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast

/** Reine Typlogik (ohne Android-Abhängigkeit, testbar). */
object OpenType {
    enum class Kind { VIDEO, AUDIO, IMAGE, PDF, TEXT, OTHER }

    val TEXT_EXTENSIONS: Set<String> = setOf(
        "txt", "md", "log", "json", "xml", "csv", "ini", "conf", "cfg", "properties", "yml", "yaml",
        "html", "htm", "css", "js", "kt", "java", "py", "sh", "gradle", "toml", "srt", "vtt", "ass",
    )
    private val VIDEO_EXT = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv", "mpg", "mpeg")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "wma", "amr", "mka")
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** MIME hat Vorrang (außer leer/unbestimmt), sonst Endung des Namens. */
    fun classify(mime: String?, name: String): Kind {
        val m = (mime ?: "").lowercase().substringBefore(';').trim()
        val ext = extension(name)
        return when {
            m.startsWith("video/") -> Kind.VIDEO
            m.startsWith("audio/") -> Kind.AUDIO
            m.startsWith("image/") -> Kind.IMAGE
            m == "application/pdf" -> Kind.PDF
            m.startsWith("text/") || m == "application/json" || m == "application/xml" -> Kind.TEXT
            ext in VIDEO_EXT -> Kind.VIDEO
            ext in AUDIO_EXT -> Kind.AUDIO
            ext in IMAGE_EXT -> Kind.IMAGE
            ext == "pdf" -> Kind.PDF
            ext in TEXT_EXTENSIONS -> Kind.TEXT
            else -> Kind.OTHER
        }
    }

    /** Schlüssel für „Standard-App merken“: Endung, sonst Oberkategorie des MIME-Typs. */
    fun defaultKey(mime: String?, name: String): String {
        val ext = extension(name)
        if (ext.isNotEmpty()) return "ext_$ext"
        val m = (mime ?: "").lowercase().substringBefore(';').trim()
        return if (m.isEmpty() || m == "*/*") "mime_other" else "mime_" + m.substringBefore('/')
    }

    /** Intern öffnen (Player/Betrachter), wenn kein Chooser erzwungen ist. */
    fun opensInternally(kind: Kind): Boolean = kind != Kind.OTHER

    /** http(s)-Links zu Bild/PDF/Text kann der Betrachter nicht direkt öffnen → Download-Hinweis. */
    fun needsDownloadHint(scheme: String?, kind: Kind): Boolean {
        val sc = (scheme ?: "").lowercase()
        return (sc == "http" || sc == "https") && (kind == Kind.IMAGE || kind == Kind.PDF || kind == Kind.TEXT)
    }
}

object OpenWith {
    private const val PREFS = "open_with"
    const val EXTRA_KEY = "app.orbitly.openwith.KEY"

    /**
     * Öffnet [uri]. chooser=false: interne Viewer/Player, sonst gemerkte Standard-App bzw. System-Chooser.
     * chooser=true („Öffnen mit“): immer System-Chooser, gewählte App wird als Standard gemerkt.
     * [siblings]: Dateien gleicher Art aus demselben Ordner in angezeigter Reihenfolge (nur eigene Uris), [uri] steht an [index].
     */
    fun open(context: Context, uri: Uri, mime: String?, chooser: Boolean, siblings: List<Uri> = emptyList(), index: Int = 0) {
        val name = displayName(context, uri)
        val resolvedMime = mime?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(OpenType.extension(name))
            ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: "*/*"
        val kind = OpenType.classify(resolvedMime, name)
        try {
            if (!chooser && OpenType.needsDownloadHint(uri.scheme, kind)) {
                offerDownload(context, uri)
                return
            }
            if (!chooser && OpenType.opensInternally(kind)) {
                if (kind == OpenType.Kind.VIDEO || kind == OpenType.Kind.AUDIO) {
                    if (siblings.getOrNull(index) == uri) VideoPlayerActivity.start(context, siblings, index)
                    else VideoPlayerActivity.start(context, listOf(uri))
                } else {
                    val view = Intent(context, ViewerActivity::class.java).setDataAndType(uri, resolvedMime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (kind == OpenType.Kind.IMAGE && siblings.size > 1 && siblings.getOrNull(index) == uri) {
                        val all = siblings.map { it.toString() }
                        if (PlaylistHandoff.needsHandoff(all.size)) {
                            view.putExtra(PlaylistHandoff.EXTRA_TOKEN, PlaylistHandoff.put(all, index))
                        } else {
                            view.putStringArrayListExtra(ViewerActivity.EXTRA_SIBLINGS, ArrayList(all))
                        }
                    }
                    start(context, view)
                }
                return
            }
            val key = OpenType.defaultKey(resolvedMime, name)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, resolvedMime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val pkg = if (chooser) null else defaultApp(context, key)
            if (pkg != null && context.packageManager.queryIntentActivities(view.setPackage(pkg), 0).isNotEmpty()) {
                start(context, view)
                return
            }
            view.setPackage(null)
            val receiver = PendingIntent.getBroadcast(
                context, key.hashCode(),
                Intent(context, OpenWithChosenReceiver::class.java).putExtra(EXTRA_KEY, key),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            start(context, Intent.createChooser(view, null, receiver.intentSender))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Keine App gefunden, die diese Datei öffnen kann", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Die Datei lässt sich nicht öffnen. Bitte prüfen, ob sie noch vorhanden ist.", Toast.LENGTH_LONG).show()
        }
    }

    /** Link-Hinweis: "Erst herunterladen" mit Knopf (Dialog); ohne Activity nur Hinweistext. */
    private fun offerDownload(context: Context, uri: Uri) {
        val url = Downloader.validHttpUrl(uri.toString())
        if (context is android.app.Activity && url != null && !context.isFinishing) {
            android.app.AlertDialog.Builder(context)
                .setTitle("Erst herunterladen")
                .setMessage("Diese Datei liegt im Netz. Bitte zuerst herunterladen, dann öffnen.")
                .setPositiveButton("Herunterladen") { _, _ -> Downloader.enqueue(context, url, null, null, null) }
                .setNegativeButton("Abbrechen", null)
                .show()
        } else {
            Toast.makeText(context, "Bitte die Datei zuerst herunterladen, dann öffnen", Toast.LENGTH_LONG).show()
        }
    }

    /** Dateiname: bei content:// aus OpenableColumns, sonst letztes Pfadsegment. */
    private fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            val n = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            if (!n.isNullOrBlank()) return n
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: ""
    }

    fun defaultApp(context: Context, key: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)

    fun setDefaultApp(context: Context, key: String, pkg: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, pkg).apply()
    }

    fun clearDefaults(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun start(context: Context, intent: Intent) {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

/** Empfängt die im Chooser gewählte App und merkt sie als Standard für den Dateityp. */
class OpenWithChosenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(OpenWith.EXTRA_KEY) ?: return
        val comp = intent.getParcelableExtra<android.content.ComponentName>(Intent.EXTRA_CHOSEN_COMPONENT) ?: return
        OpenWith.setDefaultApp(context, key, comp.packageName)
    }
}
