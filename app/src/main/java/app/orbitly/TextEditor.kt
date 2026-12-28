package app.orbitly

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Schriftgröße des Editors (rein, getestet in EditorFontLogicTest). */
object EditorFontLogic {
    const val DEFAULT = 13
    const val MIN = 8
    const val MAX = 32
    fun step(current: Int, delta: Int): Int = (current + delta).coerceIn(MIN, MAX)
}

/** Reine Textlogik des Editors (ohne Android-Abhängigkeit, getestet in TextEditorTest). */
object TextEditorLogic {

    /** Gelesener Text samt erkannter Codierung. [bom] = Byte-Order-Mark war vorhanden und wird beim Speichern wieder geschrieben. */
    data class Decoded(val text: String, val charset: Charset, val bom: Boolean)

    private val UTF8 = Charsets.UTF_8
    private val UTF16LE = Charsets.UTF_16LE
    private val UTF16BE = Charsets.UTF_16BE
    private val LATIN1: Charset = Charset.forName("windows-1252")

    /** Codierung erkennen: BOM (UTF-8/16), sonst gültiges UTF-8, sonst Windows-1252. */
    fun decode(bytes: ByteArray): Decoded {
        fun b(i: Int) = bytes[i].toInt() and 0xFF
        if (bytes.size >= 3 && b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) {
            return Decoded(String(bytes, 3, bytes.size - 3, UTF8), UTF8, true)
        }
        if (bytes.size >= 2 && b(0) == 0xFF && b(1) == 0xFE) {
            return Decoded(String(bytes, 2, bytes.size - 2, UTF16LE), UTF16LE, true)
        }
        if (bytes.size >= 2 && b(0) == 0xFE && b(1) == 0xFF) {
            return Decoded(String(bytes, 2, bytes.size - 2, UTF16BE), UTF16BE, true)
        }
        val strict = UTF8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            Decoded(strict.decode(ByteBuffer.wrap(bytes)).toString(), UTF8, false)
        } catch (e: CharacterCodingException) {
            Decoded(String(bytes, LATIN1), LATIN1, false)
        }
    }

    /** Text mit der gegebenen Codierung (und ggf. BOM) in Bytes wandeln. */
    fun encode(text: String, charset: Charset, bom: Boolean): ByteArray {
        val body = text.toByteArray(charset)
        if (!bom) return body
        val mark = when (charset) {
            UTF8 -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
            UTF16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            UTF16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
        return mark + body
    }

    /** Lässt sich [text] ohne Verlust in [charset] speichern? Sonst würden Zeichen zu „?“. UTF-8/16 können alles. */
    fun canEncode(text: String, charset: Charset): Boolean =
        charset == UTF8 || charset == UTF16LE || charset == UTF16BE || charset.newEncoder().canEncode(text)

    /** Anzeigename der Codierung, z. B. „UTF-8“. */
    fun charsetLabel(decoded: Decoded): String {
        val base = when (decoded.charset) {
            UTF8 -> "UTF-8"
            UTF16LE -> "UTF-16 LE"
            UTF16BE -> "UTF-16 BE"
            else -> "Windows-1252"
        }
        return if (decoded.bom) "$base (BOM)" else base
    }

    enum class LineEnding(val seq: String) { LF("\n"), CRLF("\r\n"), CR("\r") }

    /** Häufigstes Zeilenende; ohne Umbruch LF. */
    fun detectLineEnding(text: String): LineEnding {
        var crlf = 0
        var lf = 0
        var cr = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\r') {
                if (i + 1 < text.length && text[i + 1] == '\n') { crlf++; i++ } else cr++
            } else if (c == '\n') lf++
            i++
        }
        return when {
            crlf == 0 && lf == 0 && cr == 0 -> LineEnding.LF
            crlf >= lf && crlf >= cr -> LineEnding.CRLF
            lf >= cr -> LineEnding.LF
            else -> LineEnding.CR
        }
    }

    /** Alle Zeilenenden auf LF bringen (Bearbeitung im Editor). */
    fun normalize(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

    /** LF-Text wieder auf das Original-Zeilenende zurückführen. */
    fun applyLineEnding(text: String, ending: LineEnding): String =
        if (ending == LineEnding.LF) text else text.replace("\n", ending.seq)

    /** Anzahl Zeilen (leerer Text = 1 Zeile). */
    fun lineCount(text: String): Int = text.count { it == '\n' } + 1

    /** Zeilennummern 1..n, je Zeile eine. */
    fun lineNumbers(text: String): String = (1..lineCount(text)).joinToString("\n")

    /** Zeile (1-basiert) zu einer Zeichenposition. */
    fun lineOfOffset(text: String, offset: Int): Int {
        val end = offset.coerceIn(0, text.length)
        var n = 1
        for (i in 0 until end) if (text[i] == '\n') n++
        return n
    }

    /** Zeichenposition, an der die Zeile (1-basiert) beginnt; zu große Zeilen → Textende. */
    fun offsetOfLine(text: String, line: Int): Int {
        if (line <= 1) return 0
        var n = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                n++
                if (n == line) return i + 1
            }
        }
        return text.length
    }

    /** Alle Treffer als Startpositionen (nicht überlappend). Leere Suche → keine Treffer. */
    fun findAll(text: String, query: String, ignoreCase: Boolean): List<Int> {
        if (query.isEmpty()) return emptyList()
        val result = ArrayList<Int>()
        var from = 0
        while (true) {
            val i = text.indexOf(query, from, ignoreCase)
            if (i < 0) break
            result.add(i)
            from = i + query.length
        }
        return result
    }

    /** Nächster Treffer ab [from] (mit Umbruch an den Anfang); -1 wenn keiner. */
    fun findNext(text: String, query: String, from: Int, ignoreCase: Boolean): Int {
        if (query.isEmpty()) return -1
        val i = text.indexOf(query, from.coerceIn(0, text.length), ignoreCase)
        return if (i >= 0) i else text.indexOf(query, 0, ignoreCase)
    }

    /** Alle Treffer ersetzen; liefert neuen Text und Anzahl. */
    fun replaceAll(text: String, query: String, replacement: String, ignoreCase: Boolean): Pair<String, Int> {
        val hits = findAll(text, query, ignoreCase)
        if (hits.isEmpty()) return text to 0
        val sb = StringBuilder()
        var last = 0
        for (h in hits) {
            sb.append(text, last, h).append(replacement)
            last = h + query.length
        }
        sb.append(text, last, text.length)
        return sb.toString() to hits.size
    }

    /** Den Treffer an [start] ersetzen (nur wenn dort wirklich der Suchtext steht). */
    fun replaceAt(text: String, start: Int, query: String, replacement: String, ignoreCase: Boolean): String? {
        if (query.isEmpty() || start < 0 || start + query.length > text.length) return null
        if (!text.regionMatches(start, query, 0, query.length, ignoreCase)) return null
        return text.substring(0, start) + replacement + text.substring(start + query.length)
    }

    // ---- Größenlimit, sicheres Speichern, Fehlermeldungen

    const val WARN_BYTES: Long = 1L * 1024 * 1024
    const val MAX_BYTES: Long = 5L * 1024 * 1024

    enum class SizeVerdict { OK, WARN, REJECT }

    /** Ab 1 MB Warnung, ab 5 MB Ablehnung (unbekannte Größe < 0 → OK, wird beim Lesen begrenzt). */
    fun sizeVerdict(size: Long): SizeVerdict = when {
        size >= MAX_BYTES -> SizeVerdict.REJECT
        size >= WARN_BYTES -> SizeVerdict.WARN
        else -> SizeVerdict.OK
    }

    /** Größe lesbar, z. B. „5,3 MB“. */
    fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(java.util.Locale.GERMANY, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 -> String.format(java.util.Locale.GERMANY, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /** Liest höchstens [max] Bytes; liefert null, wenn der Strom größer ist. */
    fun readLimited(input: java.io.InputStream, max: Long = MAX_BYTES): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total >= max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Sicher speichern: erst in „<name>.part“ im selben Ordner schreiben, dann ersetzen.
     * Ist der Ordner nicht beschreibbar, direkt in die Datei schreiben (bei Fehler bleibt die .part-Datei nicht liegen).
     */
    fun saveToFile(file: java.io.File, bytes: ByteArray) {
        val dir = file.absoluteFile.parentFile
        val tmp = java.io.File(dir, file.name + ".part")
        try {
            java.io.FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
        } catch (e: java.io.IOException) {
            tmp.delete()
            // Ordner nicht beschreibbar oder Speicher voll: nur bei Rechtefehlern direkt schreiben
            if (isNoSpace(e)) throw e
            java.io.FileOutputStream(file).use { it.write(bytes) }
            return
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("Ersetzen der Datei fehlgeschlagen")
        }
    }

    private fun isNoSpace(e: Throwable): Boolean {
        val m = (e.message ?: "").lowercase()
        return "enospc" in m || "no space" in m
    }

    /** Konkrete, deutsche Fehlermeldung für das Speichern. */
    fun saveErrorMessage(e: Throwable): String {
        val m = (e.message ?: "").lowercase()
        return when {
            isNoSpace(e) -> "Speichern fehlgeschlagen: Speicher voll. Schaffe Platz und speichere noch einmal."
            "erofs" in m || "read-only" in m || "read only" in m -> "Speichern fehlgeschlagen: Die Datei ist schreibgeschützt."
            e is SecurityException || "eacces" in m || "permission" in m || "eperm" in m ->
                "Speichern fehlgeschlagen: Für diese Datei fehlen die Schreibrechte."
            else -> "Speichern fehlgeschlagen. Deine Änderungen stehen noch im Editor, versuche es noch einmal."
        }
    }
}

/**
 * Rückgängig/Wiederholen als Schnappschuss-Stapel (reine Logik, ohne Android; getestet in EditHistoryTest).
 * Schnelle Folgeänderungen (Tippen) innerhalb von [coalesceMs] bilden einen Schritt.
 */
class UndoHistory(
    private val maxEntries: Int = 100,
    private val maxChars: Long = 20_000_000L,
    private val coalesceMs: Long = 1000L,
) {
    data class Snap(val text: String, val selection: Int)

    private val undoStack = ArrayDeque<Snap>()
    private val redoStack = ArrayDeque<Snap>()
    private var lastChangeMs = Long.MIN_VALUE
    private var chars = 0L

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Vor einer Änderung aufrufen: [prev] ist der Zustand davor. [force] = eigener Schritt (z. B. „Alle ersetzen“). */
    fun record(prev: Snap, nowMs: Long, force: Boolean = false) {
        val burst = !force && undoStack.isNotEmpty() && nowMs - lastChangeMs in 0..coalesceMs
        lastChangeMs = nowMs
        clearRedo()
        if (burst) return
        undoStack.addLast(prev)
        chars += prev.text.length
        while (undoStack.size > maxEntries || (chars > maxChars && undoStack.size > 1)) {
            chars -= undoStack.removeFirst().text.length
        }
    }

    /** Liefert den vorherigen Zustand (und merkt [current] für Wiederholen) oder null. */
    fun undo(current: Snap): Snap? {
        val s = undoStack.removeLastOrNull() ?: return null
        chars -= s.text.length
        redoStack.addLast(current)
        chars += current.text.length
        lastChangeMs = Long.MIN_VALUE
        return s
    }

    fun redo(current: Snap): Snap? {
        val s = redoStack.removeLastOrNull() ?: return null
        chars -= s.text.length
        undoStack.addLast(current)
        chars += current.text.length
        lastChangeMs = Long.MIN_VALUE
        return s
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        chars = 0L
        lastChangeMs = Long.MIN_VALUE
    }

    private fun clearRedo() {
        for (s in redoStack) chars -= s.text.length
        redoStack.clear()
    }
}

/** Schreiben mit „wt“ leert die Datei zuerst; wird nur nach Rückfrage genutzt. */
class WtFallbackRequired(cause: Throwable?) : IOException("Sicheres Überschreiben (rwt) nicht möglich", cause)

/** Speichert Text beim Drehen/Prozessende mit; sehr große Texte werden nicht in den Zustand gelegt (Binder-Limit). */
private val EditorValueSaver = Saver<TextFieldValue, List<Any>>(
    save = { v ->
        if (v.text.length > 200_000) listOf("", v.selection.start, v.selection.end, false)
        else listOf(v.text, v.selection.start, v.selection.end, true)
    },
    restore = { l ->
        if (l[3] as Boolean) TextFieldValue(l[0] as String, TextRange(l[1] as Int, l[2] as Int)) else TextFieldValue("")
    },
)

private fun writeEditorUri(context: Context, uri: Uri, bytes: ByteArray, allowTruncateMode: Boolean = false) {
    if (uri.scheme == "file") {
        TextEditorLogic.saveToFile(File(uri.path ?: throw IOException("Kein Dateipfad")), bytes)
        return
    }
    val safe = try {
        context.contentResolver.openOutputStream(uri, "rwt")
    } catch (e: Exception) {
        if (!allowTruncateMode) throw WtFallbackRequired(e)
        null
    }
    val os = safe ?: run {
        if (!allowTruncateMode) throw WtFallbackRequired(null)
        context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Kein Schreibzugriff")
    }
    os.use { it.write(bytes) }
}

/**
 * Texteditor: Datei laden, bearbeiten (Suchen/Ersetzen, Zeilennummern, Rückgängig, Umbruch), speichern.
 * Ohne [uri] wird [sharedText] (geteilter Text, EXTRA_TEXT) bearbeitet; Speichern ist dann nicht möglich.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextEditorScreen(uri: Uri?, sharedText: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<TextEditorLogic.Decoded?>(null) }
    var ending by remember { mutableStateOf(TextEditorLogic.LineEnding.LF) }
    var failMsg by remember { mutableStateOf<String?>(null) }
    var warnSize by remember { mutableLongStateOf(0L) }
    var value by rememberSaveable(stateSaver = EditorValueSaver) { mutableStateOf(TextFieldValue("")) }
    var hasText by rememberSaveable { mutableStateOf(false) }
    var savedHash by rememberSaveable { mutableStateOf(0) }
    var showLeave by remember { mutableStateOf(false) }
    var lineNumbers by rememberSaveable { mutableStateOf(true) }
    var showFind by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var replacement by rememberSaveable { mutableStateOf("") }
    var ignoreCase by rememberSaveable { mutableStateOf(true) }
    var gotoLine by rememberSaveable { mutableStateOf("") }
    var wrap by rememberSaveable { mutableStateOf(false) }
    var fontSize by rememberSaveable { mutableIntStateOf(EditorFontLogic.DEFAULT) }
    val history = remember { UndoHistory() }
    var historyVersion by remember { mutableIntStateOf(0) }
    var wtAsk by remember { mutableStateOf<(() -> Unit)?>(null) }
    var utf8Ask by remember { mutableStateOf<(() -> Unit)?>(null) }
    var saving by remember { mutableStateOf(false) }
    // Merkt sich, dass es Ungespeichertes gab; großer Text selbst wird nicht im Zustand abgelegt (siehe EditorValueSaver).
    var unsaved by rememberSaveable { mutableStateOf(false) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val layoutRef = remember { arrayOfNulls<TextLayoutResult>(1) }

    // Tastatur verkleinert den Editor, statt die Schreibstelle zu verdecken.
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        val before = window?.attributes?.softInputMode
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { if (window != null && before != null) window.setSoftInputMode(before) }
    }

    LaunchedEffect(uri, sharedText) {
        if (uri == null) {
            val t = TextEditorLogic.normalize(sharedText ?: "")
            loaded = TextEditorLogic.Decoded(t, Charsets.UTF_8, false)
            if (!(hasText && value.text.isNotEmpty())) {
                value = TextFieldValue(t)
                savedHash = t.hashCode()
                hasText = true
            }
            return@LaunchedEffect
        }
        val r = withContext(Dispatchers.IO) {
            runCatching {
                val size = runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
                }.getOrDefault(-1L)
                if (TextEditorLogic.sizeVerdict(size) == TextEditorLogic.SizeVerdict.REJECT) return@runCatching size to null
                val bytes = context.contentResolver.openInputStream(uri)!!.use { TextEditorLogic.readLimited(it) }
                    ?: return@runCatching Long.MAX_VALUE to null
                bytes.size.toLong() to TextEditorLogic.decode(bytes)
            }
        }
        val pair = r.getOrNull()
        if (pair == null) {
            failMsg = "Die Datei konnte nicht gelesen werden. Vielleicht wurde sie verschoben oder gelöscht, oder der Zugriff fehlt."
        } else if (pair.second == null) {
            failMsg = "Die Datei ist zu groß für den Editor (Grenze " +
                TextEditorLogic.formatSize(TextEditorLogic.MAX_BYTES) + "). Öffne sie mit einer anderen App."
        } else {
            val d = pair.second!!
            if (TextEditorLogic.sizeVerdict(pair.first) == TextEditorLogic.SizeVerdict.WARN) warnSize = pair.first
            loaded = d
            ending = TextEditorLogic.detectLineEnding(d.text)
            val t = TextEditorLogic.normalize(d.text)
            if (hasText && value.text.isNotEmpty()) {
                // Zustand wiederhergestellt: ungespeicherte Änderungen behalten
            } else {
                if (hasText && unsaved) {
                    Toast.makeText(context, "Die letzten ungespeicherten Änderungen konnten nicht wiederhergestellt werden.", Toast.LENGTH_LONG).show()
                }
                value = TextFieldValue(t)
                savedHash = t.hashCode()
                hasText = true
            }
        }
    }

    fun applyText(newValue: TextFieldValue, force: Boolean = false) {
        if (newValue.text != value.text) {
            history.record(UndoHistory.Snap(value.text, value.selection.start), System.currentTimeMillis(), force)
            historyVersion++
        }
        value = newValue
    }

    fun select(start: Int, len: Int) {
        value = value.copy(selection = TextRange(start, start + len))
    }

    /** Stelle im Text sichtbar machen (die Markierung allein scrollt nicht). */
    fun reveal(offset: Int) {
        val layout = layoutRef[0] ?: return
        val o = offset.coerceIn(0, layout.layoutInput.text.length)
        val line = layout.getLineForOffset(o)
        scope.launch { vScroll.animateScrollTo((layout.getLineTop(line) - vScroll.viewportSize / 3f).toInt().coerceAtLeast(0)) }
        if (!wrap) {
            val x = layout.getHorizontalPosition(o, usePrimaryDirection = true)
            scope.launch { hScroll.animateScrollTo((x - hScroll.viewportSize / 3f).toInt().coerceAtLeast(0)) }
        }
    }

    fun findNextHit() {
        val i = TextEditorLogic.findNext(value.text, query, value.selection.max, ignoreCase)
        if (i >= 0) { select(i, query.length); reveal(i) }
        else Toast.makeText(context, if (query.isEmpty()) "Gib zuerst einen Suchtext ein" else "Kein Treffer", Toast.LENGTH_SHORT).show()
    }

    val d = loaded
    val fail = failMsg
    if (fail != null) {
        Text(fail, Modifier.padding(16.dp))
        return
    }
    if (d == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val canSave = uri != null
    val changed = value.text.hashCode() != savedHash
    val dirty = canSave && changed
    LaunchedEffect(dirty) { unsaved = dirty }
    val canUndo = historyVersion >= 0 && history.canUndo
    val canRedo = historyVersion >= 0 && history.canRedo

    fun doSave(allowTruncateMode: Boolean = false, asUtf8: Boolean = false, then: () -> Unit = {}) {
        val target = uri ?: return
        if (saving) return
        val text = value.text
        val charset = if (asUtf8) Charsets.UTF_8 else d.charset
        val bom = !asUtf8 && d.bom
        if (!TextEditorLogic.canEncode(text, charset)) {
            utf8Ask = { doSave(allowTruncateMode = allowTruncateMode, asUtf8 = true, then = then) }
            return
        }
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = TextEditorLogic.encode(TextEditorLogic.applyLineEnding(text, ending), charset, bom)
                    writeEditorUri(context, target, bytes, allowTruncateMode)
                }
            }
            saving = false
            val err = result.exceptionOrNull()
            if (err == null) {
                savedHash = text.hashCode()
                if (asUtf8) loaded = d.copy(charset = Charsets.UTF_8, bom = false)
                toastOnMain(context, "Gespeichert", Toast.LENGTH_SHORT)
                then()
            } else if (err is WtFallbackRequired) {
                wtAsk = { doSave(allowTruncateMode = true, asUtf8 = asUtf8, then = then) }
            } else {
                toastOnMain(context, TextEditorLogic.saveErrorMessage(err), Toast.LENGTH_LONG)
            }
        }
    }

    BackHandler(enabled = changed) { showLeave = true }
    if (showLeave) {
        AlertDialog(
            onDismissRequest = { showLeave = false },
            title = { Text("Ungespeicherte Änderungen") },
            text = {
                Text(
                    if (canSave) "Du hast die Datei geändert. Vor dem Schließen speichern?"
                    else "Dieser Text gehört zu keiner Datei und kann hier nicht gespeichert werden. Beim Schließen gehen deine Änderungen verloren. " +
                        "Kopiere ihn vorher, wenn du ihn behalten willst.",
                )
            },
            confirmButton = {
                if (canSave) {
                    TextButton(onClick = {
                        showLeave = false
                        doSave(then = { (context as? Activity)?.finish() })
                    }) { Text("Speichern") }
                }
            },
            dismissButton = {
                FlowRow {
                    TextButton(onClick = { showLeave = false }) { Text("Abbrechen") }
                    TextButton(onClick = {
                        showLeave = false
                        (context as? Activity)?.finish()
                    }) { Text("Verwerfen") }
                }
            },
        )
    }

    val askWt = wtAsk
    if (askWt != null) {
        AlertDialog(
            onDismissRequest = { wtAsk = null },
            title = { Text("Sicheres Speichern nicht möglich") },
            text = {
                Text(
                    "An diesem Speicherort muss die Datei zuerst geleert und dann neu geschrieben werden. " +
                        "Bricht das Speichern dabei ab, kann der Inhalt verloren gehen. Trotzdem speichern?",
                )
            },
            confirmButton = { TextButton(onClick = { wtAsk = null; askWt() }) { Text("Trotzdem speichern") } },
            dismissButton = { TextButton(onClick = { wtAsk = null }) { Text("Abbrechen") } },
        )
    }

    val askUtf8 = utf8Ask
    if (askUtf8 != null) {
        AlertDialog(
            onDismissRequest = { utf8Ask = null },
            title = { Text("Zeichen passen nicht zur Datei") },
            text = {
                Text(
                    "Der Text enthält Zeichen, die es im bisherigen Format der Datei (" + TextEditorLogic.charsetLabel(d) +
                        ") nicht gibt. Sie würden als „?“ gespeichert. Im Format UTF-8 bleiben alle Zeichen erhalten.",
                )
            },
            confirmButton = { TextButton(onClick = { utf8Ask = null; askUtf8() }) { Text("Als UTF-8 speichern") } },
            dismissButton = { TextButton(onClick = { utf8Ask = null }) { Text("Abbrechen") } },
        )
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (canSave) TextButton(onClick = { doSave() }, enabled = dirty && !saving) { Text("Speichern") }
            TextButton(onClick = {
                history.undo(UndoHistory.Snap(value.text, value.selection.start))?.let {
                    value = TextFieldValue(it.text, TextRange(it.selection.coerceIn(0, it.text.length)))
                    historyVersion++
                }
            }, enabled = canUndo) { Text("Rückgängig") }
            TextButton(onClick = {
                history.redo(UndoHistory.Snap(value.text, value.selection.start))?.let {
                    value = TextFieldValue(it.text, TextRange(it.selection.coerceIn(0, it.text.length)))
                    historyVersion++
                }
            }, enabled = canRedo) { Text("Wiederherstellen") }
            TextButton(onClick = { showFind = !showFind }) { Text("Suchen") }
            TextButton(onClick = { lineNumbers = !lineNumbers }, enabled = !wrap) { Text(if (lineNumbers) "Zeilennummern aus" else "Zeilennummern an") }
            TextButton(onClick = { fontSize = EditorFontLogic.step(fontSize, -1) }, enabled = fontSize > EditorFontLogic.MIN) { Text("A−", modifier = Modifier.semantics { contentDescription = "Schrift kleiner" }) }
            Text("$fontSize", style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { fontSize = EditorFontLogic.step(fontSize, 1) }, enabled = fontSize < EditorFontLogic.MAX) { Text("A+", modifier = Modifier.semantics { contentDescription = "Schrift größer" }) }
            TextButton(onClick = { wrap = !wrap }) { Text(if (wrap) "Umbruch aus" else "Umbruch an") }
        }
        // Eigene Zeile: am Ende der scrollenden Leiste wäre „nicht gespeichert“ meist nicht zu sehen.
        Text(
            (if (!canSave) "Geteilter Text, kann nicht gespeichert werden" else if (saving) "Wird gespeichert …"
            else if (dirty) "Geändert, nicht gespeichert" else "Keine Änderungen") +
                " · " + TextEditorLogic.charsetLabel(d) + " · " + ending.name,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
        if (warnSize > 0L) {
            Text(
                "Große Datei (" + TextEditorLogic.formatSize(warnSize) + "): Bearbeiten kann langsam sein.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        if (showFind) {
            // Höhe begrenzt und scrollbar, damit bei Tastatur und großer Schrift noch Text zu sehen ist.
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
            ) {
                OutlinedTextField(query, { query = it }, label = { Text("Suchen nach") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow {
                    TextButton(onClick = { findNextHit() }) { Text("Weiter") }
                    FilterChip(
                        selected = !ignoreCase,
                        onClick = { ignoreCase = !ignoreCase },
                        label = { Text("Groß-/Kleinschreibung beachten") },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                OutlinedTextField(replacement, { replacement = it }, label = { Text("Ersetzen durch") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow {
                    TextButton(onClick = {
                        val sel = value.selection
                        val r = TextEditorLogic.replaceAt(value.text, sel.min, query, replacement, ignoreCase)
                        if (r != null && sel.length == query.length) {
                            applyText(TextFieldValue(r, TextRange(sel.min + replacement.length)), force = true)
                        }
                        findNextHit()
                    }) { Text("Ersetzen") }
                    TextButton(onClick = {
                        val (t, n) = TextEditorLogic.replaceAll(value.text, query, replacement, ignoreCase)
                        if (n > 0) applyText(TextFieldValue(t, TextRange(0)), force = true)
                        val msg = if (n == 0) "Kein Treffer" else "$n-mal ersetzt. „Rückgängig“ macht es rückgängig."
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }) { Text("Alle ersetzen") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        gotoLine,
                        { gotoLine = it.filter(Char::isDigit) },
                        label = { Text("Zeile") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val n = gotoLine.toIntOrNull()
                        if (n != null) {
                            val o = TextEditorLogic.offsetOfLine(value.text, n)
                            value = value.copy(selection = TextRange(o))
                            reveal(o)
                        }
                    }) { Text("Gehe zu") }
                }
            }
        }
        val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = fontSize.sp, color = MaterialTheme.colorScheme.onSurface)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Mindestgröße = sichtbare Fläche: Tippen unter oder neben kurzem Text setzt den Cursor.
            val minH = maxHeight
            val minW = (maxWidth - 72.dp).coerceAtLeast(48.dp)
            Row(Modifier.fillMaxSize().verticalScroll(vScroll)) {
                if (lineNumbers && !wrap) {
                    val numbers = remember(value.text) { TextEditorLogic.lineNumbers(value.text) }
                    Text(
                        numbers,
                        style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 6.dp)
                            .clearAndSetSemantics { },
                    )
                }
                val boxMod = if (wrap) Modifier.weight(1f).padding(start = 6.dp)
                else Modifier.horizontalScroll(hScroll).padding(start = 6.dp)
                Box(boxMod) {
                    BasicTextField(
                        value = value,
                        modifier = (if (wrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = minW)).heightIn(min = minH),
                        onValueChange = { applyText(it) },
                        onTextLayout = { layoutRef[0] = it },
                        textStyle = style,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

/** Zeigt einen Toast immer auf dem Hauptthread (Speichern läuft in einer Coroutine). */
private fun toastOnMain(context: android.content.Context, text: String, length: Int) {
    android.os.Handler(android.os.Looper.getMainLooper()).post { Toast.makeText(context, text, length).show() }
}
