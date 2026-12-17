package app.orbitly

import java.util.Locale

/** Sortierschlüssel der Wiedergabeliste im Dateimanager. */
enum class PlaylistKey(val label: String) {
    NAME("Name"),
    DATE("Datum"),
    SIZE("Größe"),
    DURATION("Dauer"),
    RESOLUTION("Auflösung"),
    ASPECT("Seitenverhältnis"),
    TYPE("Typ"),
}

/** Ein Eintrag der Wiedergabeliste mit den Werten aus [FileMeta] (null = unbekannt). */
data class PlaylistRow(val item: FileItem, val durationMs: Long?, val width: Int?, val height: Int?) {
    val pixels: Long? get() = if (width != null && height != null) FmLogic.pixels(width, height) else null
    val aspect: Long? get() = if (width != null && height != null) FmLogic.aspect(width, height) else null
    val type: String get() = FmLogic.extension(item.name)
}

/** Reine Logik der Wiedergabeliste (Sortieren, Umordnen, Entfernen). Fasst nie Dateien auf der Platte an. */
object MediaPlaylistLogic {
    /** Sortiert stabil nach [key]; unbekannte Werte stehen immer am Ende, Gleichstand nach Name. */
    fun sort(rows: List<PlaylistRow>, key: PlaylistKey, ascending: Boolean): List<PlaylistRow> {
        val byName = compareBy<PlaylistRow> { it.item.name.lowercase() }.thenBy { it.item.name }
        fun <T : Comparable<T>> by(sel: (PlaylistRow) -> T?): List<PlaylistRow> {
            val (known, unknown) = rows.partition { sel(it) != null }
            val cmp = compareBy<PlaylistRow> { sel(it) }
            val sorted = known.sortedWith((if (ascending) cmp else cmp.reversed()).then(byName))
            return sorted + unknown.sortedWith(byName)
        }
        return when (key) {
            PlaylistKey.NAME -> rows.sortedWith(if (ascending) byName else byName.reversed())
            PlaylistKey.DATE -> by { it.item.modified }
            PlaylistKey.SIZE -> by { it.item.size }
            PlaylistKey.DURATION -> by { it.durationMs }
            PlaylistKey.RESOLUTION -> by { it.pixels }
            PlaylistKey.ASPECT -> by { it.aspect }
            PlaylistKey.TYPE -> by { it.type }
        }
    }

    /** Verschiebt den Eintrag an [index] um [delta] Plätze (negativ = nach oben); außerhalb der Liste bleibt alles unverändert. */
    fun <T> move(list: List<T>, index: Int, delta: Int): List<T> {
        val to = index + delta
        if (index !in list.indices || to !in list.indices || delta == 0) return list
        val m = list.toMutableList()
        val x = m.removeAt(index)
        m.add(to, x)
        return m
    }

    /** Entfernt den Eintrag an [index] aus der Liste (nur aus der Liste). */
    fun <T> remove(list: List<T>, index: Int): List<T> =
        if (index in list.indices) list.filterIndexed { i, _ -> i != index } else list

    /** Seitenverhältnis als Text: gekürzt ("16:9"), bei großen Zahlen dezimal ("2.39:1"); null ohne Maße. */
    fun aspectText(width: Int?, height: Int?): String? {
        if (width == null || height == null || width <= 0 || height <= 0) return null
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val g = gcd(width, height)
        val w = width / g
        val h = height / g
        return if (w <= 32 && h <= 32) "$w:$h" else String.format(Locale.ROOT, "%.2f:1", width.toDouble() / height)
    }
}
