package app.orbitly

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Eine Gruppe ähnlicher Dateien. [percent] = niedrigster Paarwert in der Gruppe (bei sehr großen Gruppen der niedrigste
 * Wert der gefundenen Paare). [offsetsSec]: Pfad -> Sekunde im längsten Video der Gruppe, an der dieses (kürzere) Video
 * beginnt; nur im Ausschnitt-Modus gefüllt, nur für Videos mit bekanntem Versatz.
 */
data class SimilarGroup(val paths: List<String>, val percent: Int, val offsetsSec: Map<String, Int> = emptyMap())

enum class VideoMode { FIXED, MINUTES }

/** Art einer Datei nach Endung (für den Referenz-Vergleich). */
enum class SimilarKind {
    IMAGE, VIDEO, AUDIO;

    companion object {
        private val IMAGES = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif")
        private val VIDEOS = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts")
        private val AUDIOS = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "wma")

        /** null = unbekannte Endung. */
        fun of(path: String): SimilarKind? {
            val ext = path.substringAfterLast('.', "").lowercase()
            return when (ext) {
                in IMAGES -> IMAGE
                in VIDEOS -> VIDEO
                in AUDIOS -> AUDIO
                else -> null
            }
        }
    }
}

/** Union-Find und Gruppenbildung (ohne Android-Klassen). */
object SimilarGrouping {
    class Edge(val a: Int, val b: Int, val percent: Int)
    class Comp(val members: List<Int>, val percent: Int)

    /**
     * Zusammenhangskomponenten mit mindestens 2 Mitgliedern. Gruppenwert: mit [pairPercent] und höchstens [maxAllPairs]
     * Mitgliedern der niedrigste Wert über alle Paare (null-Paare zählen nicht), sonst der niedrigste Kantenwert.
     */
    fun components(n: Int, edges: List<Edge>, pairPercent: ((Int, Int) -> Int?)? = null, maxAllPairs: Int = 200): List<Comp> {
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != r) { val nx = parent[c]; parent[c] = r; c = nx }
            return r
        }
        for (e in edges) {
            val ra = find(e.a)
            val rb = find(e.b)
            if (ra != rb) parent[maxOf(ra, rb)] = minOf(ra, rb)
        }
        val members = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) members.getOrPut(find(i)) { ArrayList() } += i
        val edgeMin = HashMap<Int, Int>()
        for (e in edges) edgeMin.merge(find(e.a), e.percent) { x, y -> minOf(x, y) }
        val out = ArrayList<Comp>()
        for ((root, list) in members) {
            if (list.size < 2) continue
            var low = edgeMin[root] ?: 100
            if (pairPercent != null && list.size <= maxAllPairs) {
                var m = 100
                var any = false
                for (x in 0 until list.size) for (y in x + 1 until list.size) {
                    val p = pairPercent(list[x], list[y]) ?: continue
                    any = true
                    if (p < m) m = p
                }
                if (any) low = m
            }
            out += Comp(list, low)
        }
        return out
    }
}

/** Metadaten einer Musikdatei (null = unbekannt). */
class AudioMeta(val path: String, val title: String?, val artist: String?, val durationMs: Long?)

/** Musik-Vergleich nur über Metadaten, kein Klangvergleich (ohne Android-Klassen). */
object AudioMatch {
    /** Mindest-Namensähnlichkeit (Prozent) für die Regel "Dauer + ähnlicher Name". */
    const val NAME_MIN_PERCENT = 80

    /**
     * 0 = nicht ähnlich. 100 bei gleichem normalisiertem Titel und Künstler (beide nicht leer).
     * Sonst, wenn die Dauern höchstens [toleranceSec] auseinander liegen und der Dateiname ähnlich ist (mindestens
     * [NAME_MIN_PERCENT]): die Namensähnlichkeit.
     */
    fun pairPercent(a: AudioMeta, b: AudioMeta, toleranceSec: Int): Int {
        val ta = DuplicateFinderLogic.looseText(a.title.orEmpty())
        val tb = DuplicateFinderLogic.looseText(b.title.orEmpty())
        val aa = DuplicateFinderLogic.looseText(a.artist.orEmpty())
        val ab = DuplicateFinderLogic.looseText(b.artist.orEmpty())
        if (ta.isNotEmpty() && ta == tb && aa.isNotEmpty() && aa == ab) return 100
        val da = a.durationMs ?: return 0
        val db = b.durationMs ?: return 0
        if (kotlin.math.abs(da - db) > toleranceSec.coerceAtLeast(0) * 1000L) return 0
        val sim = DuplicateFinderLogic.nameSimilarity(File(a.path).name, File(b.path).name)
        return if (sim >= NAME_MIN_PERCENT) sim else 0
    }

