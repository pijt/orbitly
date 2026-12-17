package app.orbitly

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.effect.Crop
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Schneidet eine fertige Vollbild-Aufnahme auf den gewählten Bereich zu (Media3 Transformer, Crop).
 *
 * Android 14 erlaubt pro MediaProjection nur ein VirtualDisplay. Deshalb wird erst der ganze Bildschirm
 * aufgenommen und danach zugeschnitten. Der Ton bleibt erhalten. Das Ergebnis landet als neue Datei in
 * Filme/Orbitly; die Vollbild-Datei wird nur gelöscht, wenn das Zuschneiden geklappt hat.
 */
object RecordingCropper {

    /** [onDone] bekommt die neue Adresse oder null (dann bleibt die Vollbild-Aufnahme erhalten). */
    fun crop(
        context: Context,
        source: Uri,
        region: RecordingLogic.Region,
        screenW: Int,
        screenH: Int,
        onDone: (Uri?) -> Unit,
    ) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post {
            val temp = File(app.cacheDir, "region_${System.currentTimeMillis()}.mp4")
            try {
                val n = RecordingLogic.cropNdc(region, screenW, screenH)
                val edited = EditedMediaItem.Builder(MediaItem.fromUri(source))
                    .setEffects(Effects(emptyList(), listOf(Crop(n[0], n[1], n[2], n[3]))))
                    .build()
                val transformer = Transformer.Builder(app)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            Thread {
                                val result = store(app, temp)
                                temp.delete()
                                if (result != null) {
                                    runCatching { app.contentResolver.delete(source, null, null) }
                                }
                                Handler(Looper.getMainLooper()).post { onDone(result) }
                            }.start()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            temp.delete()
                            onDone(null)
                        }
                    })
                    .build()
                transformer.start(edited, temp.absolutePath)
            } catch (e: Exception) {
                temp.delete()
                onDone(null)
            }
        }
    }

    private fun store(context: Context, file: File): Uri? {
        val target = ScreenshotStore.createVideo(context) ?: return null
        return try {
            file.inputStream().use { input ->
                ParcelFileDescriptor.AutoCloseOutputStream(target.second).use { out -> input.copyTo(out) }
            }
            ScreenshotStore.finishVideo(context, target.first, null)
            target.first
        } catch (e: Exception) {
            ScreenshotStore.discardVideo(context, target.first, null)
            null
        }
    }
}
