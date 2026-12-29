package app.orbitly

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.Toast
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Reine Größenlogik für PDF-Seiten (testbar). */
object PdfLogic {
    /** Obergrenze für eine Seiten-Bitmap (Bytes) und für den Cache. */
    const val MAX_PAGE_BYTES = 40 * 1024 * 1024
    const val CACHE_BYTES = 64 * 1024 * 1024

    /** Zielgröße in Pixeln: Breite gewünscht, Höhe nach Seitenverhältnis; bei Überschreitung von [maxBytes] verkleinert. */
    fun cappedSize(width: Int, pageW: Int, pageH: Int, maxBytes: Int = MAX_PAGE_BYTES): Pair<Int, Int> {
        val pw = pageW.coerceAtLeast(1)
        var w = width.coerceAtLeast(1)
        var h = Math.round(w.toDouble() * pageH / pw).toInt().coerceAtLeast(1)
        val bytes = w.toLong() * h * 4
        if (bytes > maxBytes) {
            val f = Math.sqrt(maxBytes.toDouble() / bytes)
            w = (w * f).toInt().coerceAtLeast(1)
            h = (h * f).toInt().coerceAtLeast(1)
        }
        return w to h
    }

    const val MAX_ZOOM = 5f

    /** Seitenmaße nach Drehung (90/270 vertauscht Breite und Höhe). */
    fun rotatedSize(w: Int, h: Int, rotation: Int): Pair<Int, Int> =
        if (Math.floorMod(rotation, 180) == 90) h to w else w to h

    /** Breite für den Renderer der ungedrehten Seite, damit die gedrehte Seite [displayWidth] breit wird. */
    fun renderWidthFor(displayWidth: Int, pageW: Int, pageH: Int, rotation: Int): Int {
        if (Math.floorMod(rotation, 180) != 90) return displayWidth.coerceAtLeast(1)
        return Math.round(displayWidth.toDouble() * pageW / pageH.coerceAtLeast(1)).toInt().coerceAtLeast(1)
    }

    /** Render-Stufe zum Zoom: in 0,5er-Schritten aufgerundet (weniger Neuberechnungen beim Pinch). */
    fun renderBucket(zoom: Float): Float = (Math.ceil(zoom.coerceIn(1f, MAX_ZOOM) * 2.0) / 2.0).toFloat()

    /** Horizontale Verschiebung (Mitte = 0) begrenzen: Seite ist viewW*zoom breit. */
    fun clampPanX(panX: Float, zoom: Float, viewW: Float): Float {
        val max = (viewW * (zoom - 1f) / 2f).coerceAtLeast(0f)
        return panX.coerceIn(-max, max)
    }

    /** Scroll-Korrektur, damit der Punkt [focusY] (ab Oberkante) beim Zoomen von [oldZoom] auf [newZoom] stehen bleibt. */
    fun scrollDelta(absScroll: Float, focusY: Float, oldZoom: Float, newZoom: Float): Float =
        (absScroll + focusY) * (newZoom / oldZoom - 1f)
}

/** Zoom/Pan-Mathematik des Bildbetrachters (rein, getestet in ViewerMathTest). Ursprung = Bildmitte. */
object ZoomMath {
    const val MAX_SCALE = 8f
    const val DOUBLE_TAP_SCALE = 3f

    /** Größe des eingepassten Bildes bei Zoom 1 nach Drehung (rotation in Grad, Vielfache von 90). */
    fun extent(contentW: Int, contentH: Int, viewW: Int, viewH: Int, rotation: Int): Pair<Float, Float> {
        if (contentW <= 0 || contentH <= 0 || viewW <= 0 || viewH <= 0) return viewW.toFloat() to viewH.toFloat()
        val fit = minOf(viewW.toFloat() / contentW, viewH.toFloat() / contentH)
        val w = contentW * fit
        val h = contentH * fit
        return if (Math.floorMod(rotation, 180) == 90) h to w else w to h
    }

    /** Größte erlaubte Verschiebung je Achse (0, wenn das Bild kleiner als die Ansicht ist). */
    fun maxPan(extent: Float, view: Float, scale: Float): Float = ((extent * scale - view) / 2f).coerceAtLeast(0f)

    fun clampOffset(ox: Float, oy: Float, scale: Float, extW: Float, extH: Float, viewW: Float, viewH: Float): Pair<Float, Float> {
        val mx = maxPan(extW, viewW, scale)
        val my = maxPan(extH, viewH, scale)
        return ox.coerceIn(-mx, mx) to oy.coerceIn(-my, my)
    }

    /** Neuer Versatz, damit der Punkt [fx],[fy] (relativ zur Mitte) beim Zoomen unter dem Finger bleibt. */
    fun zoomAround(scale: Float, ox: Float, oy: Float, newScale: Float, fx: Float, fy: Float): Pair<Float, Float> {
        val r = newScale / scale
        return (fx - (fx - ox) * r) to (fy - (fy - oy) * r)
    }

    /** Doppeltipp: bei Zoom > 1 zurück auf 1, sonst auf [DOUBLE_TAP_SCALE] an der Tipp-Stelle. Ergebnis: Skalierung, Versatz. */
    fun doubleTap(scale: Float, ox: Float, oy: Float, tapX: Float, tapY: Float): Triple<Float, Float, Float> {
        if (scale > 1.01f) return Triple(1f, 0f, 0f)
        val (nx, ny) = zoomAround(scale, ox, oy, DOUBLE_TAP_SCALE, tapX, tapY)
        return Triple(DOUBLE_TAP_SCALE, nx, ny)
    }
}

/** Reihenfolge der Bilder eines Ordners (rein, getestet in ViewerMathTest). */
object SiblingLogic {
    /** Natürliche Sortierung: Zahlenblöcke numerisch, Rest ohne Groß/Klein. */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                var ie = i
                while (ie < a.length && a[ie].isDigit()) ie++
                var je = j
                while (je < b.length && b[je].isDigit()) je++
                val na = a.substring(i, ie).trimStart('0')
                val nb = b.substring(j, je).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ie
                j = je
            } else {
                val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    fun sortNatural(names: List<String>): List<String> = names.sortedWith { x, y -> naturalCompare(x, y) }

    /** Nachbar-Index (ohne Umbruch) oder -1. */
    fun neighbor(size: Int, index: Int, delta: Int): Int {
        val n = index + delta
        return if (n in 0 until size) n else -1
    }
}