    /**
     * Wert 0..100 gegen eine Referenz: Titel+Künstler gleich 100, nur Titel gleich 80, Dauer innerhalb 2 s und
     * ähnlicher Dateiname ([NAME_MIN_PERCENT]) 60, sonst 0. Titel und Künstler zählen nur, wenn nicht leer.
     */
    fun referenceScore(ref: AudioMeta, other: AudioMeta): Int {
        val t = DuplicateFinderLogic.looseText(ref.title.orEmpty())
        val sameTitle = t.isNotEmpty() && t == DuplicateFinderLogic.looseText(other.title.orEmpty())
        val ar = DuplicateFinderLogic.looseText(ref.artist.orEmpty())
        val sameArtist = ar.isNotEmpty() && ar == DuplicateFinderLogic.looseText(other.artist.orEmpty())
        if (sameTitle && sameArtist) return 100
        if (sameTitle) return 80
        val d1 = ref.durationMs ?: return 0
        val d2 = other.durationMs ?: return 0
        if (kotlin.math.abs(d1 - d2) > 2000L) return 0
        return if (DuplicateFinderLogic.nameSimilarity(File(ref.path).name, File(other.path).name) >= NAME_MIN_PERCENT) 60 else 0
    }

    /** Kandidatenpaare: gleicher Titel+Künstler-Schlüssel oder Dauer im Toleranzfenster (nach Dauer sortiert), dann geprüft. */
    fun edges(items: List<AudioMeta>, toleranceSec: Int, isCancelled: () -> Boolean = { false }): List<SimilarGrouping.Edge> {
        val seen = HashSet<Long>()
        val out = ArrayList<SimilarGrouping.Edge>()
        val n = items.size
        fun test(i: Int, j: Int) {
            val a = minOf(i, j)
            val b = maxOf(i, j)
            if (!seen.add(a.toLong() * n + b)) return
            val p = pairPercent(items[a], items[b], toleranceSec)
            if (p > 0) out += SimilarGrouping.Edge(a, b, p)
        }
        val byKey = HashMap<String, MutableList<Int>>()
        for ((i, m) in items.withIndex()) {
            val t = DuplicateFinderLogic.looseText(m.title.orEmpty())
            val ar = DuplicateFinderLogic.looseText(m.artist.orEmpty())
            if (t.isNotEmpty() && ar.isNotEmpty()) byKey.getOrPut("$t\u0000$ar") { ArrayList() } += i
        }
        for (list in byKey.values) for (x in 0 until list.size) for (y in x + 1 until list.size) test(list[x], list[y])
        val tolMs = toleranceSec.coerceAtLeast(0) * 1000L
        val byDur = items.indices.filter { items[it].durationMs != null }.sortedBy { items[it].durationMs }
        for (x in byDur.indices) {
            if (x % 64 == 0 && isCancelled()) return out
            var y = x + 1
            while (y < byDur.size && items[byDur[y]].durationMs!! - items[byDur[x]].durationMs!! <= tolMs) {
                test(byDur[x], byDur[y])
                y++
            }
        }
        return out
    }
}

/**
 * Ähnlichkeitssuche für Fotos, Videos und Musik. Löscht nie etwas.
 *
 * Alle Funktionen: [onProgress] wird beim Einlesen der Dateien aufgerufen (done von total, evtl. aus Hintergrund-Threads,
 * bei Fotos auch gleichzeitig aus mehreren). [isCancelled] wird regelmäßig geprüft; bei Abbruch kommt eine leere Liste.
 * Pfade werden einmalig betrachtet (Dubletten in [paths] entfallen). Nicht lesbare Dateien fallen still heraus.
 * Gruppen: größte zuerst, dann höherer Wert, dann Pfad.
 */
