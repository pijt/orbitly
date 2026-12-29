package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Vorschaubilder der Funde: begrenzt gelesen und verkleinert dekodiert, nie die ganze Datei im Speicher. */
object RecPreview {
    private const val MAX_READ = 40L * 1024 * 1024
    private const val MAX_SHELL = 16 * 1024 * 1024
    private const val CACHE_KB = 12 * 1024
    private val permits = Semaphore(2)
    private val cache = object : LruCache<String, Bitmap>(CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private fun key(session: RecSession, entry: RecEntry) = "${System.identityHashCode(session)}|${entry.key}|${entry.found.id}"

    fun cached(session: RecSession, entry: RecEntry): Bitmap? = cache.get(key(session, entry))

    suspend fun load(context: Context, session: RecSession, entry: RecEntry, sizePx: Int): Bitmap? =
        cached(session, entry) ?: permits.withPermit {
            withContext(Dispatchers.IO) {
                val bmp = try {
                    val shell = entry.found.location as? RecLocation.ShellPath
                    if (shell != null) {
                        readShell(shell.path, entry.found.sizeBytes)?.let { b -> decode(sizePx) { ByteArrayInputStream(b) } }
                    } else {
                        decode(sizePx) { open(context, session, entry) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                }
                bmp?.also { cache.put(key(session, entry), it) }
            }
        }

    /** Über Shizuku nur einmal und höchstens [MAX_SHELL] Bytes lesen; größere Bilder bleiben ohne Vorschau. */
    private fun readShell(path: String, size: Long): ByteArray? {
        if (size > MAX_SHELL) return null
        val out = ByteArrayOutputStream()
        RecControl.gateway.copyShell(path, out) { out.size() > MAX_SHELL }
        return out.toByteArray().takeIf { it.size <= MAX_SHELL }
    }

    private fun open(context: Context, session: RecSession, entry: RecEntry): InputStream? =
        when (val loc = entry.found.location) {
            is RecLocation.Extents -> session.source?.let {
                val max = if (entry.found.sizeBytes > 0) minOf(entry.found.sizeBytes, MAX_READ) else MAX_READ
                RecExtentStream(it, loc.list, max)
            }
            else -> RecControl.openExisting(context, loc)
        }

    private fun decode(sizePx: Int, open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(BufferedInputStream(it, 64 * 1024), null, bounds) } ?: Unit
        val sample = sampleFor(bounds.outWidth, bounds.outHeight, sizePx) ?: return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return open()?.use { BitmapFactory.decodeStream(BufferedInputStream(it, 64 * 1024), null, opts) }
    }

    /** Verkleinerung, bis die längere Seite höchstens doppelt so groß wie die Anzeige ist; null bei unsinnigen Maßen. */
    internal fun sampleFor(width: Int, height: Int, sizePx: Int): Int? {
        if (width <= 0 || height <= 0 || sizePx <= 0) return null
        var sample = 1
        while (maxOf(width, height) / sample > sizePx * 2L) sample *= 2
        return sample
    }
}

/** Vorschau bei Bildern, sonst die Endung als Text. Wird erst geladen, wenn die Zeile sichtbar ist. */
@Composable
fun RecThumb(session: RecSession, entry: RecEntry) {
    val context = LocalContext.current
    var bitmap by remember(entry) { mutableStateOf(RecPreview.cached(session, entry)) }
    if (entry.found.kind == RecKind.IMAGE && bitmap == null) {
        LaunchedEffect(entry) { bitmap = RecPreview.load(context, session, entry, 160) }
    }
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) {
            // Zierde: Name und Art stehen daneben als Text.
            Image(b.asImageBitmap(), contentDescription = null, modifier = Modifier.size(56.dp), contentScale = ContentScale.Crop)
        } else {
            Text(
                RecNames.safeExtension(entry.found.extension).take(4).uppercase().ifEmpty { "?" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}