/** Diashow-Fortschaltung (rein, getestet in SlideshowLogicTest). */
object SlideshowLogic {
    const val INTERVAL_MS = 3000L
    /** Wählbare Intervalle in Sekunden. */
    val INTERVALS_S = listOf(2, 3, 5, 10, 15, 30)

    /** Nächstes Intervall in der Liste (mit Umbruch); unbekannte Werte landen beim Standard (3 s). */
    fun nextInterval(currentS: Int): Int {
        val i = INTERVALS_S.indexOf(currentS)
        return if (i < 0) INTERVAL_MS.toInt() / 1000 else INTERVALS_S[(i + 1) % INTERVALS_S.size]
    }

    /** Nächster Index mit Umbruch an das Ende; -1 bei leerer Liste. */
    fun next(size: Int, index: Int): Int = if (size <= 0) -1 else (index + 1) % size
}

/** Bildinfo: Basisdaten plus EXIF-Grundwerte (alle optional). */
data class ImageInfo(
    val name: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val make: String? = null,
    val model: String? = null,
    val dateTaken: String? = null,
    val exposure: String? = null,
    val fNumber: String? = null,
    val iso: String? = null,
    val focalLength: String? = null,
    val orientation: Int = 0,
)

/** Textaufbereitung der Bildinfo (rein, getestet). */
object ImageInfoLogic {
    /** EXIF-Datum "2024:05:17 14:03:22" → "17.05.2024 14:03:22"; sonst unverändert. */
    fun formatDate(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val m = Regex("""(\d{4}):(\d{2}):(\d{2}) (\d{2}:\d{2}:\d{2})""").matchEntire(raw.trim()) ?: return raw.trim()
        return "${m.groupValues[3]}.${m.groupValues[2]}.${m.groupValues[1]} ${m.groupValues[4]}"
    }

    /** Belichtungszeit in Sekunden → "1/250 s" bzw. "2 s". */
    fun formatExposure(seconds: Double): String? {
        if (seconds <= 0.0) return null
        return if (seconds >= 1.0) "${trim(seconds)} s" else "1/${Math.round(1.0 / seconds)} s"
    }

    private fun trim(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(java.util.Locale.GERMANY, v)

    fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(java.util.Locale.GERMANY, bytes / 1024.0)
        else -> "%.1f MB".format(java.util.Locale.GERMANY, bytes / 1048576.0)
    }

    /** Zeilen "Beschriftung: Wert" nur für vorhandene Werte. */
    fun lines(i: ImageInfo): List<String> = buildList {
        add("Name: ${i.name}")
        if (i.width > 0 && i.height > 0) add("Größe: ${i.width} × ${i.height} Pixel")
        formatSize(i.sizeBytes).takeIf { it.isNotEmpty() }?.let { add("Dateigröße: $it") }
        val cam = listOfNotNull(i.make?.trim()?.takeIf { it.isNotEmpty() }, i.model?.trim()?.takeIf { it.isNotEmpty() })
            .let { parts -> if (parts.size == 2 && parts[1].startsWith(parts[0], ignoreCase = true)) listOf(parts[1]) else parts }
        if (cam.isNotEmpty()) add("Kamera: ${cam.joinToString(" ")}")
        formatDate(i.dateTaken)?.let { add("Aufgenommen: $it") }
        i.exposure?.let { add("Belichtung: $it") }
        i.fNumber?.let { add("Blende: f/$it") }
        i.iso?.let { add("ISO: $it") }
        i.focalLength?.let { add("Brennweite: $it mm") }
    }
}

/** Liest EXIF-Grundwerte mit dem Framework-ExifInterface (nur Lesen, nichts wird geschrieben). */
object ImageInfoReader {
    fun read(context: Context, uri: Uri, name: String, width: Int, height: Int): ImageInfo {
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) size = it.getLong(0)
            }
        }
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { st ->
                val e = android.media.ExifInterface(st)
                ImageInfo(
                    name, size, width, height,
                    make = e.getAttribute(android.media.ExifInterface.TAG_MAKE),
                    model = e.getAttribute(android.media.ExifInterface.TAG_MODEL),
                    dateTaken = e.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: e.getAttribute(android.media.ExifInterface.TAG_DATETIME),
                    exposure = ImageInfoLogic.formatExposure(e.getAttributeDouble(android.media.ExifInterface.TAG_EXPOSURE_TIME, 0.0)),
                    fNumber = e.getAttributeDouble(android.media.ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { trimNum(it) },
                    iso = (e.getAttribute("ISOSpeedRatings") ?: e.getAttribute("PhotographicSensitivity")),
                    focalLength = e.getAttributeDouble(android.media.ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { trimNum(it) },
                    orientation = e.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 0),
                )
            }
        }.getOrNull() ?: ImageInfo(name, size, width, height)
    }

    private fun trimNum(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(java.util.Locale.GERMANY, v)
}

/** Zwei-Finger-Geste (Zoom + Verschieben) vor den Kindern; Ein-Finger-Bewegung wird nicht verbraucht. */
private fun Modifier.pinchPan(onGesture: (centroid: Offset, pan: Offset, zoom: Float, pointers: Int) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pointers = event.changes.count { it.pressed }
                if (pointers >= 2) {
                    onGesture(event.calculateCentroid(), event.calculatePan(), event.calculateZoom(), pointers)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } else if (pointers == 1) {
                    onGesture(event.calculateCentroid(), event.calculatePan(), 1f, 1)
                }
            } while (event.changes.any { it.pressed })
        }
    }