object SimilarFinder {
    private const val PHOTO_WORKERS = 3

    suspend fun images(
        paths: List<String>,
        minPercent: Int = 90,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): List<SimilarGroup> {
        val list = paths.distinct()
        val total = list.size
        val hashes = arrayOfNulls<Long>(total)
        val done = AtomicInteger()
        withContext(Dispatchers.IO) {
            val sem = Semaphore(PHOTO_WORKERS)
            coroutineScope {
                list.mapIndexed { i, p ->
                    async {
                        sem.withPermit {
                            if (!isCancelled()) hashes[i] = SimilarImages.hashOf(p)
                            onProgress(done.incrementAndGet(), total)
                        }
                    }
                }.awaitAll()
            }
        }
        if (isCancelled()) return emptyList()
        return withContext(Dispatchers.Default) {
            val idx = hashes.indices.filter { hashes[it] != null }
            val hs = LongArray(idx.size) { hashes[idx[it]]!! }
            val pairs = ImageHash.similarPairs(hs, ImageHash.maxDistance(minPercent), isCancelled)
            if (isCancelled()) return@withContext emptyList()
            val edges = pairs.map { SimilarGrouping.Edge(it.a, it.b, ImageHash.percentOf(it.distance)) }
            val comps = SimilarGrouping.components(hs.size, edges, { a, b -> ImageHash.percentOf(ImageHash.hamming(hs[a], hs[b])) })
            toGroups(comps, idx.map { list[it] })
        }
    }

    /**
     * Videos. Ohne [subclip]: Bild für Bild an derselben Stelle (Modus [mode]). Mit [subclip]: Bilder alle 60 s
     * (unabhängig von [mode], sonst wäre ein Versatz nicht definiert), das kürzere Video wird über das längere geschoben;
     * der Versatz ist ein Vielfaches von 60 s. Eine Ausschnitt-Fundstelle zwischen zwei 60-s-Rasterpunkten wird nicht erkannt.
     */
    suspend fun videos(
        paths: List<String>,
        mode: VideoMode = VideoMode.FIXED,
        subclip: Boolean = false,
        minPercent: Int = 70,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): List<SimilarGroup> {
        val list = paths.distinct()
        val total = list.size
        val minutes = subclip || mode == VideoMode.MINUTES
        val frames = ArrayList<SimilarVideos.Frames>()
        val framePaths = ArrayList<String>()
        withContext(Dispatchers.IO) {
            for ((i, p) in list.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (isCancelled()) break
                SimilarVideos.framesOf(p, minutes, isCancelled)?.let { frames += it; framePaths += p }
                onProgress(i + 1, total)
            }
        }
        if (isCancelled()) return emptyList()
        return withContext(Dispatchers.Default) {
            val n = frames.size
            class Rec(val shorter: Int, val sec: Int)
            val recs = HashMap<Long, Rec>()
            val edges = ArrayList<SimilarGrouping.Edge>()
            fun pair(i: Int, j: Int): Int? {
                val a = frames[i].hashes
                val b = frames[j].hashes
                if (!subclip) return VideoHash.aligned(a, b)
                val s = VideoHash.slide(a, b) ?: return null
                val shorter = when {
                    a.size != b.size -> if (a.size < b.size) i else j
                    frames[i].durationSec != frames[j].durationSec -> if (frames[i].durationSec < frames[j].durationSec) i else j
                    else -> i
                }
                recs[i.toLong() * n + j] = Rec(shorter, s.offsetIndex * VideoHash.MINUTE_STEP_SEC)
                return s.percent
            }
            for (i in 0 until n) {
                currentCoroutineContext().ensureActive()
                if (isCancelled()) return@withContext emptyList()
                for (j in i + 1 until n) {
                    val p = pair(i, j) ?: continue
                    if (p >= minPercent) edges += SimilarGrouping.Edge(i, j, p)
                }
            }
            val comps = SimilarGrouping.components(n, edges, { a, b -> pair(minOf(a, b), maxOf(a, b)) })
            val groups = toGroups(comps, framePaths)
            if (!subclip) return@withContext groups
            val byPath = comps.associateBy { c -> c.members.map { framePaths[it] }.sorted() }
            groups.map { g ->
                val comp = byPath[g.paths] ?: return@map g
                val ref = comp.members.maxWithOrNull(
                    compareBy<Int>({ frames[it].hashes.size }, { frames[it].durationSec }).thenByDescending { framePaths[it] },
                ) ?: return@map g
                val offs = LinkedHashMap<String, Int>()
                for (m in comp.members) {
                    if (m == ref) continue
                    val rec = recs[minOf(m, ref).toLong() * n + maxOf(m, ref)] ?: continue
                    if (rec.shorter == m) offs[framePaths[m]] = rec.sec
                }
                g.copy(offsetsSec = offs)
            }
        }
    }

