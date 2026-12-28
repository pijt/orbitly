package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.text.format.Formatter
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Titel, Künstler und Dauer einer Audiodatei (null = unbekannt). */
data class DupAudioInfo(val title: String?, val artist: String?, val durationMs: Long?)

/** Lädt Vorschaubilder für den Duplikatfinder im Hintergrund (IO) und merkt sie in einem LruCache. */
object DupPreviewLoader {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 16).toInt().coerceAtLeast(1024), // KB
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun isVideo(name: String) = OpenType.classify(null, name) == OpenType.Kind.VIDEO
    fun isImage(name: String) = OpenType.classify(null, name) == OpenType.Kind.IMAGE
    fun isAudio(name: String) = OpenType.classify(null, name) == OpenType.Kind.AUDIO

    /** Miniatur: Bild oder erstes Standbild eines Videos; null bei Audio/Fehlern. Blockiert: nur im Hintergrund. */
    fun thumbBlocking(item: FileItem, maxPx: Int): Bitmap? {
        val key = "${item.path}|${item.modified}|t|$maxPx"
        cache.get(key)?.let { return it }
        val bmp = runCatching {
            when {
                isImage(item.name) -> decodeImage(item.path, maxPx)
                isVideo(item.name) -> videoFrame(item.path, 0L, maxPx)
                else -> null
            }
        }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    /** Standbild eines Videos bei [ms]. Blockiert: nur im Hintergrund. */
    fun frameBlocking(item: FileItem, ms: Long, maxPx: Int): Bitmap? {
        val key = "${item.path}|${item.modified}|f$ms|$maxPx"
        cache.get(key)?.let { return it }
        val bmp = runCatching { videoFrame(item.path, ms, maxPx) }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    fun audioInfoBlocking(path: String): DupAudioInfo {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            DupAudioInfo(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() },
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() },
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 },
            )
        } catch (e: Exception) {
            DupAudioInfo(null, null, null)
        } finally {
            runCatching { r.release() }
        }
    }

    suspend fun thumb(item: FileItem, maxPx: Int): Bitmap? = withContext(Dispatchers.IO) { thumbBlocking(item, maxPx) }
    suspend fun frame(item: FileItem, ms: Long, maxPx: Int): Bitmap? = withContext(Dispatchers.IO) { frameBlocking(item, ms, maxPx) }
    suspend fun audioInfo(path: String): DupAudioInfo = withContext(Dispatchers.IO) { audioInfoBlocking(path) }

    private fun decodeImage(path: String, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun videoFrame(path: String, ms: Long, maxPx: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val us = ms.coerceAtLeast(0) * 1000L
            if (w > 0 && h > 0) {
                val scale = minOf(1f, maxPx.toFloat() / maxOf(w, h))
                r.getScaledFrameAtTime(
                    us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1),
                ) ?: r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } else {
                r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } finally {
            runCatching { r.release() }
        }
    }

    /** FileProvider-Uri für den Player. */
    fun uriFor(context: Context, path: String) =
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))
}

/** Text zu einer Audiodatei: "Titel – Künstler  Dauer"; lädt im Hintergrund. */
@Composable
fun dupAudioText(path: String): State<String?> = produceState<String?>(null, path) {
    val i = DupPreviewLoader.audioInfo(path)
    value = listOfNotNull(
        listOfNotNull(i.title, i.artist).joinToString(" – ").ifEmpty { null },
        i.durationMs?.let { FmLogic.formatDuration(it) },
    ).joinToString("  ").ifEmpty { "Keine Titeldaten" }
}

@Composable
private fun dupBitmap(item: FileItem, sizePx: Int): State<Bitmap?> =
    produceState<Bitmap?>(null, item.path, item.modified, sizePx) { value = DupPreviewLoader.thumb(item, sizePx) }