/** Eingebauter Betrachter für Bilder, PDF, Video und Musik. */
class ViewerActivity : ComponentActivity() {
    /** Löschen über den System-Papierkorb; hält auch den Stand für „Rückgängig“ aus dem Papierkorb des Dateimanagers. */
    private val trash = GalleryTrashHost(activity = this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        @Suppress("DEPRECATION")
        val uri: Uri? = intent.data ?: intent.getParcelableExtra(Intent.EXTRA_STREAM)
        originalBrightness = window.attributes.screenBrightness
        if (uri == null) {
            val shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            if (shared != null) {
                setContent {
                    FloatTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Framed("Geteilter Text", { onBackPressedDispatcher.onBackPressed() }) {
                                TextEditorScreen(null, shared)
                            }
                        }
                    }
                }
                return
            }
            finish()
            return
        }
        val type = (intent.type ?: contentResolver.getType(uri) ?: "").lowercase()
        val name = displayName(uri)
        val kind = when {
            type.startsWith("image/") -> Kind.IMAGE
            type == "application/pdf" -> Kind.PDF
            isTextType(type, name) -> Kind.TEXT
            type.startsWith("video/") -> Kind.VIDEO
            type.startsWith("audio/") -> Kind.AUDIO
            else -> null
        }
        if (kind == null) {
            setContent {
                FloatTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Framed(name, { finish() }) {
                            ViewerMessage(
                                title = "Diese Datei kann hier nicht angezeigt werden.",
                                hint = "Möglich sind Bilder, PDF, Texte, Videos und Musik. Für andere Dateien im Dateimanager „Öffnen mit“ wählen und eine passende App aussuchen.",
                            )
                        }
                    }
                }
            }
            return
        }
        if (kind == Kind.VIDEO) {
            // Videowiedergabe liegt im Player-Kern (Paket 6).
            VideoPlayerActivity.start(this, listOf(uri))
            finish()
            return
        }
        val siblings = if (kind == Kind.IMAGE) imageSiblings(uri) else emptyList()
        if (kind == Kind.AUDIO) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    when (kind) {
                        Kind.IMAGE -> ImageGallery(
                            startUri = uri,
                            startName = name,
                            allSiblings = siblings,
                            nameOf = { displayName(it) },
                            model = trash.model,
                            onShare = { shareImage(it) },
                            onDelete = { image, target -> deleteImage(uri = image, target = target) },
                            onUndo = { undoDelete() },
                            onClose = { finish() },
                        )
                        Kind.PDF -> Framed(name, { finish() }) { PdfViewer(uri) }
                        Kind.TEXT -> Framed(name, { onBackPressedDispatcher.onBackPressed() }) { TextEditorScreen(uri) }
                        Kind.VIDEO, Kind.AUDIO -> MediaPlayerScreen(this, uri, name, kind == Kind.AUDIO) { finish() }
                    }
                }
            }
        }
    }

    private var originalBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

    override fun onDestroy() {
        // Helligkeit, die der Player per Wischen geändert hat, zurücksetzen
        val lp = window.attributes
        lp.screenBrightness = originalBrightness
        window.attributes = lp
        super.onDestroy()
    }

    private fun displayName(uri: Uri): String {
        val fromProvider = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return fromProvider ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Datei"
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun shareImage(uri: Uri) {
        runCatching {
            // file:// darf nicht an andere Apps gehen, deshalb über den FileProvider.
            val shared = if (uri.scheme == "file") {
                FileProvider.getUriForFile(this, "$packageName.files", File(uri.path.orEmpty()))
            } else {
                uri
            }
            val mime = contentResolver.getType(shared)?.takeIf { it.startsWith("image/") } ?: "image/*"
            GalleryStore.shareUris(uris = listOf(shared), mime = mime)?.let { startActivity(it) }
        }.onFailure { toast("Teilen hat nicht geklappt. Vielleicht wurde das Bild verschoben oder gelöscht.") }
    }

    private fun startTrash(uris: List<String>, trash: Boolean) {
        if (!this.trash.start(uris = uris, trash = trash)) toast("Die vorige Anfrage läuft noch. Bitte versuche es gleich noch einmal.")
    }

    private fun deleteImage(uri: Uri, target: ViewerDeleteTarget) {
        val key = uri.toString()
        val model = trash.model
        if (target is ViewerDeleteTarget.Media && target.trash) {
            startTrash(uris = listOf(key), trash = true)
            return
        }
        lifecycleScope.launch {
            // Einmal begonnen, läuft das Löschen zu Ende, damit Anzeige und Datei zusammenpassen.
            val undo: List<UndoEntry>? = withContext(Dispatchers.IO + NonCancellable) {
                when (target) {
                    is ViewerDeleteTarget.Media ->
                        if (GalleryStore.deleteForever(resolver = contentResolver, uris = listOf(key)).isEmpty()) emptyList() else null
                    is ViewerDeleteTarget.LocalFile -> {
                        val paths = listOf(target.path)
                        val r = if (target.trashDir != null) FileOps.trash(paths, target.trashDir) else FileOps.deletePermanently(LocalFiles, paths)
                        if (r.done == 1) r.undo else null
                    }
                }
            }
            when {
                undo == null -> toast(GalleryLogic.deleteResult(deleted = 0, failed = 1))
                undo.isEmpty() -> {
                    model.gone = model.gone + key
                    toast(GalleryLogic.deleteResult(deleted = 1, failed = 0))
                }
                else -> {
                    model.undoUris = listOf(key)
                    model.undoFiles = undo
                    model.gone = model.gone + key
                    model.note = GalleryNote(text = GalleryLogic.deleteResult(deleted = 1, failed = 0, trash = true), undo = true)
                }
            }
        }
    }

    private fun undoDelete() {
        val model = trash.model
        val uris = model.undoUris
        val files = model.undoFiles
        if (uris.isEmpty()) return
        if (files.isEmpty()) {
            startTrash(uris = uris, trash = false)
            return
        }
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO + NonCancellable) { FileOps.undo(files) }
            if (r.errors.isNotEmpty()) {
                toast(GalleryLogic.restoreResult(restored = 0, failed = 1))
                return@launch
            }
            model.undoUris = emptyList()
            model.undoFiles = emptyList()
            val renamed = r.undo.firstOrNull { it.to != files.first().from }
            if (renamed == null) {
                model.gone = model.gone - uris.toSet()
                model.jumpTo = uris.first()
                model.note = GalleryNote(text = GalleryLogic.restoreResult(restored = 1, failed = 0), undo = false)
            } else {
                toast("Wiederhergestellt als „${File(renamed.to).name}“, weil der alte Name schon vergeben ist.")
            }
        }
    }

    /**
     * Geschwister-Bilder in der Reihenfolge des Aufrufers: [EXTRA_SIBLINGS] (Uri-Strings) oder bei langen Listen
     * [PlaylistHandoff.EXTRA_TOKEN]; bei file:// sonst der Ordner. Fehlt alles, nur das Bild selbst.
     */
    private fun imageSiblings(uri: Uri): List<Uri> {
        // Liste per Token nur, wenn das geöffnete Bild darin steht (die Activity ist auch von außen aufrufbar).
        val extra: List<String>? = intent.getStringArrayListExtra(EXTRA_SIBLINGS)
            ?: PlaylistHandoff.get(intent.getStringExtra(PlaylistHandoff.EXTRA_TOKEN))?.uris?.takeIf { uri.toString() in it }
        if (!extra.isNullOrEmpty()) {
            val list = extra.map { Uri.parse(it) }
            return if (uri in list) list else listOf(uri) + list
        }
        if (uri.scheme == "file") {
            val file = java.io.File(uri.path ?: return listOf(uri))
            val dir = file.parentFile ?: return listOf(uri)
            val names = dir.listFiles()
                ?.filter { it.isFile && OpenType.classify(null, it.name) == OpenType.Kind.IMAGE }
                ?.map { it.name } ?: return listOf(uri)
            val sorted = SiblingLogic.sortNatural(names)
            if (file.name !in sorted) return listOf(uri)
            return sorted.map { Uri.fromFile(java.io.File(dir, it)) }
        }
        return listOf(uri)
    }

    private fun isTextType(type: String, name: String): Boolean {
        return OpenType.classify(type, name) == OpenType.Kind.TEXT
    }

    private enum class Kind { IMAGE, PDF, VIDEO, AUDIO, TEXT }

    companion object {
        val TEXT_EXTENSIONS: Set<String> get() = OpenType.TEXT_EXTENSIONS

        /**
         * Optional: ArrayList<String> mit Uri-Strings der Bilder des Ordners (Aufrufer gewährt Leserechte, z. B. per ClipData).
         * Lange Listen besser über [PlaylistHandoff.put] und [PlaylistHandoff.EXTRA_TOKEN].
         */
        const val EXTRA_SIBLINGS = "app.orbitly.viewer.SIBLINGS"
    }
}

