package app.orbitly

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Auffindbare Reste gelöschter Dateien im internen Speicher und auf eingelegten Karten, ohne Root: Papierkorb des Systems,
 * versteckte Papierkorb-Ordner und Vorschaubilder. Liest nur; geschrieben wird allein in den eigenen Zwischenspeicher.
 *
 * Mit Shizuku zusätzlich `Android/data` und `Android/media` anderer Apps ([RecLeftShell]).
 *
 * Blockierend, nicht im Hauptthread aufrufen. Privates bleibt im Normalbetrieb außen vor ([HideRules]).
 */
object RecLeftovers {
    private const val COPY_DIR = "rec_vorschau"
    private const val ID_BATCH = 200
    private const val BATCH_BYTES = 2 * 1024 * 1024
    private const val THUMB_READ_MAX = 2L * 1024 * 1024

    /** Zeitgrenzen der Suche über Shizuku: Auflisten je Ordner und alles zusammen. */
    private const val LIST_MS = 90_000L
    private const val SHELL_MS = 240_000L
    private const val SHELL_CANDIDATES = 20_000

    @Volatile private var lastHint: String? = null

    /**
     * Fehlendes Recht in Alltagssprache samt nächstem Schritt und was Shizuku zusätzlich brächte, oder null.
     * Vor „nichts gefunden“ abfragen.
     */
    fun accessHint(context: Context): String? = listOfNotNull(storageHint(context), shizukuHint()).joinToString(" ").ifEmpty { null }

    private fun shizukuHint(): String? = if (RecShell.hasPermission()) null else
        "Mit Shizuku findet Orbitly zusätzlich Papierkörbe und Vorschaubilder in den Ordnern anderer Apps (Android/data und Android/media). " +
            if (RecShell.available()) "Erlaube Orbitly dafür den Zugriff auf Shizuku." else "Starte dafür Shizuku und erlaube Orbitly den Zugriff."

