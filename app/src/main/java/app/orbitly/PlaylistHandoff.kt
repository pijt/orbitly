package app.orbitly

/**
 * Prozessinterne Übergabe einer langen Playlist an den Videoplayer. Der Intent trägt nur ein kleines Token;
 * so bleibt er weit unter dem Binder-Limit (ein Intent mit Hunderten Uris in EXTRA_URIS und ClipData kann
 * beim Start der Activity verloren gehen). Reine Logik, keine Android-Abhängigkeit (Uris als Text).
 */
object PlaylistHandoff {
    /** Bis zu dieser Anzahl bleiben die Uris wie bisher direkt im Intent (EXTRA_URIS). */
    const val MAX_INLINE = 50

    /** Wie viele Übergaben gleichzeitig gemerkt werden (die ältesten fallen heraus). */
    const val MAX_ENTRIES = 4

    const val EXTRA_TOKEN = "app.orbitly.player.TOKEN"

    data class Entry(val uris: List<String>, val index: Int)

    private val entries = LinkedHashMap<String, Entry>()
    private var counter = 0L

    /** true = zu viele Uris für den Intent, Übergabe per Token. */
    fun needsHandoff(count: Int): Boolean = count > MAX_INLINE

    /** Merkt die Liste und gibt das Token für den Intent zurück. */
    @Synchronized
    fun put(uris: List<String>, index: Int): String {
        val token = "h" + (++counter)
        entries[token] = Entry(uris.toList(), index)
        while (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
        return token
    }

    /** Liefert die gemerkte Liste (bleibt gespeichert, damit ein erneutes Lesen, z. B. nach einer Neuerstellung, klappt). */
    @Synchronized
    fun get(token: String?): Entry? = if (token == null) null else entries[token]

    @Synchronized
    fun clear() { entries.clear() }
}