    /** Musik nur über Metadaten (Titel, Künstler, Dauer; siehe [AudioMatch]). Kein Klangvergleich. */
    suspend fun audio(
        paths: List<String>,
        durationToleranceSec: Int = 2,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): List<SimilarGroup> {
        val list = paths.distinct()
        val total = list.size
        val metas = ArrayList<AudioMeta>()
        withContext(Dispatchers.IO) {
            for ((i, p) in list.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (isCancelled()) break
                readMeta(p)?.let { metas += it }
                onProgress(i + 1, total)
            }
        }
        if (isCancelled()) return emptyList()
        return withContext(Dispatchers.Default) {
            val edges = AudioMatch.edges(metas, durationToleranceSec, isCancelled)
            if (isCancelled()) return@withContext emptyList()
            toGroups(SimilarGrouping.components(metas.size, edges), metas.map { it.path })
        }
    }

    /**
     * Ähnlichkeitswert 0..100 jedes Pfads zur Referenzdatei. Art nach Endung der [reference]:
     * Bild = dHash-Prozent; Video = bester Treffer-Anteil der 5 festen Bilder (Modus FIXED, Schieben wie bei [videos]);
     * Musik = Metadaten-Wert (100 Titel+Künstler, 80 Titel, 60 Dauer +-2 s und ähnlicher Name).
     * Pfade anderer Art, nicht lesbare Dateien und eine unbekannte Referenzart bekommen 0. Jeder Pfad ist im Ergebnis enthalten.
     * Bei Abbruch kommt eine leere Map. Nutzt dieselben Hash-Caches wie die Gruppensuche.
     */
    suspend fun scoreAgainst(
        reference: String,
        paths: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): Map<String, Int> = withContext(Dispatchers.IO) {
        val kind = SimilarKind.of(reference)
        val list = paths.distinct()
        val total = list.size
        val out = LinkedHashMap<String, Int>()
        val refImage = if (kind == SimilarKind.IMAGE) SimilarImages.hashOf(reference) else null
        val refFrames = if (kind == SimilarKind.VIDEO) SimilarVideos.framesOf(reference, false, isCancelled) else null
        val refMeta = if (kind == SimilarKind.AUDIO) readMeta(reference) else null
        for ((i, p) in list.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (isCancelled()) return@withContext emptyMap()
            out[p] = if (kind == null || SimilarKind.of(p) != kind) 0 else when (kind) {
                SimilarKind.IMAGE -> {
                    val h = SimilarImages.hashOf(p)
                    if (refImage == null || h == null) 0 else ImageHash.percentOf(ImageHash.hamming(refImage, h))
                }
                SimilarKind.VIDEO -> {
                    val f = SimilarVideos.framesOf(p, false, isCancelled)
                    if (refFrames == null || f == null) 0 else VideoHash.slide(refFrames.hashes, f.hashes)?.percent ?: 0
                }
                SimilarKind.AUDIO -> {
                    val m = readMeta(p)
                    if (refMeta == null || m == null) 0 else AudioMatch.referenceScore(refMeta, m)
                }
            }
            onProgress(i + 1, total)
        }
        out
    }

    private fun readMeta(path: String): AudioMeta? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(path)
            AudioMeta(
                path,
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun toGroups(comps: List<SimilarGrouping.Comp>, paths: List<String>): List<SimilarGroup> =
        comps.map { c -> SimilarGroup(c.members.map { paths[it] }.sorted(), c.percent) }
            .sortedWith(compareBy<SimilarGroup> { -it.paths.size }.thenBy { -it.percent }.thenBy { it.paths.first() })
}