    private fun storageHint(context: Context): String? = when {
        Build.VERSION.SDK_INT >= 30 ->
            // Ohne eingehängten Speicher wirft die Abfrage, statt „nein“ zu sagen.
            if (runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)) null
            else "Orbitly darf noch nicht auf alle Dateien zugreifen, deshalb können Funde fehlen. " +
                "Erlaube in den Einstellungen „Zugriff auf alle Dateien“ und suche dann erneut."
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED ->
            "Orbitly darf den Speicher noch nicht lesen, deshalb können Funde fehlen. " +
                "Erlaube den Zugriff auf den Speicher und suche dann erneut."
        !Environment.isExternalStorageLegacy() ->
            "Diese Android-Version lässt Orbitly nicht in die Ordner anderer Apps schauen, deshalb können Funde fehlen."
        else -> null
    }

    /** Was bei der letzten Suche offen blieb (nicht lesbare Ordner, erreichte Grenzen), oder null. */
    fun scanHint(): String? = lastHint

    /** [useShizuku] false: ein erlaubtes Shizuku bleibt ungenutzt. */
    fun scan(context: Context, sink: RecSink, useShizuku: Boolean = true) {
        lastHint = null
        val app = context.applicationContext
        HideRules.init(app)
        PrivateAreas.init(app)
        Run(app, sink, RecLeftLimits(), useShizuku).start()
    }

    private class Run(val app: Context, val sink: RecSink, val limits: RecLeftLimits, val useShizuku: Boolean) {
        private val resolver: ContentResolver = app.contentResolver
        private val seen = HashSet<String>()
        /** Von der Ordnersuche schon beurteilt; die Suche über Shizuku lässt sie aus. */
        private val shellSkip = HashSet<String>()
        private var foundCount = 0
        private var limited = false
        private var mediaFailed = false
        private var copyFailed = false
        private var fileFailed = false
        private val copyDir = File(app.cacheDir, COPY_DIR)
        private var copies = 0
        private var copyBytes = 0L

        /** Nur mit vollem Zugriff zeigt die Medienliste alles; sonst sagt ein fehlender Eintrag nichts aus. */
        private val mediaListComplete = storageHint(app) == null

        private val pendingThumbs = ArrayList<RecLeftEntry>()
        private val pendingParts = ArrayList<Pair<RecLeftEntry, RecLeftJpeg>>()
        private var pendingPartBytes = 0
        private var shellFailed = false
        private var shellDeadline = 0L
        private val shellInfos = HashSet<String>()
        private var infoPath: String? = null
        private var infoBytes: ByteArray? = null

        private fun stopped() = sink.isCancelled || foundCount >= limits.maxFound

        fun start() {
            deleteTree(copyDir) // Kopien des vorigen Laufs
            // Eingelegte Karten und interner Speicher; USB-Speicher durchsucht die binäre Suche.
            val roots = StorageRoots.volumes(app).filter { it.kind == RootKind.INTERN || it.kind == RootKind.SD_KARTE }
                .map { StorageLogic.normalize(it.path) }.distinct()
            sink.progress(0, 0)
            systemTrash(roots)
            val walk = RecLeftWalk(
                limits = limits,
                isCancelled = ::stopped,
                skip = { HideRules.isHiddenPath(it) || StorageLogic.needsShizukuOnDevice(it, Build.VERSION.SDK_INT) },
                onVisit = { sink.progress(it, 0) },
                onEntry = ::entry,
            )
            for (root in roots) {
                if (stopped()) break
                walk.walk(root)
            }
            flushThumbs()
            flushParts()
            if (useShizuku && !stopped() && RecShell.hasPermission()) shellSearch(roots, walk.visited)
            sink.progress(walk.visited, 0)
            if (foundCount >= limits.maxFound || walk.limited) limited = true
            lastHint = listOfNotNull(
                "Der Papierkorb des Systems ließ sich nicht vollständig lesen.".takeIf { mediaFailed },
                "Einige Ordner oder Dateien ließen sich nicht lesen.".takeIf { walk.unreadableDirs > 0 || fileFailed },
                "Einige Ordner anderer Apps ließen sich auch über Shizuku nicht vollständig lesen.".takeIf { shellFailed },
                "Einige Vorschaubilder ließen sich nicht zwischenspeichern. Prüfe, ob genug Speicher frei ist.".takeIf { copyFailed },
                "Es gibt sehr viele Dateien, deshalb wurde nicht alles durchsucht.".takeIf { limited },
            ).joinToString(" ").ifEmpty { null }
        }

        private fun emit(item: RecFound) {
            if (stopped()) return
            foundCount++
            sink.found(item)
        }

        // ---- Papierkorb des Systems ----

        private fun systemTrash(roots: List<String>) {
            if (Build.VERSION.SDK_INT < 30) return
            val columns = arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DATE_EXPIRES,
                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE,
            )
            val table = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.IS_TRASHED} = 1")
            }
            try {
                val cursor = resolver.query(table, columns, args, null)
                if (cursor == null) { mediaFailed = true; return }
                cursor.use { c ->
                    while (c.moveToNext()) {
                        if (stopped()) return
                        val id = c.getLong(0)
                        val data = c.getString(4).orEmpty()
                        val root = StorageLogic.volumeFor(data, roots)
                        if (data.isNotEmpty() && root == null) continue // USB-Speicher
                        val fileName = data.substringAfterLast('/')
                        val stored = c.getString(1).orEmpty().ifEmpty { fileName }
                        val parsed = RecLeftLogic.parseTrashed(stored) ?: RecLeftLogic.parseTrashed(fileName)
                        val name = RecLeftLogic.parseTrashed(stored)?.original ?: stored
                        val folder = c.getString(3).orEmpty().trim('/')
                        if (HideRules.isHiddenMedia(if (folder.isEmpty()) "" else "$folder/", name, data)) continue
                        if (data.isNotEmpty() && root != null) {
                            val original = data.substringBeforeLast('/') + "/" + name
                            if (hidden(data, root) || hidden(original, root)) continue
                            seen += data
                        }
                        val mime = c.getString(7).orEmpty()
                        val ext = RecLeftLogic.extensionOf(name).ifEmpty {
                            MimeTypeMap.getSingleton().getExtensionFromMimeType(mime).orEmpty()
                        }
                        val size = c.getLong(2).coerceAtLeast(0)
                        val expires = if (c.isNull(5)) parsed?.expiresAt else c.getLong(5) * 1000
                        emit(
                            RecFound(
                                id = "left:media:$id",
                                name = RecLeftLogic.safeName(name),
                                extension = ext,
                                kind = kindOf(ext, mime),
                                sizeBytes = size,
                                origin = RecOrigin.LEFTOVER,
                                quality = if (size > 0) RecQuality.GOOD else RecQuality.UNKNOWN,
                                location = RecLocation.ContentUri(ContentUris.withAppendedId(table, id).toString()),
                                folder = folder.ifEmpty { null },
                                modifiedAt = if (c.isNull(6)) null else c.getLong(6) * 1000,
                                note = RecLeftLogic.systemTrashNote(expires, System.currentTimeMillis()),
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // Fehlendes Recht oder Fehler der Medienverwaltung einzelner Hersteller: die Ordnersuche läuft trotzdem.
                mediaFailed = true
            }
        }

        private fun kindOf(ext: String, mime: String): RecKind {
            val byName = RecLeftLogic.kindOf(ext)
            return when {
                byName != RecKind.OTHER -> byName
                mime.startsWith("image/") -> RecKind.IMAGE
                mime.startsWith("video/") -> RecKind.VIDEO
                mime.startsWith("audio/") -> RecKind.AUDIO
                else -> RecKind.OTHER
            }
        }

        private fun hidden(path: String, root: String) = RecLeftLogic.hiddenDeep(path, root, HideRules::isHiddenPath)

        // ---- Dateien aus der Ordnersuche ----

        private fun entry(e: RecLeftEntry) {
            if ("/Android/" in e.path) shellSkip += e.path
            when (e.place) {
                RecLeftPlace.SYSTEM_TRASHED -> systemTrashedFile(e)
                RecLeftPlace.TRASH_FOLDER -> trashFile(e)
                RecLeftPlace.THUMBNAIL -> {
                    pendingThumbs += e
                    if (pendingThumbs.size >= ID_BATCH) flushThumbs()
                }
                RecLeftPlace.THUMB_DATA -> thumbData(e)
            }
        }

        private fun systemTrashedFile(e: RecLeftEntry) {
            if (e.path in seen) return
            val parsed = RecLeftLogic.parseTrashed(e.name) ?: return
            val dir = e.path.substringBeforeLast('/')
            if (hidden("$dir/${parsed.original}", e.volumeRoot)) return
            emitFile(
                e, RecLeftLogic.safeName(parsed.original), dir.removePrefix(e.volumeRoot).trim('/').ifEmpty { null },
                RecLeftLogic.systemTrashNote(parsed.expiresAt, System.currentTimeMillis()),
            )
        }

        private fun trashFile(e: RecLeftEntry) {
            val trashRoot = e.trashRoot ?: return
            val original = RecLeftLogic.originalOf(e.volumeRoot, trashRoot, e.path) { if (e.viaShell) readShellInfo(it) else readInfo(it) }
            if (original != null && hidden(original.path, e.volumeRoot)) return
            emitFile(
                e, original?.name ?: RecLeftLogic.safeName(e.name), original?.folder,
                RecLeftLogic.trashNote(trashRoot.substringAfterLast('/')),
            )
        }

        private fun emitFile(e: RecLeftEntry, name: String?, folder: String?, note: String) {
            val ext = RecLeftLogic.extensionOf(name.orEmpty()).ifEmpty { RecLeftLogic.sniff(readFirst(e, 16) ?: ByteArray(0)) }
            emit(
                RecFound(
                    id = "left:file:${e.path}",
                    name = name,
                    extension = ext,
                    kind = RecLeftLogic.kindOf(ext),
                    sizeBytes = e.size,
                    origin = RecOrigin.LEFTOVER,
                    quality = RecQuality.GOOD,
                    location = locationOf(e),
                    folder = folder,
                    modifiedAt = e.modifiedAt.takeIf { it > 0 },
                    note = note,
                ),
            )
        }

        /** Begleitdatei eines Papierkorbs; die letzte bleibt gemerkt, weil gelöschte Ordner viele Dateien teilen. */
        private fun readInfo(path: String): ByteArray? {
            if (path != infoPath) {
                val f = File(path)
                infoBytes = if (isSymlink(f) || !f.isFile) null else readStart(path, 64 * 1024)
                infoPath = path
            }
            return infoBytes
        }

        private fun locationOf(e: RecLeftEntry): RecLocation = if (e.viaShell) RecLocation.ShellPath(e.path) else RecLocation.FilePath(e.path)

        private fun readFirst(e: RecLeftEntry, max: Int): ByteArray? = if (e.viaShell) readShell(e.path, max) else readStart(e.path, max)

        private fun readStart(path: String, max: Int): ByteArray? = try {
            RandomAccessFile(path, "r").use { f ->
                val out = ByteArray(minOf(f.length(), max.toLong()).toInt())
                f.readFully(out)
                out
            }
        } catch (e: IOException) {
            fileFailed = true
            null
        }

        // ---- Vorschaubilder ----

        /** Welche Kennungen stehen noch in der Medienliste (auch im Papierkorb)? null = nicht feststellbar. */
        private fun knownIds(ids: Collection<Long>): Set<Long>? {
            if (ids.isEmpty()) return emptySet()
            return query(MediaStore.MediaColumns._ID, "${MediaStore.MediaColumns._ID} IN (${ids.joinToString(",")})", null) { it.getLong(0) }
        }

        /** Welche Dateinamen stehen noch in der Medienliste? Klein geschrieben; null = nicht feststellbar. */
        private fun knownNames(names: Collection<String>): Set<String>? {
            if (names.isEmpty()) return emptySet()
            val column = MediaStore.MediaColumns.DISPLAY_NAME
            return query(column, "$column IN (${names.joinToString(",") { "?" }})", names.toTypedArray()) { it.getString(0)?.lowercase() }
        }

        private fun <T : Any> query(column: String, where: String, values: Array<String>?, read: (android.database.Cursor) -> T?): Set<T>? = try {
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
                if (values != null) putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, values)
                if (Build.VERSION.SDK_INT >= 30) {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
            }
            resolver.query(MediaStore.Files.getContentUri("external"), arrayOf(column), args, null)?.use { c ->
                val out = HashSet<T>()
                while (c.moveToNext()) read(c)?.let { out += it }
                out
            }
        } catch (e: RuntimeException) {
            null
        }

        private fun flushThumbs() {
            if (pendingThumbs.isEmpty()) return
            val batch = pendingThumbs.map { it to RecLeftLogic.thumbKey(it.volumeRoot, it.path) }
            pendingThumbs.clear()
            if (stopped()) return
            val ids = knownIds(batch.mapNotNull { (it.second as? RecLeftThumbKey.MediaId)?.id }.distinct())
            val names = knownNames(
                batch.mapNotNull { (it.second as? RecLeftThumbKey.FileName)?.name }.flatMap(RecLeftLogic::originalNames).distinct(),
            )
            for ((e, key) in batch) {
                if (stopped()) return
                val verified = when (key) {
                    is RecLeftThumbKey.MediaId -> {
                        if (ids != null && key.id in ids) continue
                        ids != null && mediaListComplete
                    }
                    is RecLeftThumbKey.FileName -> {
                        val wanted = RecLeftLogic.originalNames(key.name)
                        if (names != null && wanted.any { it.lowercase() in names }) continue
                        val beside = besideThumbs(e, wanted)
                        if (beside == true) continue
                        beside != null && names != null && mediaListComplete
                    }
                    RecLeftThumbKey.Unknown -> false
                }
                thumbFile(e, verified)
            }
        }

        /** Liegt das Original neben dem Vorschau-Ordner? null = nicht feststellbar. */
        private fun besideThumbs(e: RecLeftEntry, names: List<String>): Boolean? {
            var dir = File(e.path).parentFile
            while (dir != null && !dir.name.equals(".thumbnails", ignoreCase = true)) dir = dir.parentFile
            val parent = dir?.parentFile ?: return false
            if (!e.viaShell) return names.any { File(parent, it).exists() }
            // Die Vorschau selbst fragt mit: Fehlt auch sie in der Antwort, hat die Abfrage nicht funktioniert.
            val there = shellExisting(names.map { File(parent, it).path } + e.path)
            return if (e.path in there) there.size > 1 else null
        }

        private fun thumbFile(e: RecLeftEntry, verified: Boolean) {
            val whole = e.size <= THUMB_READ_MAX
            val bytes = readFirst(e, if (whole) e.size.toInt() else 16) ?: return
            val ext = RecLeftLogic.sniff(bytes)
            if (RecLeftLogic.kindOf(ext) != RecKind.IMAGE) return
            val quality = when {
                ext != "jpg" || !whole -> RecQuality.UNKNOWN
                RecLeftThumbData.jpegEnd(bytes, 0, bytes.size) > 0 -> RecQuality.GOOD
                else -> RecQuality.PARTIAL
            }
            emitThumb(
                e, id = "left:file:${e.path}", location = locationOf(e), ext = ext, size = e.size, quality = quality,
                name = (RecLeftLogic.thumbKey(e.volumeRoot, e.path) as? RecLeftThumbKey.FileName)?.name, verified = verified,
            )
        }

        private fun emitThumb(
            e: RecLeftEntry, id: String, location: RecLocation, ext: String, size: Long, quality: RecQuality, name: String?, verified: Boolean,
        ) = emit(
            RecFound(
                id = id,
                name = name?.let(RecLeftLogic::safeName),
                extension = ext,
                kind = RecKind.IMAGE,
                sizeBytes = size,
                origin = RecOrigin.LEFTOVER,
                quality = quality,
                location = location,
                modifiedAt = e.modifiedAt.takeIf { it > 0 && e.place == RecLeftPlace.THUMBNAIL },
                note = RecLeftLogic.thumbNote(RecLeftLogic.isVideoThumb(e.volumeRoot, e.path), verified),
            ),
        )

        // ---- Ordner anderer Apps über Shizuku ----

        private fun shellOver() = stopped() || System.nanoTime() > shellDeadline

        private fun shellSearch(roots: List<String>, visitedBefore: Long) {
            shellDeadline = System.nanoTime() + SHELL_MS * 1_000_000
            val trash = ArrayList<RecLeftEntry>()
            val thumbs = ArrayList<RecLeftEntry>()
            var visited = visitedBefore
            for (root in roots) {
                val bases = shellExisting(RecLeftShell.bases(root))
                for (base in bases) {
                    if (shellOver()) break
                    val end = minOf(shellDeadline, System.nanoTime() + LIST_MS * 1_000_000)
                    var full = false
                    val lines = RecLeftPathSplitter { path ->
                        if (++visited % 200 == 0L) sink.progress(visited, 0)
                        if (visited - visitedBefore > limits.maxEntries || trash.size + thumbs.size >= SHELL_CANDIDATES) {
                            full = true
                            throw RecLeftEnough()
                        }
                        if (RecLeftShell.isInfoFile(path)) shellInfos += path
                        val e = RecLeftShell.classify(root, base, path)
                        if (e != null && path !in shellSkip && path !in seen && !hidden(path, root)) {
                            if (e.place == RecLeftPlace.THUMBNAIL) thumbs += e else trash += e
                        }
                    }
                    val ok = shellRun(RecLeftShell.listCommand(base), lines) { System.nanoTime() > end }
                    if (full || System.nanoTime() > end) limited = true else if (!ok || lines.dropped > 0) shellFailed = true
                }
            }
            // Papierkörbe zuerst: Dort liegen die ganzen Dateien.
            for (batch in (trash + thumbs).chunked(100)) {
                if (shellOver()) break
                for (e in withStat(batch)) {
                    if (shellOver()) break
                    entry(e)
                }
                flushThumbs()
            }
            if (!stopped() && System.nanoTime() > shellDeadline) limited = true
        }

        /** Startet einen lesenden Befehl; true bei fehlerfreiem Ende. Das bis dahin Gelesene steht in jedem Fall in [out]. */
        private fun shellRun(command: Array<String>, out: OutputStream, isOver: () -> Boolean = { false }): Boolean = try {
            RecShellCopy.copy(ShizukuBridge.startProcess(command), out, { isOver() || shellOver() })
            !isOver() && !shellOver()
        } catch (e: RecLeftEnough) {
            true
        } catch (e: IOException) {
            false
        }

        private fun shellExisting(paths: List<String>): Set<String> {
            val out = LinkedHashSet<String>()
            // Fehlende Pfade melden einen Fehlercode; es zählt, was ausgegeben wurde.
            shellRun(RecLeftShell.existingCommand(paths), RecLeftPathSplitter { out += it })
            return out
        }

        /** Ergänzt Größe und Zeit; leere und inzwischen verschwundene Dateien entfallen. */
        private fun withStat(batch: List<RecLeftEntry>): List<RecLeftEntry> {
            val out = java.io.ByteArrayOutputStream()
            shellRun(RecLeftShell.statCommand(batch.map { it.path }), out)
            val stats = RecLeftShell.parseStat(out.toString("UTF-8"), batch.size)
            if (stats == null) {
                // Mindestens eine Datei fehlt: halbieren, bis die Zuordnung wieder eindeutig ist.
                if (batch.size == 1 || shellOver()) return emptyList()
                val half = batch.size / 2
                return withStat(batch.take(half)) + withStat(batch.drop(half))
            }
            return batch.zip(stats).mapNotNull { (e, s) -> if (s.first > 0) e.copy(size = s.first, modifiedAt = s.second) else null }
        }

        private fun readShell(path: String, max: Int): ByteArray? {
            val out = RecLeftHead(max)
            return try {
                RecShell.copyTo(path, out, ::shellOver)
                if (shellOver()) null else out.bytes
            } catch (e: RecLeftEnough) {
                out.bytes
            } catch (e: IOException) {
                if (!shellOver()) shellFailed = true
                null
            }
        }

        /** Nur Begleitdateien, die beim Auflisten als gewöhnliche Datei vorkamen: keine Verknüpfungen, keine unnötigen Fehlversuche. */
        private fun readShellInfo(path: String): ByteArray? {
            if (path !in shellInfos) return null
            if (path != infoPath) {
                infoBytes = readShell(path, 64 * 1024)
                infoPath = path
            }
            return infoBytes
        }

        // ---- Sammeldateien ----

        private fun thumbData(e: RecLeftEntry) {
            val size = minOf(e.size, limits.maxThumbDataBytes)
            if (size < e.size) limited = true
            try {
                RandomAccessFile(e.path, "r").use { f ->
                    val complete = RecLeftThumbData.extract(
                        size = size,
                        withIds = RecLeftThumbData.hasIds(e.name),
                        read = { at, buffer, start, length ->
                            f.seek(at)
                            f.read(buffer, start, length)
                        },
                        isCancelled = ::stopped,
                        found = { jpeg ->
                            pendingParts += e to jpeg
                            pendingPartBytes += jpeg.bytes.size
                            if (pendingParts.size >= ID_BATCH || pendingPartBytes >= BATCH_BYTES) flushParts()
                            !stopped() && copies < limits.maxCopies && copyBytes < limits.maxCopyBytes
                        },
                    )
                    if (!complete && !stopped()) {
                        if (copies >= limits.maxCopies || copyBytes >= limits.maxCopyBytes) limited = true else fileFailed = true
                    }
                }
            } catch (x: IOException) {
                fileFailed = true
            }
            flushParts()
        }

        private fun flushParts() {
            if (pendingParts.isEmpty()) return
            val batch = pendingParts.toList()
            pendingParts.clear()
            pendingPartBytes = 0
            if (stopped()) return
            val ids = knownIds(batch.mapNotNull { it.second.mediaId }.distinct())
            for ((e, jpeg) in batch) {
                if (stopped()) return
                val id = jpeg.mediaId
                if (id != null && ids != null && id in ids) continue
                val whole = jpeg.offset == 0L && jpeg.bytes.size.toLong() == e.size
                val path = if (whole) e.path else copy(e, jpeg) ?: continue
                emitThumb(
                    e, id = "left:thumb:${e.path}@${jpeg.offset}", location = RecLocation.FilePath(path), ext = "jpg", size = jpeg.bytes.size.toLong(),
                    quality = RecQuality.GOOD, name = null, verified = id != null && ids != null && mediaListComplete,
                )
            }
        }

        /** Einzelnes Bild aus einer Sammeldatei als kleine Datei im eigenen Zwischenspeicher. */
        private fun copy(e: RecLeftEntry, jpeg: RecLeftJpeg): String? {
            if (copies >= limits.maxCopies || copyBytes + jpeg.bytes.size > limits.maxCopyBytes) { limited = true; return null }
            val key = MessageDigest.getInstance("SHA-256").digest(e.path.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
            val target = File(copyDir, "$key-${jpeg.offset}.jpg")
            return try {
                copyDir.mkdirs()
                target.writeBytes(jpeg.bytes)
                copies++
                copyBytes += jpeg.bytes.size
                target.absolutePath
            } catch (x: IOException) {
                target.delete()
                copyFailed = true
                null
            }
        }
    }
}
