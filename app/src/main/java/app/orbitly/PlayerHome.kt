package app.orbitly

import android.content.Context

/** Ein zuletzt gespielter Eintrag der Player-Startansicht. */
data class RecentItem(val uri: String, val title: String, val isVideo: Boolean, val durationMs: Long = 0L)

/** Startverhalten des Players beim Öffnen über den Launcher-Eintrag. */
enum class StartMode(val key: String, val label: String, val hint: String) {
    HOME("home", "Startansicht zeigen", "Zeigt Fortsetzen, Zuletzt gespielt und Schnellzugriffe."),
    LIBRARY("library", "Direkt Medienbibliothek", "Öffnet beim Start die Medienbibliothek."),
    LAST("last", "Zuletzt gespieltes Video fortsetzen", "Spielt beim Start das letzte Video an der gemerkten Position weiter."),
    OPEN_FILE("open", "Direkt Datei öffnen", "Öffnet beim Start die Dateiauswahl.");

    companion object {
        fun parse(key: String?): StartMode = entries.firstOrNull { it.key == key } ?: HOME
    }
}

/** Einhandbedienung der Steuerleiste: Seite der Hand, deren Daumen die Leiste erreichen soll. */
enum class HandSide(val key: String, val label: String) {
    OFF("off", "Aus"),
    RIGHT("right", "Rechte Hand"),
    LEFT("left", "Linke Hand");

    /** Mit Einhandbedienung sind die Knöpfe größer und das Menü liegt in der unteren Leiste. */
    val oneHand: Boolean get() = this != OFF

    companion object {
        fun parse(key: String?): HandSide = entries.firstOrNull { it.key == key } ?: OFF
    }
}

/** Was beim Start passieren soll (Ergebnis von [PlayerHomeLogic.startTarget]). */
sealed class StartTarget {
    object ShowHome : StartTarget()
    object Library : StartTarget()
    object OpenFile : StartTarget()
    data class Resume(val item: RecentItem) : StartTarget()
}

/** Reine Logik der Player-Startansicht (ohne Android-Typen, testbar). */
object PlayerHomeLogic {
    const val MAX_RECENT = 30

    /** MIME-Filter für „Datei öffnen“. */
    val OPEN_MIME_TYPES: Array<String> = arrayOf("video/*", "audio/*")

    /** Einträge der Startansicht in Reihenfolge. */
    enum class Entry(val label: String) {
        OPEN_FILE("Datei öffnen"),
        LIBRARY("Medienbibliothek"),
        BROWSE("Ordner durchsuchen"),
        FOLDER_FILTER("Ordner und Versteckte"),
    }

    const val CONTINUE_LABEL = "Weiterschauen"
    const val QUICK_LABEL = "Speicher durchsuchen"
    const val RECENT_LABEL = "Zuletzt gespielt"
    const val RECENT_EMPTY = "Noch nichts abgespielt."

    /** Nur Videos (die Startansicht ist für Video; Audio hat eine eigene Startansicht). */
    fun videosOnly(list: List<RecentItem>): List<RecentItem> = list.filter { it.isVideo }

    /** Das Video für „Fortsetzen“: das zuletzt gespielte. */
    fun continueItem(recents: List<RecentItem>): RecentItem? = videosOnly(recents).firstOrNull()

    /** Gemerkte Position in ms (0 = von vorn); [positions] ist der Positionsspeicher je Uri. */
    fun resumePoint(item: RecentItem, positions: Map<String, Long>): Long =
        ResumeRule.resumeAt(positions[item.uri] ?: 0L, item.durationMs)

    /** Anteil 0..1 für den Fortschrittsbalken; null ohne bekannte Dauer oder ohne Position. */
    fun progressFraction(positionMs: Long, durationMs: Long): Float? =
        if (positionMs <= 0L || durationMs <= 0L) null else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    /** Kurztext zur Position, z. B. „Weiter bei 12:34 von 1:30:00“. */
    fun resumeLabel(positionMs: Long, durationMs: Long): String = when {
        positionMs <= 0L -> "Von vorn"
        durationMs > 0L -> "Weiter bei " + formatPlayerTime(positionMs) + " von " + formatPlayerTime(durationMs)
        else -> "Weiter bei " + formatPlayerTime(positionMs)
    }

    /** Ein Satz für TalkBack je Eintrag in „Zuletzt gespielt“. */
    fun rowDescription(item: RecentItem, positionMs: Long): String =
        item.title + ", " + (if (item.isVideo) "Video" else "Audio") + ", " + resumeLabel(positionMs, item.durationMs)

    /** Vorschaubild gibt es nur für Uris, die der Retriever lokal lesen kann. */
    fun canPreview(uri: String): Boolean = uri.startsWith("content://") || uri.startsWith("file://")

    /** Ziel beim Start; „zuletzt“ ohne Video fällt auf die Startansicht zurück. */
    fun startTarget(mode: StartMode, recents: List<RecentItem>): StartTarget = when (mode) {
        StartMode.HOME -> StartTarget.ShowHome
        StartMode.LIBRARY -> StartTarget.Library
        StartMode.OPEN_FILE -> StartTarget.OpenFile
        StartMode.LAST -> continueItem(recents)?.let { last -> StartTarget.Resume(last) } ?: StartTarget.ShowHome
    }

