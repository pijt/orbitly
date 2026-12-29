package app.orbitly

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** Speichert Screenshots und Videos in Bilder/Orbitly und Filme/Orbitly und teilt Bilder. */
object ScreenshotStore {

    /** Android 10 verlangt mit dem klassischen Dateizugriff auch für eigene Bilder das Speicherrecht. */
    val SAVE_FAILED: String
        get() = if (Build.VERSION.SDK_INT == 29 && !FileSettings.allFilesAccess()) {
            "Speichern fehlgeschlagen. Bitte in den Einstellungen unter Berechtigungen den Dateizugriff erlauben."
        } else {
            "Speichern fehlgeschlagen. Ist noch genug Speicher frei?"
        }

    /** Paket der App, aus der der Screenshot stammt. Wird für das Wasserzeichen gebraucht. */
    @Volatile
    var watermarkPackage: String? = null

    /**
     * Gibt die Adresse des gespeicherten Bildes zurück oder null bei einem Fehler.
     * [name] ist optional (zum Beispiel für Serien); ohne Angabe gilt [imageName] mit der aktuellen Zeit.
     */
    fun save(context: Context, bitmap: Bitmap, name: String? = null): Uri? = try {
        write(context, bitmap, name)
    } catch (e: Exception) {
        // z. B. Speicher voll oder Medienbibliothek nicht erreichbar
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /**
     * Speichert abseits des Hauptthreads (PNG großer Bilder dauert spürbar) und meldet sich auf dem Hauptthread.
     * [recycle]: das Bild gehört danach niemandem mehr und wird freigegeben.
     */
    fun saveAsync(context: Context, bitmap: Bitmap, recycle: Boolean = false, onDone: (Uri?) -> Unit) {
        val app = context.applicationContext
        Thread {
            val uri = save(app, bitmap)
            if (recycle) bitmap.recycle()
            Handler(Looper.getMainLooper()).post { onDone(uri) }
        }.start()
    }

    private fun write(context: Context, bitmap: Bitmap, name: String?): Uri? {
        val toWrite = if (AppSettings.watermark) withWatermark(context, bitmap) else bitmap
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name ?: imageName(Date()))
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Orbitly")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("Kein Ausgabestrom")
            val ok = stream.use { toWrite.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!ok) throw IOException("PNG konnte nicht geschrieben werden")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        } finally {
            // Die Kopie mit Wasserzeichen gehört dieser Funktion; das Original gehört dem Aufrufer.
            if (toWrite !== bitmap) toWrite.recycle()
        }
    }

    /** Dateiname eines Screenshots, z. B. Orbitly_20261214_093005.png. */
    fun imageName(date: Date): String =
        "Orbitly_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(date) + ".png"

    fun share(context: Context, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Screenshot teilen")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    /** Zeichnet das Symbol der Quell-App unten rechts ins Bild, ohne Symbol den Namen der App. */
    private fun withWatermark(context: Context, source: Bitmap): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
        val canvas = Canvas(out)
        val size = (min(out.width, out.height) * 0.07f).toInt().coerceAtLeast(32)
        val margin = size / 2

        val icon: Drawable? = watermarkPackage?.let { pkg ->
            runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()
        }
        if (icon != null) {
            icon.setBounds(
                out.width - size - margin,
                out.height - size - margin,
                out.width - margin,
                out.height - margin,
            )
            icon.draw(canvas)
        } else {
            val paint = Paint().apply {
                color = Color.WHITE
                textSize = size * 0.5f
                isAntiAlias = true
                textAlign = Paint.Align.RIGHT
                setShadowLayer(4f, 0f, 0f, Color.BLACK)
            }
            canvas.drawText("Orbitly", (out.width - margin).toFloat(), (out.height - margin).toFloat(), paint)
        }
        return out
    }

    // --- Video ---

    /** Öffnet genau dieses Video im eingebauten Betrachter. */
    fun viewVideoIntent(context: Context, uri: Uri): Intent =
        Intent(context, ViewerActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/mp4")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Teilen-Auswahl für genau dieses Video. */
    fun shareVideoIntent(uri: Uri): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Aufnahme teilen").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Legt eine leere Videodatei an. Gibt Adresse und Schreibzugriff zurück oder null. */
    fun createVideo(context: Context): Pair<Uri, ParcelFileDescriptor>? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Orbitly_$stamp.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Orbitly")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = runCatching { resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return null
        val pfd = try {
            resolver.openFileDescriptor(uri, "w")
        } catch (e: Exception) {
            null
        }
        if (pfd == null) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        return Pair(uri, pfd)
    }

    fun finishVideo(context: Context, uri: Uri, pfd: ParcelFileDescriptor?) {
        runCatching { pfd?.close() }
        val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        runCatching { context.contentResolver.update(uri, values, null, null) }
    }

    fun discardVideo(context: Context, uri: Uri, pfd: ParcelFileDescriptor?) {
        runCatching { pfd?.close() }
        runCatching { context.contentResolver.delete(uri, null, null) }
    }
}
