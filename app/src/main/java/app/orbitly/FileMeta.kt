package app.orbitly

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Medien-Metadaten (Dauer, Auflösung, Bitrate) lokaler Dateien, mit Cache. Die Abfragefunktionen blockieren: nicht im UI-Thread aufrufen. */
object FileMeta {
    data class Info(val durationMs: Long?, val width: Int?, val height: Int?, val bitrate: Int?)

    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv",
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma",
    )

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")

    private val cache = LruCache<String, Info>(2000)

    /** true, wenn die Endung nach Audio/Video aussieht (nur dann wird gelesen). */
    fun isMedia(name: String): Boolean = FmLogic.extension(name) in MEDIA_EXTENSIONS

    /** true, wenn die Endung nach einem Bild aussieht (nur Breite und Höhe werden gelesen). */
    fun isImage(name: String): Boolean = FmLogic.extension(name) in IMAGE_EXTENSIONS

    /** Bereits geladene Info oder null (nie blockierend). */
    fun cached(path: String): Info? = cache.get(path)

    fun durationMsCached(path: String): Long? = cache.get(path)?.durationMs

    fun durationMs(path: String): Long? = info(path).durationMs

    /** Breite x Höhe oder null (Audio, unbekannt). */
    fun resolution(path: String): Pair<Int, Int>? {
        val i = info(path)
        val w = i.width
        val h = i.height
        return if (w != null && h != null) w to h else null
    }

    /** Bitrate in Bit/s oder null. */
    fun bitrate(path: String): Int? = info(path).bitrate

    /** Lädt Info und merkt sie (auch Fehlschläge, damit nicht erneut gelesen wird). */
    fun info(path: String): Info {
        cache.get(path)?.let { return it }
        val result = read(path)
        cache.put(path, result)
        return result
    }

    /** Lädt alle [paths] im Hintergrund (IO) und ruft danach [onDone] auf, damit die Liste neu sortiert werden kann. */
    suspend fun preload(
        paths: List<String>,
        onDone: () -> Unit = {},
        /** (bewertet, gesamt); kommt aus dem IO-Thread, Aufrufer drosselt und setzt UI-State thread-sicher. */
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ) {
        val finished = withContext(Dispatchers.IO) {
            var n = 0
            for (it in paths) {
                if (isCancelled() || !isActive) return@withContext false
                if (cache.get(it) == null && (isMedia(it) || isImage(it))) info(it)
                onProgress(++n, paths.size)
            }
            true
        }
        if (finished) onDone()
    }

    fun clear() = cache.evictAll()

    private fun read(path: String): Info {
        if (isImage(path)) {
            return try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                Info(null, o.outWidth.takeIf { it > 0 }, o.outHeight.takeIf { it > 0 }, null)
            } catch (e: Exception) {
                Info(null, null, null, null)
            }
        }
        if (!isMedia(path)) return Info(null, null, null, null)
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            fun s(k: Int) = r.extractMetadata(k)
            Info(
                durationMs = s(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 },
                width = s(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()?.takeIf { it > 0 },
                height = s(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()?.takeIf { it > 0 },
                bitrate = s(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.takeIf { it > 0 },
            )
        } catch (e: Exception) {
            Info(null, null, null, null)
        } finally {
            runCatching { r.release() }
        }
    }
}