@Composable
private fun Framed(title: String, onClose: () -> Unit, position: String = "", content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 16.dp).semantics { heading() },
            )
            // Eigener Text, damit ein langer Dateiname die Position nicht verdrängt.
            if (position.isNotEmpty()) {
                Text(position, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            }
            TextButton(onClick = onClose) { Text("Schließen") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/** Meldung statt Inhalt: was ist passiert ([title]), was kann man tun ([hint]). */
@Composable
private fun ViewerMessage(title: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(hint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

// ---------------------------------------------------------------- Bild

/** Dekodiertes Bild: Standbild als Bitmap oder animiert (GIF/WebP) als Drawable. */
private class LoadedImage(val bitmap: ImageBitmap?, val animated: AnimatedImageDrawable?, val width: Int, val height: Int)

private fun decodeImage(context: Context, uri: Uri): LoadedImage {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val d: Drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val biggest = max(info.size.width, info.size.height)
        if (biggest > 4096) decoder.setTargetSampleSize(ceil(biggest / 4096.0).toInt())
    }
    if (d is AnimatedImageDrawable) return LoadedImage(null, d, d.intrinsicWidth, d.intrinsicHeight)
    val bmp = if (d is BitmapDrawable) d.bitmap else {
        val w = d.intrinsicWidth.coerceAtLeast(1)
        val h = d.intrinsicHeight.coerceAtLeast(1)
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            val c = android.graphics.Canvas(it)
            d.setBounds(0, 0, w, h)
            d.draw(c)
        }
    }
    return LoadedImage(bmp.asImageBitmap(), null, bmp.width, bmp.height)
}

/** Was „Löschen“ mit [uri] machen würde; null = nicht löschbar (fremder Anbieter, kein Schreibrecht). Nicht auf dem Hauptthread aufrufen. */
private fun viewerDeleteTarget(context: Context, uri: Uri): ViewerDeleteTarget? {
    val segments = uri.pathSegments
    if (ViewerDeleteLogic.isMediaItem(scheme = uri.scheme, authority = uri.authority, segments = segments)) {
        return ViewerDeleteTarget.Media(trash = GalleryStore.hasTrash)
    }
    val volumes = StorageRoots.volumes(context).map { it.path }
    val path = ViewerDeleteLogic.sharedPath(
        scheme = uri.scheme,
        authority = uri.authority,
        segments = segments,
        ownAuthority = "${context.packageName}.files",
        externalRoot = LocalFiles.root,
        volumes = volumes,
    ) ?: return null
    val file = File(path)
    val mayWrite = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else file.parentFile?.canWrite() == true
    if (!mayWrite || !file.isFile) return null
    // Wie im Dateimanager: Papierkorb nur, wenn er eingeschaltet ist und die Datei nicht schon darin liegt.
    val useTrash = FileSettings.trashEnabled(context) && !StorageLogic.isInTrash(path)
    val trashDir = if (useTrash) StorageLogic.trashDir(StorageLogic.volumeFor(path, volumes) ?: LocalFiles.root) else null
    return ViewerDeleteTarget.LocalFile(path = path, trashDir = trashDir)
}

/** Statt eines Bildes, wenn das letzte gelöscht wurde und sich noch zurückholen lässt. */
@Composable
private fun ViewerDeletedPage(onUndo: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Das Bild liegt im Papierkorb.", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text("Weitere Bilder gibt es hier nicht.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Button(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp)) { Text("Rückgängig") }
    }
}

