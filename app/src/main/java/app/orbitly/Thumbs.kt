package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(1024) // KB
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun supportsPreview(name: String): Boolean = when (FileSearchLogic.typeOf(name, false)) {
        SearchType.IMAGE, SearchType.VIDEO -> true
        SearchType.APK -> true
        else -> FileSearchLogic.extension(name) == "pdf"
    }

    /** Lädt (oder holt aus dem Cache) ein Vorschaubild; null, wenn keins möglich. Nicht auf dem Hauptthread aufrufen. */
    fun load(context: Context, item: FileItem, sizePx: Int): Bitmap? {
        if (item.isDir || !supportsPreview(item.name)) return null
        val key = "${item.path}|${item.modified}|$sizePx"
        cache.get(key)?.let { return it }
        val bmp = runCatching { create(context, item, sizePx) }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    fun clear() = cache.evictAll()

    /**
     * Vorschaubild für eine MediaStore-Uri (Galerie), ohne Dateipfad. [version] (z. B. Datum) macht den Cache-Schlüssel eindeutig.
     * Nicht auf dem Hauptthread aufrufen; null, wenn das System keins liefert.
     */
    fun loadMedia(context: Context, uri: android.net.Uri, sizePx: Int, version: Long = 0L): Bitmap? {
        val key = "$uri|$version|$sizePx"
        cache.get(key)?.let { return it }
        val bmp = runCatching {
            context.contentResolver.loadThumbnail(uri, android.util.Size(sizePx, sizePx), null)
        }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    private fun create(context: Context, item: FileItem, sizePx: Int): Bitmap? {
        val ext = FileSearchLogic.extension(item.name)
        return when {
            ext == "pdf" -> pdfPage(item.path, sizePx)
            ext == "apk" -> apkIcon(context, item.path, sizePx)
            FileSearchLogic.typeOf(item.name, false) == SearchType.VIDEO -> videoFrame(item.path, sizePx)
            else -> decodeScaled(item.path, sizePx)
        }
    }

    private fun decodeScaled(path: String, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun videoFrame(path: String, sizePx: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            val frame = r.getFrameAtTime(-1) ?: return null
            scaleDown(frame, sizePx)
        } finally {
            runCatching { r.release() }
        }
    }

    private fun pdfPage(path: String, sizePx: Int): Bitmap? {
        val pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        try {
            if (renderer.pageCount == 0) return null
            renderer.openPage(0).use { page ->
                val scale = sizePx.toFloat() / maxOf(page.width, page.height)
                val w = (page.width * scale).toInt().coerceAtLeast(1)
                val h = (page.height * scale).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bmp
            }
        } finally {
            renderer.close()
        }
    }

    private fun apkIcon(context: Context, path: String, sizePx: Int): Bitmap? {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(path, 0) ?: return null
        val ai = info.applicationInfo ?: return null
        ai.sourceDir = path
        ai.publicSourceDir = path
        val d = ai.loadIcon(pm) ?: return null
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        d.setBounds(0, 0, sizePx, sizePx)
        d.draw(c)
        return bmp
    }

    private fun scaleDown(src: Bitmap, sizePx: Int): Bitmap {
        val m = maxOf(src.width, src.height)
        if (m <= sizePx) return src
        val s = sizePx.toFloat() / m
        return Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true)
    }
}

private fun symbolFor(name: String, isDir: Boolean): Pair<String, Color> {
    if (isDir) return "DIR" to Color(0xFFF9A825)
    val ext = FileSearchLogic.extension(name)
    val label = if (ext.isEmpty()) "?" else ext.take(4).uppercase()
    val color = when (FileSearchLogic.typeOf(name, false)) {
        SearchType.IMAGE -> Color(0xFF43A047)
        SearchType.VIDEO -> Color(0xFFE53935)
        SearchType.AUDIO -> Color(0xFF8E24AA)
        SearchType.DOCUMENT -> Color(0xFF1E88E5)
        SearchType.ARCHIVE -> Color(0xFF6D4C41)
        SearchType.APK -> Color(0xFF00897B)
        else -> Color(0xFF757575)
    }
    return label to color
}

/** Dateityp-Symbol: farbige Kachel mit Endung bzw. "DIR" für Ordner. */
@Composable
fun FileTypeIcon(name: String, isDir: Boolean, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val (label, color) = symbolFor(name, isDir)
    Box(
        modifier.size(size).clip(RoundedCornerShape(6.dp)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = (size.value / 3.4f).sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Vorschaubild, wenn möglich, sonst das Dateityp-Symbol. */
@Composable
fun FileThumb(item: FileItem, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val context = LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    var bmp by remember(item.path, item.modified) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.path, item.modified, px) {
        if (Thumbs.supportsPreview(item.name) && !item.isDir) {
            bmp = withContext(Dispatchers.IO) { Thumbs.load(context.applicationContext, item, px) }
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            b.asImageBitmap(), item.name,
            modifier.size(size).clip(RoundedCornerShape(6.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        FileTypeIcon(item.name, item.isDir, modifier, size)
    }
}
