package app.orbitly

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class ClipEntry(val id: Long, val text: String, val created: Long, val pinned: Boolean = false)

/** Zeitraum- bzw. Typfilter im Verlauf. */
enum class ClipFilterMode(val label: String) {
    ALL("Alle"), PINNED("Angeheftet"), TODAY("Heute"), WEEK("7 Tage"),
}

/** Reine Such- und Filterregeln des Verlaufs (ohne Android-Abhängigkeit, testbar). */
object ClipboardSearch {
    /** Suchbegriffe: durch Leerraum getrennt, kleingeschrieben. Alle müssen im Text vorkommen (UND). */
    fun terms(query: String): List<String> =
        query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.lowercase(java.util.Locale.ROOT) }

    /** Groß-/Kleinschreibung egal (auch bei Umlauten). Ohne Begriffe passt alles. */
    fun matches(text: String, terms: List<String>): Boolean {
        if (terms.isEmpty()) return true
        val t = text.lowercase(java.util.Locale.ROOT)
        return terms.all { it in t }
    }

    /** Frühester erlaubter Zeitpunkt für den Modus, oder null (kein Zeitfilter). */
    fun since(mode: ClipFilterMode, now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long? = when (mode) {
        ClipFilterMode.TODAY -> java.util.Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        ClipFilterMode.WEEK -> now - 7 * 86_400_000L
        else -> null
    }
}

/** Reine Regeln für Aufbewahrung, Ausnahme-Apps und sensible Einträge (ohne Android-Abhängigkeit außer Bundle). */
object ClipboardPolicy {
    /** Roher Schlüssel von ClipDescription.EXTRA_IS_SENSITIVE (Android 13). Ältere Systeme kennen die Konstante nicht, Apps setzen den Schlüssel teils trotzdem. */
    const val KEY_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    fun isSensitive(extras: android.os.PersistableBundle?): Boolean =
        extras?.getBoolean(KEY_IS_SENSITIVE, false) ?: false

    /** Ältere Einträge als dieser Zeitpunkt werden entfernt. null = Aufbewahrung aus (days <= 0). */
    fun cutoff(now: Long, days: Int): Long? = if (days <= 0) null else now - days * 86_400_000L

    /** Paketnamen, getrennt durch Zeilenumbruch, Komma oder Leerzeichen. */
    fun parsePackages(raw: String): Set<String> =
        raw.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun isExempt(pkg: String?, exempt: Set<String>): Boolean = pkg != null && pkg in exempt
}

/**
 * Dauerhafter Verlauf der Zwischenablage. Einträge werden nur gelöscht, wenn der Nutzer es will
 * (einzeln, „Alles löschen“) oder die Aufbewahrung in Tagen eingeschaltet ist (Standard: aus).
 * Angeheftete Einträge bleiben immer. Gleicher Text steht nur einmal im Verlauf
 * und rutscht beim erneuten Kopieren nach oben.
 */
object ClipboardStore {

    /** Wird bei jeder Änderung erhöht, damit Oberflächen neu laden. */
    var version by mutableIntStateOf(0)
        private set

    /** Letzte Meldung des Watchers, damit sichtbar ist, ob das Lesen klappt. */
    var status by mutableStateOf("Noch nichts erkannt")
        private set

    fun report(text: String) {
        status = text
    }

