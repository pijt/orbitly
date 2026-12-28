package app.orbitly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

enum class ChecksumAlgorithm(val label: String, val javaName: String) {
    MD5("MD5", "MD5"),
    SHA1("SHA-1", "SHA-1"),
    SHA256("SHA-256", "SHA-256"),
}

/** Prüfsumme einer Datei; [hex] null = nicht lesbar ([error] sagt warum). */
data class ChecksumEntry(val path: String, val hex: String?, val error: String? = null)

/** Reine Prüfsummen-Logik, ohne Android. */
object Checksums {
    /** Hex-Text über den Strom; [onBytes] bekommt die Länge jedes gelesenen Blocks und kann mit einer Exception abbrechen. */
    fun digest(input: InputStream, algorithm: ChecksumAlgorithm, onBytes: (Int) -> Unit = {}): String {
        val md = MessageDigest.getInstance(algorithm.javaName)
        val buf = ByteArray(64 * 1024)
        input.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                onBytes(n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Dateien unter [paths]; Ordner werden rekursiv betreten (Ordner-Links nie), Reihenfolge stabil nach Pfad. */
    fun collectFiles(paths: List<String>): List<File> {
        val out = LinkedHashMap<String, File>()
        fun walk(f: File) {
            if (isSymlink(f) && f.isDirectory) return
            if (f.isDirectory) f.listFiles()?.sortedBy { it.name }?.forEach { walk(it) }
            else if (f.isFile) out.putIfAbsent(f.absolutePath, f)
        }
        paths.forEach { walk(File(it)) }
        return out.values.toList()
    }

    /** Text im Format von sha256sum & Co.: "<hex>  <Pfad>" je Zeile; nicht lesbare Dateien entfallen. */
    fun format(entries: List<ChecksumEntry>): String =
        entries.filter { it.hex != null }.joinToString("\n") { "${it.hex}  ${it.path}" }
}

/** Ergebnis einer Duplikatsuche (Payload von [AnalysisJobs.duplicates]). */
data class DuplicateJobResult(val groups: List<DupResultGroup>, val fileCount: Int)

/**
 * Suchen und Auswerten als [JobWork] (Art [JobKind.ANALYSIS]). Löschen nie: die Ergebnisse (Payload) zeigt die
 * Oberfläche an, gelöscht wird nur auf ausdrücklichen Wunsch über [FileJobs].
 */
object AnalysisJobs {
    /** Prüfsummen für [paths] (Dateien und Ordner). Payload: `List<ChecksumEntry>`. */
    fun checksums(paths: List<String>, algorithm: ChecksumAlgorithm): JobWork = { ctx ->
        withContext(Dispatchers.IO) {
            ctx.items(0, 0, "Dateien werden gesammelt …")
            val files = Checksums.collectFiles(paths)
            val total = files.sumOf { it.length() }
            var doneBytes = 0L
            val entries = ArrayList<ChecksumEntry>(files.size)
            for ((i, f) in files.withIndex()) {
                ctx.throwIfCancelled()
                try {
                    val hex = Checksums.digest(FileInputStream(f), algorithm) { n ->
                        doneBytes += n
                        ctx.bytes(doneBytes, total, f.name, i, files.size)
                        ctx.throwIfCancelled()
                    }
                    entries += ChecksumEntry(f.absolutePath, hex)
                } catch (e: IOException) {
                    entries += ChecksumEntry(f.absolutePath, null, JobErrorText.describe(e))
                }
            }
            val bad = entries.count { it.hex == null }
            JobOutcome(
                "${algorithm.label}: ${entries.size - bad} ${if (entries.size - bad == 1) "Datei" else "Dateien"} berechnet" + if (bad > 0) ", $bad nicht lesbar" else "",
                errors = entries.filter { it.hex == null }.map { "${File(it.path).name}: ${it.error}" },
                payload = entries,
            )
        }
    }

    /**
     * Exakte Duplikatsuche wie im Duplikatfinder: sammeln, Metadaten (nur wenn Dauer/Auflösung/Format verlangt),
     * Vorauswahl, bei [DupCriteria.checksum] SHA-256. [metaOf] liest die Metadaten (Standard: [FileMeta.info]).
     * Payload: [DuplicateJobResult].
     */
    fun duplicates(
        entries: List<FileItem>,
        recursive: Boolean,
        criteria: DupCriteria,
        metaOf: (String) -> FileMeta.Info = { FileMeta.info(it) },
    ): JobWork = { ctx ->
        withContext(Dispatchers.IO) {
            ctx.items(0, 0, "Dateien werden gesammelt …")
            val files = DuplicateFinderLogic.collect(entries, recursive)
            val needMeta = criteria.duration || criteria.resolution || criteria.aspect
            val cands = files.mapIndexed { i, f ->
                ctx.throwIfCancelled()
                if (needMeta) {
                    ctx.items(i, files.size, "Datei wird gelesen: ${f.name}")
                    val m = metaOf(f.path)
                    DupCandidate(f, m.durationMs, m.width, m.height)
                } else {
                    DupCandidate(f, null, null, null)
                }
            }
            val total = if (criteria.checksum) DuplicateFinderLogic.hashCount(DuplicateFinderLogic.preGroups(cands, criteria)) else 0
            var done = 0
            val groups = DuplicateFinderLogic.group(cands, criteria) { cand ->
                ctx.throwIfCancelled()
                ctx.items(done, total, "Inhalt wird verglichen: ${cand.item.name}")
                val h = try {
                    DuplicateFinderLogic.sha256(FileInputStream(cand.item.path)) { ctx.throwIfCancelled() }
                } catch (e: IOException) {
                    null
                }
                done++
                h
            }.map { DupResultGroup(it) }
            JobOutcome(
                if (groups.isEmpty()) "Keine Duplikate gefunden (${files.size} Dateien geprüft)"
                else "${groups.size} Gruppen gefunden (${files.size} Dateien geprüft)",
                payload = DuplicateJobResult(groups, files.size),
            )
        }
    }

    /**
     * Ähnlichkeitssuche (Fotos, Videos, Musik) wie im Duplikatfinder. [mode] darf nicht EXACT sein (dafür [duplicates]).
     * Payload: [DuplicateJobResult].
     */
    fun similar(
        entries: List<FileItem>,
        recursive: Boolean,
        mode: DupMode,
        settings: DupSimilarSettings,
        metaOf: (String) -> FileMeta.Info = { FileMeta.info(it) },
    ): JobWork = { ctx ->
        if (mode == DupMode.EXACT) {
            JobOutcome.failed("Für exakte Duplikate die Duplikatsuche verwenden")
        } else withContext(Dispatchers.IO) {
            ctx.items(0, 0, "Dateien werden gesammelt …")
            val files = DupSimilarLogic.filterForMode(DuplicateFinderLogic.collect(entries, recursive), mode)
            val byPath = files.associateBy { it.path }
            val paths = files.map { it.path }
            val onProgress = { done: Int, total: Int -> ctx.items(done, total, "Dateien werden verglichen …") }
            val cancelled = { ctx.isCancelled || !isActive }
            val found: List<SimilarGroup> = when (mode) {
                DupMode.PHOTOS -> SimilarFinder.images(paths, settings.photoPercent, onProgress, cancelled)
                DupMode.VIDEOS -> SimilarFinder.videos(
                    paths,
                    if (settings.frameMode == DupFrameMode.FIXED) VideoMode.FIXED else VideoMode.MINUTES,
                    settings.subclip, settings.videoPercent, onProgress, cancelled,
                )
                DupMode.MUSIC -> SimilarFinder.audio(paths, settings.toleranceSec, onProgress, cancelled)
                DupMode.EXACT -> emptyList()
            }
            ctx.throwIfCancelled()
            currentCoroutineContext().ensureActive()
            val groups = found.map { sg ->
                val cands = sg.paths.map { path ->
                    val item = byPath[path] ?: File(path).let { FileItem(it.name, path, false, it.length(), it.lastModified()) }
                    val m = metaOf(path)
                    DupCandidate(item, m.durationMs, m.width, m.height)
                }
                DupResultGroup(cands, sg.percent, sg.offsetsSec)
            }
            JobOutcome(
                if (groups.isEmpty()) "Keine ähnlichen Dateien gefunden (${files.size} Dateien verglichen)"
                else "${groups.size} Gruppen gefunden (${files.size} Dateien verglichen)",
                payload = DuplicateJobResult(groups, files.size),
            )
        }
    }
}