    /** true = Leiste beim Öffnen ans rechte Ende scrollen (Daumen der rechten Hand). */
    fun scrollToEnd(side: HandSide): Boolean = side == HandSide.RIGHT

    /** Mindestgröße der Knöpfe in dp: 48, mit Einhandbedienung 56. */
    fun buttonMinDp(side: HandSide): Int = if (side.oneHand) 56 else 48

    /** Setzt [item] an den Anfang (ohne Duplikat nach Uri, begrenzt auf [max]). */
    fun push(list: List<RecentItem>, item: RecentItem, max: Int = MAX_RECENT): List<RecentItem> =
        (listOf(item) + list.filter { it.uri != item.uri }).take(max)

    /** Titel aus der Uri, wenn kein Anzeigename vorliegt: letzter Pfadteil (dekodiert), bei Streams ohne Pfad der Host. */
    fun titleFromUri(uri: String): String {
        val noQuery = uri.substringBefore('#').substringBefore('?')
        val last = noQuery.trimEnd('/').substringAfterLast('/')
        val decoded = runCatching { java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last)
        val name = decoded.substringAfterLast('/')
        val isAuthorityOnly = noQuery.substringAfter("://", "").let { it.isNotEmpty() && '/' !in it.trimEnd('/') }
        return when {
            isAuthorityOnly -> noQuery.substringAfter("://").trimEnd('/')
            name.isNotBlank() -> name
            else -> uri
        }
    }

    /** Anzeigename, sonst Titel aus der Uri. */
    fun displayTitle(name: String?, uri: String): String = name?.takeIf { it.isNotBlank() } ?: titleFromUri(uri)

    /** Video oder Audio? Audio nur, wenn MIME bzw. Endung es sagen; sonst Video. */
    fun isVideo(mime: String?, name: String): Boolean = OpenType.classify(mime, name) != OpenType.Kind.AUDIO

    /** Ist die Datei Video oder Audio (für „Datei öffnen“)? */
    fun isPlayable(mime: String?, name: String): Boolean =
        OpenType.classify(mime, name).let { it == OpenType.Kind.VIDEO || it == OpenType.Kind.AUDIO }

    // Speicherformat: ein Eintrag je Zeile, Felder durch Tab; \, Tab und Zeilenumbruch maskiert.
    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun unesc(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) { 't' -> sb.append('\t'); 'n' -> sb.append('\n'); else -> sb.append(s[i + 1]) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    fun encode(list: List<RecentItem>): String =
        list.joinToString("\n") { item ->
            esc(item.uri) + "\t" + esc(item.title) + "\t" + (if (item.isVideo) "V" else "A") +
                (if (item.durationMs > 0L) "\t" + item.durationMs else "")
        }

    /** Liest das Speicherformat; defekte Zeilen entfallen. */
    fun decode(s: String?): List<RecentItem> =
        s.orEmpty().split('\n').mapNotNull { line ->
            val p = line.split('\t')
            if ((p.size != 3 && p.size != 4) || p[0].isEmpty()) null
            else RecentItem(unesc(p[0]), unesc(p[1]), p[2] == "V", p.getOrNull(3)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L)
        }.take(MAX_RECENT)
}

/** Merkt die zuletzt gespielten Medien der Startansicht (SharedPreferences `playerhome`). */
class PlayerRecents(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("playerhome", Context.MODE_PRIVATE)

    private val recentKey: String = PrivateMode.scopedKey("recent")

    private val appContext: Context = context.applicationContext

    /** Im Normalbetrieb ohne Einträge, die zu einer Sichtbarkeitsregel gehören. */
    fun load(): List<RecentItem> = PlayerHomeLogic.decode(p.getString(recentKey, null))
        .filterNot { item -> HideRules.isHiddenUri(appContext, item.uri, item.title) }

    fun record(item: RecentItem) {
        // Bekannte Dauer eines schon gemerkten Eintrags nicht durch 0 überschreiben.
        val known = load().firstOrNull { old -> old.uri == item.uri }?.durationMs ?: 0L
        val merged = if (item.durationMs > 0L) item else item.copy(durationMs = known)
        p.edit().putString(recentKey, PlayerHomeLogic.encode(PlayerHomeLogic.push(load(), merged))).apply()
    }

    /** Merkt die Dauer eines Eintrags (für Fortschrittsbalken); unbekannte Uris bleiben unberührt. */
    fun setDuration(uri: String, durationMs: Long) {
        if (durationMs <= 0L) return
        val cur = load()
        if (cur.none { item -> item.uri == uri && item.durationMs != durationMs }) return
        val next = cur.map { item -> if (item.uri == uri) item.copy(durationMs = durationMs) else item }
        p.edit().putString(recentKey, PlayerHomeLogic.encode(next)).apply()
    }
}

/** Optionen der Startansicht und der Einhandbedienung (SharedPreferences `playerhome`, andere Schlüssel als „recent“). */
class PlayerHomePrefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("playerhome", Context.MODE_PRIVATE)

    var startMode: StartMode
        get() = StartMode.parse(p.getString("start_mode", null))
        set(value) { p.edit().putString("start_mode", value.key).apply() }

    var handSide: HandSide
        get() = HandSide.parse(p.getString("hand_side", null))
        set(value) { p.edit().putString("hand_side", value.key).apply() }
}