    private var helper: Helper? = null
    private var appContext: Context? = null
    private val writer by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "clip-store").apply { isDaemon = true } } }

    fun init(context: Context) {
        if (helper == null) {
            appContext = context.applicationContext
            helper = Helper(context.applicationContext)
        }
        HideRules.init(context)
    }

    /** Vergessen: löscht alle Einträge (auch angeheftete), die zu einer Sichtbarkeitsregel gehören. Gibt die Anzahl zurück. */
    fun purgeHidden(): Int {
        val db = helper?.writableDatabase ?: return 0
        val ids = db.query("clips", arrayOf("id", "text"), null, null, null, null, null).use { c ->
            buildList { while (c.moveToNext()) if (HideRules.matchesClipRaw(c.getString(1).orEmpty())) add(c.getLong(0)) }
        }
        for (id in ids) db.delete("clips", "id = ?", arrayOf(id.toString()))
        if (ids.isNotEmpty()) version++
        return ids.size
    }

    /** Speichert im Hintergrund-Thread (für Aufrufe vom Hauptthread). */
    fun addAsync(text: String) {
        writer.execute { runCatching { add(text) } }
    }

    /** Läuft synchron und darf auf jedem Thread laufen; vom Hauptthread besser [addAsync] nehmen. */
    fun add(text: String) {
        val db = helper?.writableDatabase ?: return
        db.beginTransaction()
        try {
            var wasPinned = false
            db.query("clips", arrayOf("pinned"), "text = ?", arrayOf(text), null, null, null).use {
                while (it.moveToNext()) if (it.getInt(0) != 0) wasPinned = true
            }
            db.delete("clips", "text = ?", arrayOf(text))
            val values = ContentValues().apply {
                put("text", text)
                put("created", System.currentTimeMillis())
                put("pinned", if (wasPinned) 1 else 0)
            }
            db.insert("clips", null, values)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        purgeExpired()
        version++
    }

    /** Entfernt nicht angeheftete Einträge, die älter als die eingestellte Aufbewahrung sind. */
    fun purgeExpired() {
        val ctx = appContext ?: return
        val db = helper?.writableDatabase ?: return
        val cut = ClipboardPolicy.cutoff(System.currentTimeMillis(), ClipboardWatcher.retentionDays(ctx)) ?: return
        if (db.delete("clips", "created < ? AND pinned = 0", arrayOf(cut.toString())) > 0) version++
    }

    /** „Alles löschen“: entfernt alle Einträge außer den angehefteten. Gibt die Zahl der gelöschten zurück. */
    fun clearAll(): Int {
        val db = helper?.writableDatabase ?: return 0
        val n = db.delete("clips", "pinned = 0", null)
        version++
        return n
    }

    fun setPinned(id: Long, pinned: Boolean) {
        val db = helper?.writableDatabase ?: return
        db.update("clips", ContentValues().apply { put("pinned", if (pinned) 1 else 0) }, "id = ?", arrayOf(id.toString()))
        version++
    }

    /** Löscht einen Eintrag und gibt ihn zurück, damit [restore] ihn wiederherstellen kann (null, wenn es ihn nicht gibt). */
    fun delete(id: Long): ClipEntry? {
        val db = helper?.writableDatabase ?: return null
        val key = arrayOf(id.toString())
        val old = db.query("clips", arrayOf("text", "created", "pinned"), "id = ?", key, null, null, null).use {
            if (it.moveToFirst()) ClipEntry(id = id, text = it.getString(0), created = it.getLong(1), pinned = it.getInt(2) != 0) else null
        }
        db.delete("clips", "id = ?", key)
        version++
        return old
    }

    /**
     * Holt einen gerade gelöschten Eintrag zurück: gleiche Stelle, gleiche Anheftung. Wurde derselbe Text inzwischen neu kopiert,
     * bleibt der neue Eintrag (jeder Text steht nur einmal im Verlauf) und übernimmt die Anheftung.
     */
    fun restore(entry: ClipEntry) {
        val db = helper?.writableDatabase ?: return
        db.beginTransaction()
        try {
            val again = db.query("clips", arrayOf("id"), "text = ?", arrayOf(entry.text), null, null, null).use { it.moveToFirst() }
            if (!again) {
                val values = ContentValues().apply {
                    put("id", entry.id)
                    put("text", entry.text)
                    put("created", entry.created)
                    put("pinned", if (entry.pinned) 1 else 0)
                }
                db.insertOrThrow("clips", null, values)
            } else if (entry.pinned) {
                db.update("clips", ContentValues().apply { put("pinned", 1) }, "text = ?", arrayOf(entry.text))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        version++
    }

    /** Neueste zuerst. Mit [filter] nur Einträge, die den Text enthalten. */
    fun query(filter: String, limit: Int): List<ClipEntry> = query(filter, limit, ClipFilterMode.ALL)

    /**
     * Angeheftete zuerst, dann neueste zuerst. [filter]: mehrere Wörter, alle müssen vorkommen,
     * Groß-/Kleinschreibung egal. [mode] begrenzt auf Angeheftete bzw. einen Zeitraum.
     */
    fun query(filter: String, limit: Int, mode: ClipFilterMode): List<ClipEntry> {
        val db = helper?.readableDatabase ?: return emptyList()
        val terms = ClipboardSearch.terms(filter)
        val where = StringBuilder()
        val args = mutableListOf<String>()
        if (mode == ClipFilterMode.PINNED) where.append("pinned = 1")
        ClipboardSearch.since(mode, System.currentTimeMillis())?.let {
            where.append("created >= ?")
            args.add(it.toString())
        }
        // Mit Suchbegriffen wird in Kotlin gefiltert (Unicode-Kleinschreibung); das Limit gilt dann erst danach.
        // Ebenso, wenn Regeln Einträge ausblenden, sonst käme die Liste zu kurz.
        val sqlLimit = if (terms.isEmpty() && !HideRules.hasClipRules()) limit.toString() else null
        val cursor = db.query(
            "clips", null,
            where.toString().ifEmpty { null },
            if (args.isEmpty()) null else args.toTypedArray(),
            null, null, "pinned DESC, created DESC, id DESC", sqlLimit,
        )
        val result = mutableListOf<ClipEntry>()
        cursor.use {
            val idCol = it.getColumnIndexOrThrow("id")
            val textCol = it.getColumnIndexOrThrow("text")
            val createdCol = it.getColumnIndexOrThrow("created")
            val pinnedCol = it.getColumnIndexOrThrow("pinned")
            while (it.moveToNext() && result.size < limit) {
                val text = it.getString(textCol)
                if (!HideRules.isHiddenClip(text) && ClipboardSearch.matches(text, terms)) {
                    result.add(ClipEntry(it.getLong(idCol), text, it.getLong(createdCol), it.getInt(pinnedCol) != 0))
                }
            }
        }
        return result
    }

    /** Wie viele nicht angeheftete Einträge eine Aufbewahrung von [days] Tagen sofort löschen würde. */
    fun expiredCount(days: Int): Int {
        val db = helper?.readableDatabase ?: return 0
        val cut = ClipboardPolicy.cutoff(System.currentTimeMillis(), days) ?: return 0
        return db.rawQuery("SELECT COUNT(*) FROM clips WHERE created < ? AND pinned = 0", arrayOf(cut.toString()))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /** Zahl der sichtbaren angehefteten Einträge (ausgeblendete zählen nicht mit). */
    fun pinnedCount(): Int {
        val db = helper?.readableDatabase ?: return 0
        return db.query("clips", arrayOf("text"), "pinned = 1", null, null, null, null).use { c ->
            var n = 0
            while (c.moveToNext()) if (!HideRules.isHiddenClip(c.getString(0))) n++
            n
        }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "clipboard.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE clips (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "text TEXT NOT NULL, " +
                    "created INTEGER NOT NULL, " +
                    "pinned INTEGER NOT NULL DEFAULT 0)",
            )
            db.execSQL("CREATE INDEX idx_clips_created ON clips (created)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("ALTER TABLE clips ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        }
    }
}