/** Bild mit Blättern in Geschwister-Dateien des Ordners (falls bekannt), Teilen und Löschen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageGallery(
    startUri: Uri,
    startName: String,
    allSiblings: List<Uri>,
    nameOf: (Uri) -> String,
    model: GalleryTrashModel,
    onShare: (Uri) -> Unit,
    onDelete: (Uri, ViewerDeleteTarget) -> Unit,
    onUndo: () -> Unit,
    onClose: () -> Unit,
) {
    val gone = model.gone
    val siblings = remember(allSiblings, gone) { if (gone.isEmpty()) allSiblings else allSiblings.filterNot { it.toString() in gone } }
    if (siblings.isEmpty()) {
        if (model.undoUris.isEmpty()) LaunchedEffect(Unit) { onClose() }
        else Framed("Bild gelöscht", onClose) { ViewerDeletedPage(onUndo = onUndo) }
        return
    }
    var savedIndex by rememberSaveable { mutableIntStateOf(allSiblings.indexOf(startUri).coerceAtLeast(0)) }
    // Nach dem Löschen rückt das nächste Bild an dieselbe Stelle; war es das letzte, gilt das davor.
    var index by remember(siblings) { mutableIntStateOf(savedIndex.coerceIn(0, siblings.size - 1)) }
    LaunchedEffect(index) { savedIndex = index }
    val jumpTo = model.jumpTo
    LaunchedEffect(jumpTo, siblings) {
        if (jumpTo != null) {
            siblings.indexOfFirst { it.toString() == jumpTo }.takeIf { it >= 0 }?.let { index = it }
            model.jumpTo = null
        }
    }
    val current = siblings[index.coerceIn(0, siblings.size - 1)]
    val name = if (current == startUri) startName else nameOf(current)
    var slideshow by rememberSaveable { mutableStateOf(false) }
    // Intervall gilt nur, solange die Seite offen ist (wird nicht dauerhaft gespeichert)
    var intervalS by rememberSaveable { mutableIntStateOf((SlideshowLogic.INTERVAL_MS / 1000).toInt()) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var imageInfo by remember { mutableStateOf<ImageInfo?>(null) }
    LaunchedEffect(showInfo, current) {
        imageInfo = null
        if (showInfo) {
            imageInfo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { context.contentResolver.openInputStream(current)?.use { android.graphics.BitmapFactory.decodeStream(it, null, b) } }
                ImageInfoReader.read(context, current, name, b.outWidth.coerceAtLeast(0), b.outHeight.coerceAtLeast(0))
            }
        }
    }
    val position = if (siblings.size > 1) "(${index + 1}/${siblings.size})" else ""
    // Zurück schrittweise: erst Zoom (im Bild selbst), dann Diashow, dann Bildinfo, erst danach schließen.
    BackHandler(enabled = slideshow || showInfo) { if (slideshow) slideshow = false else showInfo = false }
    // Je Bild ein eigener Zustand: Nach dem Blättern darf nie noch das Ziel des vorigen Bildes gelten.
    var deleteTarget by remember(current) { mutableStateOf<ViewerDeleteTarget?>(null) }
    LaunchedEffect(current) {
        deleteTarget = withContext(Dispatchers.IO) { runCatching { viewerDeleteTarget(context, current) }.getOrNull() }
    }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // Während der Diashow bleibt der Bildschirm an.
    val rootView = LocalView.current
    DisposableEffect(slideshow) {
        rootView.keepScreenOn = slideshow
        onDispose { rootView.keepScreenOn = false }
    }
    LaunchedEffect(slideshow, siblings.size, intervalS) {
        while (slideshow && siblings.size > 1) {
            kotlinx.coroutines.delay(intervalS * 1000L)
            index = SlideshowLogic.next(siblings.size, index)
        }
    }
    Framed(name, onClose, position) {
        Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
        androidx.compose.runtime.key(current) {
            ImageViewer(
                current,
                name = name,
                hasPrev = SiblingLogic.neighbor(siblings.size, index, -1) >= 0,
                hasNext = SiblingLogic.neighbor(siblings.size, index, 1) >= 0,
                onPrev = { SiblingLogic.neighbor(siblings.size, index, -1).takeIf { it >= 0 }?.let { index = it } },
                onNext = { SiblingLogic.neighbor(siblings.size, index, 1).takeIf { it >= 0 }?.let { index = it } },
            )
        }
        FlowRow(Modifier.align(Alignment.TopEnd).background(Color(0x99000000))) {
            TextButton(onClick = { showInfo = !showInfo }) { Text(if (showInfo) "Info aus" else "Info", color = Color.White) }
            if (siblings.size > 1) {
                TextButton(onClick = { intervalS = SlideshowLogic.nextInterval(intervalS) }, modifier = Modifier.sizeIn(minHeight = 48.dp)) { Text("Intervall $intervalS s", color = Color.White) }
                TextButton(onClick = { slideshow = !slideshow }) { Text(if (slideshow) "Diashow stoppen" else "Diashow starten", color = Color.White) }
            }
        }
        }
        // Unter dem Bild statt darüber, damit die Knöpfe zum Blättern und Zoomen erreichbar bleiben.
        if (showInfo) {
            val inf = imageInfo
            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                if (inf == null) Text("Bildinfo wird gelesen …") else ImageInfoLogic.lines(inf).forEach { Text(it) }
            }
        }
        GalleryNoteHost(
            note = model.note,
            onUndo = onUndo,
            onGone = { shown -> if (model.note === shown) model.note = null },
        )
        // Löschen steht mit Abstand am anderen Rand.
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(
                onClick = { slideshow = false; onShare(current) },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Bild teilen" },
            ) { Text("Teilen") }
            if (deleteTarget != null) {
                TextButton(
                    onClick = { slideshow = false; confirmDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Bild löschen" },
                ) { Text("Löschen") }
            }
        }
        }
    }
    val target = deleteTarget
    if (confirmDelete && target != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(ViewerDeleteLogic.title()) },
            text = { Text(ViewerDeleteLogic.message(name = name, target = target)) },
            confirmButton = {
                TextButton(
                    onClick = { confirmDelete = false; onDelete(current, target) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Löschen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageViewer(uri: Uri, name: String, hasPrev: Boolean, hasNext: Boolean, onPrev: () -> Unit, onNext: () -> Unit) {
    val context = LocalContext.current
    var image by remember { mutableStateOf<LoadedImage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var scale by rememberSaveable { mutableStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    var rotation by rememberSaveable { mutableStateOf(0f) }
    var view by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(uri) {
        val loaded = withContext(Dispatchers.IO) {
            try { decodeImage(context, uri) } catch (e: OutOfMemoryError) { null } catch (e: Exception) { null }
        }
        if (loaded == null) failed = true else image = loaded
    }
    DisposableEffect(image) {
        val a = image?.animated
        onDispose { a?.stop() }
    }

    fun extent(): Pair<Float, Float> {
        val img = image
        return if (img == null) view.width.toFloat() to view.height.toFloat()
        else ZoomMath.extent(img.width, img.height, view.width, view.height, rotation.toInt())
    }

    /** Skalierung und Versatz setzen, Versatz auf die Bildgrenzen begrenzen. */
    fun setTransform(newScale: Float, nx: Float, ny: Float) {
        val s = newScale.coerceIn(1f, ZoomMath.MAX_SCALE)
        val (ew, eh) = extent()
        val (cx, cy) = ZoomMath.clampOffset(nx, ny, s, ew, eh, view.width.toFloat(), view.height.toFloat())
        scale = s
        ox = if (s <= 1f) 0f else cx
        oy = if (s <= 1f) 0f else cy
    }

    fun zoomBy(factor: Float, fx: Float, fy: Float) {
        val ns = (scale * factor).coerceIn(1f, ZoomMath.MAX_SCALE)
        val (nx, ny) = ZoomMath.zoomAround(scale, ox, oy, ns, fx, fy)
        setTransform(ns, nx, ny)
    }

    BackHandler(enabled = scale > 1.01f) { setTransform(1f, 0f, 0f) }

    Box(Modifier.fillMaxSize()) {
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { view = it }
            .pinchPan { centroid, pan, zoom, pointers ->
                val fx = centroid.x - view.width / 2f
                val fy = centroid.y - view.height / 2f
                if (pointers >= 2) {
                    val ns = (scale * zoom).coerceIn(1f, ZoomMath.MAX_SCALE)
                    val (nx, ny) = ZoomMath.zoomAround(scale, ox, oy, ns, fx, fy)
                    setTransform(ns, nx + pan.x, ny + pan.y)
                } else if (scale > 1f) {
                    setTransform(scale, ox + pan.x, oy + pan.y)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { tap ->
                    val (ns, nx, ny) = ZoomMath.doubleTap(
                        scale, ox, oy, tap.x - view.width / 2f, tap.y - view.height / 2f,
                    )
                    setTransform(ns, nx, ny)
                })
            }
            .pointerInput(scale <= 1.01f, hasPrev, hasNext) {
                if (scale <= 1.01f && (hasPrev || hasNext)) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onHorizontalDrag = { _, dx -> total += dx },
                        onDragEnd = {
                            if (total > 120f) onPrev() else if (total < -120f) onNext()
                        },
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        val layer = Modifier
            .fillMaxSize()
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = ox,
                translationY = oy,
                rotationZ = rotation,
            )
        when {
            img?.bitmap != null -> Image(img.bitmap!!, contentDescription = "Bild $name", contentScale = ContentScale.Fit, modifier = layer)
            img?.animated != null -> {
                val anim = img.animated!!
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setImageDrawable(anim)
                            anim.start()
                        }
                    },
                    modifier = layer.semantics { contentDescription = "Bild $name" },
                )
            }
            failed -> ViewerMessage(
                title = "Das Bild konnte nicht geladen werden",
                hint = "Die Datei ist vielleicht beschädigt, wurde verschoben oder hat ein Format, das dieses Gerät nicht kennt.",
            )
            else -> CircularProgressIndicator(Modifier.semantics { contentDescription = "Bild wird geladen" })
        }
    }
    // Bricht bei schmalem Display oder großer Schrift um, statt „Nächstes Bild“ abzuschneiden.
    FlowRow(
        Modifier.align(Alignment.BottomCenter).background(Color(0x99000000)),
        horizontalArrangement = Arrangement.Center,
    ) {
        if (hasPrev || hasNext) {
            TextButton(onClick = onPrev, enabled = hasPrev, modifier = Modifier.semantics { contentDescription = "Vorheriges Bild" }) {
                Text("‹", color = if (hasPrev) Color.White else Color.Gray)
            }
        }
        TextButton(onClick = { rotation = (rotation - 90f) % 360f; setTransform(scale, ox, oy) }) { Text("↶ Drehen", color = Color.White) }
        TextButton(onClick = { rotation = (rotation + 90f) % 360f; setTransform(scale, ox, oy) }) { Text("Drehen ↷", color = Color.White) }
        TextButton(onClick = { zoomBy(1.5f, 0f, 0f) }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Vergrößern" }) { Text("+", color = Color.White) }
        TextButton(onClick = { zoomBy(1f / 1.5f, 0f, 0f) }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Verkleinern" }) { Text("−", color = Color.White) }
        TextButton(onClick = {
            scale = 1f
            ox = 0f
            oy = 0f
            rotation = 0f
        }, modifier = Modifier.sizeIn(minHeight = 48.dp).semantics { contentDescription = "Ansicht zurücksetzen (Zoom und Drehung)" }) { Text("Zurücksetzen", color = Color.White) }
        if (hasPrev || hasNext) {
            TextButton(onClick = onNext, enabled = hasNext, modifier = Modifier.semantics { contentDescription = "Nächstes Bild" }) {
                Text("›", color = if (hasNext) Color.White else Color.Gray)
            }
        }
    }
    }
}