/** Kleines Vorschaubild; bei Audio bleibt die Fläche mit Text "Audio". */
@Composable
fun DupThumb(item: FileItem, size: Dp, modifier: Modifier = Modifier) {
    val density = LocalContext.current.resources.displayMetrics.density
    val bmp by dupBitmap(item, (size.value * density).toInt().coerceAtLeast(32))
    Box(
        modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (DupPreviewLoader.isAudio(item.name)) {
            Text("Audio", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DupDetails(item: FileItem, showPath: Boolean) {
    val context = LocalContext.current
    val info by produceState<FileMeta.Info?>(null, item.path) {
        value = withContext(Dispatchers.IO) { FileMeta.info(item.path) }
    }
    Column {
        Text(item.name, style = MaterialTheme.typography.bodyLarge)
        val i = info
        Text(
            DupSimilarLogic.detailParts(Formatter.formatShortFileSize(context, item.size), i?.durationMs, i?.width, i?.height)
                .joinToString("  "),
            style = MaterialTheme.typography.bodySmall,
        )
        if (DupPreviewLoader.isAudio(item.name)) {
            val t by dupAudioText(item.path)
            t?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        if (showPath) Text(item.path, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DupBigImage(item: FileItem, sizePx: Int, atMs: Long?, modifier: Modifier = Modifier) {
    // Erst nach dem Laden „Keine Vorschau“ melden, vorher den Ladezustand zeigen
    val loaded by produceState<Pair<Boolean, Bitmap?>>(false to null, item.path, item.modified, sizePx, atMs) {
        value = true to (if (atMs == null) DupPreviewLoader.thumb(item, sizePx) else DupPreviewLoader.frame(item, atMs, sizePx))
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = loaded.second
        if (b != null) Image(b.asImageBitmap(), item.name, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
        else Text(if (loaded.first) "Keine Vorschau möglich" else "Vorschau wird geladen …", style = MaterialTheme.typography.labelSmall)
    }
}

/** Große Vorschau einer Datei: Bild groß, Video als Standbild mit "Abspielen", Audio als Text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DupPreviewDialog(item: FileItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.statusBarsPadding().navigationBarsPadding().padding(12.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!DupPreviewLoader.isAudio(item.name)) {
                    DupBigImage(item, 1600, if (DupPreviewLoader.isVideo(item.name)) 0L else null, Modifier.fillMaxWidth().height(420.dp))
                }
                DupDetails(item, showPath = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (DupPreviewLoader.isVideo(item.name)) {
                        OutlinedButton(onClick = {
                            VideoPlayerActivity.start(context, listOf(DupPreviewLoader.uriFor(context, item.path)), 0)
                        }) { Text("Abspielen") }
                    }
                    OutlinedButton(onClick = onDismiss) { Text("Schließen") }
                }
            }
        }
    }
}

/** Nebeneinander-Ansicht zweier Dateien; bei Videos zusätzlich Standbilder bei 0 %, 50 % und 100 %. */
@Composable
fun DupCompareDialog(a: FileItem, b: FileItem, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Vergleich", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Row(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DupCompareColumn(a, Modifier.weight(1f))
                    DupCompareColumn(b, Modifier.weight(1f))
                }
                OutlinedButton(onClick = onDismiss) { Text("Schließen") }
            }
        }
    }
}

@Composable
private fun DupCompareColumn(item: FileItem, modifier: Modifier) {
    val dur by produceState<Long?>(null, item.path) {
        value = withContext(Dispatchers.IO) { FileMeta.info(item.path).durationMs }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!DupPreviewLoader.isAudio(item.name)) {
            DupBigImage(item, 800, if (DupPreviewLoader.isVideo(item.name)) 0L else null, Modifier.fillMaxWidth())
        }
        DupDetails(item, showPath = true)
        if (DupPreviewLoader.isVideo(item.name)) {
            val positions = DupSimilarLogic.framePositionsMs(dur)
            val labels = DupSimilarLogic.frameLabels()
            positions.forEachIndexed { i, ms ->
                Text(labels.getOrElse(i) { "" }, style = MaterialTheme.typography.labelSmall)
                DupBigImage(item, 600, ms, Modifier.fillMaxWidth())
            }
        }
    }
}
