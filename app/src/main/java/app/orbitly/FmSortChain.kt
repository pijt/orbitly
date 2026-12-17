package app.orbitly

/** Ein Glied der mehrstufigen Sortierung: Schlüssel mit eigener Richtung. */
data class FmCrit(val key: FmSortKey, val ascending: Boolean = true)

/** Mehrstufige Sortierung (Priorität 1, 2, 3 …). Reine Logik, per Unit-Test geprüft. */
object FmSortChain {
    /** Eine Kette gilt erst ab zwei Gliedern; sonst die einfache Sortierung. */
    fun isActive(chain: List<FmCrit>): Boolean = chain.size >= 2

    /** "KEY:A,KEY:D" (A = aufsteigend, D = absteigend). */
    fun serialize(chain: List<FmCrit>): String = chain.joinToString(",") { it.key.name + ":" + if (it.ascending) "A" else "D" }

    /** Liest [text]; unbekannte oder doppelte Schlüssel und Fehlformate entfallen. */
    fun parse(text: String?): List<FmCrit> {
        if (text.isNullOrBlank()) return emptyList()
        val out = ArrayList<FmCrit>()
        for (part in text.split(',')) {
            val bits = part.trim().split(':')
            if (bits.size != 2) continue
            val key = runCatching { FmSortKey.valueOf(bits[0]) }.getOrNull() ?: continue
            val asc = when (bits[1]) { "A" -> true; "D" -> false; else -> continue }
            if (out.none { it.key == key }) out.add(FmCrit(key, asc))
        }
        return out
    }

    /** Noch nicht benutzte Schlüssel (in Enum-Reihenfolge). */
    fun available(chain: List<FmCrit>): List<FmSortKey> = FmSortKey.values().filter { k -> chain.none { it.key == k } }

    /** Hängt [key] an; schon vorhandene Schlüssel werden nicht doppelt aufgenommen. */
    fun add(chain: List<FmCrit>, key: FmSortKey, ascending: Boolean = true): List<FmCrit> =
        if (chain.any { it.key == key }) chain else chain + FmCrit(key, ascending)

    fun remove(chain: List<FmCrit>, index: Int): List<FmCrit> =
        if (index in chain.indices) chain.filterIndexed { i, _ -> i != index } else chain

    /** Verschiebt das Glied an [index] um [delta] Plätze (-1 = höhere Priorität); am Rand unverändert. */
    fun move(chain: List<FmCrit>, index: Int, delta: Int): List<FmCrit> {
        val to = index + delta
        if (index !in chain.indices || to !in chain.indices) return chain
        val m = chain.toMutableList()
        m.add(to, m.removeAt(index))
        return m
    }

    fun toggle(chain: List<FmCrit>, index: Int): List<FmCrit> =
        chain.mapIndexed { i, c -> if (i == index) c.copy(ascending = !c.ascending) else c }

    /** "Größe ↓ › Dauer ↑ › Seitenverhältnis ↑". */
    fun label(chain: List<FmCrit>): String = chain.joinToString(" › ") { it.key.label + " " + if (it.ascending) "↑" else "↓" }

    /** Alle Schlüssel der Kette (für das Laden der Metadaten). */
    fun keys(chain: List<FmCrit>): List<FmSortKey> = chain.map { it.key }

    private fun <T : Comparable<T>> nl(asc: Boolean, f: (FileItem) -> T?): Comparator<FileItem> = Comparator { a, b ->
        val x = f(a)
        val y = f(b)
        when {
            x == null && y == null -> 0
            x == null -> 1
            y == null -> -1
            asc -> x.compareTo(y)
            else -> y.compareTo(x)
        }
    }

    private fun comparator(c: FmCrit, d: FmSortData): Comparator<FileItem> {
        val asc = c.ascending
        fun dur(f: FileItem) = d.meta(f.path)?.durationMs
        fun pix(f: FileItem) = d.meta(f.path)?.let { m -> if (m.width != null && m.height != null) FmLogic.pixels(m.width, m.height) else null }
        return when (c.key) {
            FmSortKey.NAME -> nl(asc) { it.name.lowercase() }
            FmSortKey.DATE -> nl(asc) { it.modified }
            FmSortKey.SIZE -> nl(asc) { it.size }
            FmSortKey.TYPE -> nl(asc) { FmLogic.typeRank(it.name) }.thenComparing(nl(asc) { FmLogic.extension(it.name) })
            FmSortKey.EXTENSION -> nl(asc) { FmLogic.extension(it.name) }
            FmSortKey.DURATION -> nl(asc) { dur(it) }
            FmSortKey.RESOLUTION -> nl(asc) { pix(it) }
            FmSortKey.ASPECT -> nl(asc) { f -> d.meta(f.path)?.let { m -> if (m.width != null && m.height != null) FmLogic.aspect(m.width, m.height) else null } }
            FmSortKey.BITRATE -> nl(asc) { d.meta(it.path)?.bitrate?.toLong() }
            FmSortKey.SIMILARITY -> nl(asc) { d.scores[it.path] }
            FmSortKey.NAME_SIMILAR -> nl(asc) { FmSortExt.nameKey(it.name).takeIf { k -> k.isNotEmpty() } }
            FmSortKey.CHECKSUM -> nl(asc) { d.checksums[it.path] }
            FmSortKey.DUP_NEIGHBOR -> nl(asc) { it.size }.thenComparing(nl(asc) { dur(it) }).thenComparing(nl(asc) { pix(it) })
        }
    }

    /** Vergleicher der Kette: Glied 1, bei Gleichstand 2, 3 …, am Ende nach Name. Werte fehlen = hinter denen mit Wert. */
    fun comparator(chain: List<FmCrit>, data: FmSortData): Comparator<FileItem> {
        var cmp: Comparator<FileItem> = Comparator { _, _ -> 0 }
        for (c in chain) cmp = cmp.thenComparing(comparator(c, data))
        return cmp.thenComparing(compareBy<FileItem> { it.name.lowercase() }.thenBy { it.name })
    }

    /** Ordner zuerst (nach Name), dann die Dateien nach der Kette. */
    fun sort(items: List<FileItem>, chain: List<FmCrit>, data: FmSortData): List<FileItem> {
        val byName = compareBy<FileItem> { it.name.lowercase() }.thenBy { it.name }
        return items.filter { it.isDir }.sortedWith(byName) + items.filter { !it.isDir }.sortedWith(comparator(chain, data))
    }
}