// ---------------------------------------------------------------- PDF

private class PdfHolder(context: Context, uri: Uri) {
    private val pfd: ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("Datei nicht lesbar")
    private val renderer = PdfRenderer(pfd)
    val pageCount: Int = renderer.pageCount

    /** Begrenzter Seiten-Cache (Bytes), Schlüssel Seite+Breite+Drehung. */
    private val cache = object : android.util.LruCache<String, Bitmap>(PdfLogic.CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Rendert Seite [index] gedreht um [rotation]; [width] ist die gewünschte Breite der gedrehten Seite. */
    fun render(index: Int, width: Int, rotation: Int): Bitmap = synchronized(this) {
        val key = "$index/$width/$rotation"
        cache.get(key)?.let { return it }
        val page = renderer.openPage(index)
        try {
            val (w, h) = PdfLogic.cappedSize(PdfLogic.renderWidthFor(width, page.width, page.height, rotation), page.width, page.height)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val out = if (Math.floorMod(rotation, 360) == 0) bmp else {
                val m = Matrix().apply { postRotate(Math.floorMod(rotation, 360).toFloat()) }
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { bmp.recycle() }
            }
            cache.put(key, out)
            out
        } finally {
            page.close()
        }
    }

    fun close() = synchronized(this) {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfViewer(uri: Uri) {
    val context = LocalContext.current
    var zoom by rememberSaveable { mutableStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var rotation by rememberSaveable { mutableStateOf(0) }
    var jump by remember { mutableStateOf("") }
    var view by remember { mutableStateOf(IntSize.Zero) }
    val holder = remember(uri) { runCatching { PdfHolder(context, uri) }.getOrNull() }
    DisposableEffect(holder) { onDispose { holder?.close() } }
    if (holder == null) {
        ViewerMessage(
            title = "Das PDF konnte nicht geöffnet werden.",
            hint = "Es ist vielleicht beschädigt, mit einem Passwort geschützt oder wurde verschoben. Mit Passwort hilft eine andere PDF-App.",
        )
        return
    }
    val state = rememberLazyListState()
    val density = LocalDensity.current

    fun absoluteScroll(): Float {
        val first = state.layoutInfo.visibleItemsInfo.firstOrNull()
        return (first?.size ?: 0) * state.firstVisibleItemIndex.toFloat() + state.firstVisibleItemScrollOffset
    }

    /** Zoom ändern; [fx] relativ zur Mitte, [fy] ab Oberkante. */
    fun zoomTo(target: Float, fx: Float, fy: Float) {
        val old = zoom
        val ns = target.coerceIn(1f, PdfLogic.MAX_ZOOM)
        if (ns == old || view.width == 0) return
        val abs = absoluteScroll()
        val (nx, _) = ZoomMath.zoomAround(old, panX, 0f, ns, fx, 0f)
        zoom = ns
        panX = PdfLogic.clampPanX(nx, ns, view.width.toFloat())
        state.dispatchRawDelta(PdfLogic.scrollDelta(abs, fy, old, ns))
    }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun goToPage() {
        val n = jump.toIntOrNull() ?: return
        scope.launch { state.scrollToItem((n - 1).coerceIn(0, holder.pageCount - 1)) }
    }
    BackHandler(enabled = zoom > 1.01f) { zoomTo(1f, 0f, view.height / 2f) }

    Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { view = it }) {
        if (view.width > 0) {
            val widthPx = (view.width * PdfLogic.renderBucket(zoom) * 1.5f).toInt()
            val pageWidth = with(density) { (view.width * zoom).toDp() }
            LazyColumn(
                state = state,
                modifier = Modifier
                    .fillMaxSize()
                    .pinchPan { centroid, pan, z, pointers ->
                        if (pointers >= 2) {
                            zoomTo(zoom * z, centroid.x - view.width / 2f, centroid.y)
                            state.dispatchRawDelta(-pan.y)
                        }
                        panX = PdfLogic.clampPanX(panX + pan.x, zoom, view.width.toFloat())
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { tap ->
                            if (zoom > 1.01f) zoomTo(1f, 0f, tap.y) else zoomTo(2.5f, tap.x - view.width / 2f, tap.y)
                        })
                    },
            ) {
                items(holder.pageCount) { index ->
                    PdfPage(holder, index, widthPx, rotation, zoom, pageWidth) { panX }
                }
            }
        }
        Text(
            "${state.firstVisibleItemIndex + 1} / ${holder.pageCount}",
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .background(Color(0xAA000000))
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .semantics { contentDescription = "Seite ${state.firstVisibleItemIndex + 1} von ${holder.pageCount}" },
        )
    }
        // Eigene Leiste unter den Seiten; bricht um, statt das Feld für die Seitenzahl zusammenzudrücken.
        FlowRow(Modifier.fillMaxWidth().background(Color(0xFF303030))) {
            TextButton(onClick = { zoomTo(zoom * 1.25f, 0f, view.height / 2f) }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Vergrößern" }) { Text("+", color = Color.White) }
            TextButton(onClick = { zoomTo(zoom / 1.25f, 0f, view.height / 2f) }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Verkleinern" }) { Text("−", color = Color.White) }
            TextButton(onClick = { rotation = (rotation + 90) % 360 }) { Text("Drehen", color = Color.White) }
            androidx.compose.foundation.text.BasicTextField(
                value = jump,
                onValueChange = { jump = it.filter(Char::isDigit) },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { goToPage() }),
                modifier = Modifier.weight(1f).sizeIn(minWidth = 96.dp).padding(horizontal = 8.dp)
                    .semantics { contentDescription = "Seitenzahl, 1 bis ${holder.pageCount}" },
                decorationBox = { inner ->
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        if (jump.isEmpty()) Text("Seitenzahl", color = Color(0xAAFFFFFF))
                        inner()
                    }
                },
            )
            TextButton(onClick = { goToPage() }) { Text("Gehe zu", color = Color.White) }
        }
    }
}

@Composable
private fun PdfPage(
    holder: PdfHolder, index: Int, widthPx: Int, rotation: Int, zoom: Float,
    pageWidth: androidx.compose.ui.unit.Dp, panX: () -> Float,
) {
    // Alte Seite bleibt bis zum Neu-Rendern stehen (kein Flackern beim Zoomen).
    var bmp by remember(index, rotation) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(index, rotation) { mutableStateOf(false) }
    LaunchedEffect(index, widthPx, rotation) {
        val r = withContext(Dispatchers.IO) { runCatching { holder.render(index, widthPx, rotation).asImageBitmap() }.getOrNull() }
        if (r != null) bmp = r
        failed = r == null && bmp == null
    }
    val b = bmp
    if (b != null) {
        Image(
            b, "Seite ${index + 1}",
            Modifier
                .requiredWidth(pageWidth)
                .offset { IntOffset(panX().roundToInt(), 0) }
                .padding(vertical = 2.dp),
            contentScale = ContentScale.FillWidth,
        )
    } else {
        Box(Modifier.requiredWidth(pageWidth).height((400 * zoom).dp), contentAlignment = Alignment.Center) {
            if (failed) Text("Seite ${index + 1} kann nicht angezeigt werden.", textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
            else CircularProgressIndicator(Modifier.semantics { contentDescription = "Seite ${index + 1} wird geladen" })
        }
    }
}

// ---------------------------------------------------------------- Video und Musik

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun currentBrightness(activity: Activity): Float {
    val b = activity.window.attributes.screenBrightness
    if (b >= 0f) return b
    return runCatching {
        Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
    }.getOrDefault(0.5f)
}

private fun setBrightness(activity: Activity, value: Float) {
    val lp = activity.window.attributes
    lp.screenBrightness = value
    activity.window.attributes = lp
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
private val RESIZE_MODES = intArrayOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT,
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
    AspectRatioFrameLayout.RESIZE_MODE_FILL,
)
private val RESIZE_LABELS = listOf("Einpassen", "Zuschneiden", "Strecken")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaPlayerScreen(activity: Activity, uri: Uri, title: String, audioOnly: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val am = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val exo = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(exo) { onDispose { exo.release() } }

    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var showControls by remember { mutableStateOf(true) }
    var hud by remember { mutableStateOf("") }
    var resizeIdx by remember { mutableIntStateOf(0) }
    var seeking by remember { mutableStateOf(false) }
    var boosted by remember { mutableStateOf(false) }
    var playError by remember { mutableStateOf(false) }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (isPlaying) playError = false
            }

            override fun onPlayerError(error: PlaybackException) {
                playError = true
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }
    LaunchedEffect(exo) {
        while (true) {
            if (!seeking) {
                position = exo.currentPosition
                duration = exo.duration.coerceAtLeast(0L)
            }
            delay(250)
        }
    }
    LaunchedEffect(hud) {
        if (hud.isNotEmpty() && !boosted) {
            delay(900)
            hud = ""
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!audioOnly) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        player = exo
                    }
                },
                update = { it.resizeMode = RESIZE_MODES[resizeIdx] },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Gestenfläche: Tippen, Doppeltippen, gedrückt halten, Wischen
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(exo) {
                    detectTapGestures(
                        onTap = { showControls = !showControls },
                        onDoubleTap = { o ->
                            val third = size.width / 3f
                            when {
                                o.x < third -> {
                                    exo.seekTo((exo.currentPosition - 10_000).coerceAtLeast(0L))
                                    hud = "−10 s"
                                }
                                o.x > 2 * third -> {
                                    exo.seekTo(exo.currentPosition + 10_000)
                                    hud = "+10 s"
                                }
                                else -> if (exo.isPlaying) exo.pause() else exo.play()
                            }
                        },
                        onLongPress = {
                            boosted = true
                            exo.setPlaybackParameters(exo.playbackParameters.withSpeed(2f))
                            hud = "2× Tempo"
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (boosted) {
                                boosted = false
                                exo.setPlaybackParameters(exo.playbackParameters.withSpeed(speed))
                                hud = ""
                            }
                        },
                    )
                }
                .pointerInput(exo) {
                    var mode = 0 // 0 offen, 1 Spulen, 2 Helligkeit, 3 Lautstärke, 4 ignorieren
                    var dx = 0f
                    var dy = 0f
                    var startX = 0f
                    var startPos = 0L
                    var startBrightness = 0.5f
                    var startVolume = 0
                    var target = 0L
                    detectDragGestures(
                        onDragStart = { o ->
                            mode = 0
                            dx = 0f
                            dy = 0f
                            startX = o.x
                            startPos = exo.currentPosition
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            dx += amount.x
                            dy += amount.y
                            if (mode == 0 && (abs(dx) > 24f || abs(dy) > 24f)) {
                                mode = when {
                                    abs(dx) > abs(dy) -> 1
                                    audioOnly -> 4
                                    startX < size.width / 2f -> 2
                                    else -> 3
                                }
                                if (mode == 1) seeking = true
                                if (mode == 2) startBrightness = currentBrightness(activity)
                                if (mode == 3) startVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                            }
                            when (mode) {
                                1 -> {
                                    val d = exo.duration
                                    val upper = if (d > 0) d else Long.MAX_VALUE
                                    target = (startPos + (dx / size.width * 120_000f).toLong()).coerceIn(0L, upper)
                                    position = target
                                    val diff = (target - startPos) / 1000
                                    hud = "${formatTime(target)}  (${if (diff >= 0) "+" else "−"}${abs(diff)} s)"
                                }
                                2 -> {
                                    val v = (startBrightness - dy / size.height * 1.2f).coerceIn(0.01f, 1f)
                                    setBrightness(activity, v)
                                    hud = "Helligkeit ${(v * 100).roundToInt()} %"
                                }
                                3 -> {
                                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    val v = (startVolume - dy / size.height * maxVol * 1.2f).roundToInt().coerceIn(0, maxVol)
                                    am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                                    hud = "Lautstärke ${(v * 100f / maxVol).roundToInt()} %"
                                }
                            }
                        },
                        onDragEnd = {
                            if (mode == 1) exo.seekTo(target)
                            seeking = false
                            mode = 0
                        },
                        onDragCancel = {
                            seeking = false
                            mode = 0
                        },
                    )
                },
        )

        if (playError) {
            Text(
                "Diese Datei kann nicht abgespielt werden. Sie ist vielleicht beschädigt, wurde verschoben oder hat ein unbekanntes Format.",
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }

        if (hud.isNotEmpty()) {
            Text(
                hud,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xAA000000))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        if (showControls || audioOnly) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .background(Color(0x66000000)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 16.dp).semantics { heading() },
                )
                TextButton(onClick = onClose) { Text("Schließen", color = Color.White) }
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0x66000000))
                    .navigationBarsPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatTime(position), color = Color.White)
                    Slider(
                        value = position.coerceIn(0L, max(duration, 1L)).toFloat(),
                        onValueChange = {
                            seeking = true
                            position = it.toLong()
                        },
                        onValueChangeFinished = {
                            exo.seekTo(position)
                            seeking = false
                        },
                        valueRange = 0f..max(duration, 1L).toFloat(),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            .semantics { contentDescription = "Position, ${formatTime(position)} von ${formatTime(duration)}" },
                    )
                    Text(formatTime(duration), color = Color.White)
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = { exo.seekTo((exo.currentPosition - 10_000).coerceAtLeast(0L)) }) {
                        Text("−10 s", color = Color.White)
                    }
                    TextButton(onClick = { if (exo.isPlaying) exo.pause() else exo.play() }) {
                        Text(if (playing) "Pause" else "Abspielen", color = Color.White)
                    }
                    TextButton(onClick = { exo.seekTo(exo.currentPosition + 10_000) }) {
                        Text("+10 s", color = Color.White)
                    }
                    TextButton(onClick = {
                        val next = SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]
                        speed = next
                        exo.setPlaybackParameters(exo.playbackParameters.withSpeed(next))
                        hud = "Tempo ${next}×"
                    }) { Text("Tempo ${speed}×", color = Color.White) }
                    if (!audioOnly) {
                        TextButton(onClick = {
                            resizeIdx = (resizeIdx + 1) % RESIZE_MODES.size
                            hud = RESIZE_LABELS[resizeIdx]
                        }) { Text("Bildformat", color = Color.White) }
                    }
                }
            }
        }
    }
}
