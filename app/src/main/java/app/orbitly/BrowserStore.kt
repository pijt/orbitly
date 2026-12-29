package app.orbitly

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

data class BrowserEntry(val id: Long, val title: String, val url: String, val time: Long, val folder: String = "")

/** Lesezeichen und Verlauf des Browsers. Verlauf wird nie automatisch gelöscht, nur einzeln auf Wunsch. */
object BrowserStore {

    var version by mutableIntStateOf(0)
        private set

    private var helper: Helper? = null
    private var privHelper: Helper? = null

    /** Im Privat-Modus eine getrennte Datenbank (eigener Verlauf und eigene Lesezeichen). */
    private fun h(isPrivate: Boolean = PrivateMode.active): Helper? = if (isPrivate) privHelper else helper

    /** Nach einem Moduswechsel: offene Listen neu lesen, damit keine Einträge des anderen Modus stehen bleiben. */
    fun modeChanged() { version++ }

    fun init(context: Context) {
        if (helper == null) helper = Helper(context.applicationContext, "browser.db")
        if (privHelper == null) privHelper = Helper(context.applicationContext, "browser_priv.db")
        HideRules.init(context)
    }

    /** Vergessen: löscht im Normalbetrieb-Verlauf (nicht im privaten) alle Einträge mit Treffer in den Domain-Regeln. Gibt die Anzahl zurück. */
    fun purgeHidden(): Int {
        val db = helper?.writableDatabase ?: return 0
        val ids = db.query("history", arrayOf("id", "url"), null, null, null, null, null).use { c ->
            buildList { while (c.moveToNext()) if (HideRules.matchesDomainRaw(c.getString(1).orEmpty())) add(c.getLong(0)) }
        }
        for (id in ids) db.delete("history", "id = ?", arrayOf(id.toString()))
        if (ids.isNotEmpty() && !PrivateMode.active) version++
        return ids.size
    }

    fun addBookmark(title: String, url: String) {
        val db = h()?.writableDatabase ?: return
        db.delete("bookmarks", "url = ?", arrayOf(url))
        db.insert("bookmarks", null, values(title, url))
        version++
    }

    /** Neues Lesezeichen in einem Ordner ("" = ohne Ordner). */
    fun addBookmarkIn(title: String, url: String, folder: String) {
        val db = h()?.writableDatabase ?: return
        db.delete("bookmarks", "url = ?", arrayOf(url))
        db.insert("bookmarks", null, values(title, url).apply { put("folder", folder.trim()) })
        version++
    }

    fun renameBookmark(id: Long, title: String) {
        val db = h()?.writableDatabase ?: return
        db.update("bookmarks", ContentValues().apply { put("title", title.trim()) }, "id = ?", arrayOf(id.toString()))
        version++
    }

    fun setBookmarkFolder(id: Long, folder: String) {
        val db = h()?.writableDatabase ?: return
        db.update("bookmarks", ContentValues().apply { put("folder", folder.trim()) }, "id = ?", arrayOf(id.toString()))
        version++
    }

    /** Alle vorhandenen Lesezeichen-Ordner (ohne leeren), alphabetisch. */
    fun bookmarkFolders(): List<String> {
        val db = h()?.readableDatabase ?: return emptyList()
        return db.query(true, "bookmarks", arrayOf("folder"), "folder != ''", null, null, null, "folder ASC", null)
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
    }

    /** Verlauf komplett löschen (nur auf ausdrücklichen Wunsch des Nutzers). */
    fun clearHistory() {
        val db = h()?.writableDatabase ?: return
        db.delete("history", null, null)
        version++
    }

    /** Vorschläge für die Adressleiste aus Lesezeichen und Verlauf, ohne Doppelte. */
    fun suggestions(query: String, limit: Int = 5): List<BrowserEntry> {
        if (query.isBlank()) return emptyList()
        val all = bookmarks(query).take(limit) + history(query, limit * 3)
        return all.distinctBy { it.url }.take(limit)
    }

    /** Importiert Lesezeichen aus einer HTML-Datei (Netscape-Format); liefert die Anzahl neuer Einträge. */
    fun importBookmarksHtml(html: String): Int {
        val db = h()?.writableDatabase ?: return 0
        var n = 0
        for (b in BookmarkHtml.parse(html)) {
            if (isBookmarked(b.url)) continue
            db.insert("bookmarks", null, values(b.title, b.url).apply { put("folder", b.folder) })
            n++
        }
        if (n > 0) version++
        return n
    }

    fun exportBookmarksHtml(): String = BookmarkHtml.build(bookmarks("").map { Triple(it.title, it.url, it.folder) })

    fun removeBookmark(url: String) {
        val db = h()?.writableDatabase ?: return
        db.delete("bookmarks", "url = ?", arrayOf(url))
        version++
    }

    fun isBookmarked(url: String): Boolean {
        if (url.isBlank()) return false
        val db = h()?.readableDatabase ?: return false
        return db.query("bookmarks", arrayOf("id"), "url = ?", arrayOf(url), null, null, null, "1").use { it.moveToFirst() }
    }

    /** [isPrivate] kommt vom Tab: eine Seite landet im Verlauf des Modus, in dem ihr Tab entstand. */
    fun addHistory(title: String, url: String, isPrivate: Boolean = PrivateMode.active) {
        val db = h(isPrivate)?.writableDatabase ?: return
        val last = db.query("history", arrayOf("id", "url"), null, null, null, null, "id DESC", "1").use {
            if (it.moveToFirst()) it.getLong(0) to it.getString(1) else null
        }
        if (last != null && last.second == url) {
            db.update("history", values(title, url), "id = ?", arrayOf(last.first.toString()))
        } else {
            db.insert("history", null, values(title, url))
        }
        version++
    }

    fun deleteHistory(id: Long) {
        val db = h()?.writableDatabase ?: return
        db.delete("history", "id = ?", arrayOf(id.toString()))
        version++
    }

    fun bookmarks(filter: String): List<BrowserEntry> = list("bookmarks", filter, 1000)

    fun history(filter: String, limit: Int): List<BrowserEntry> = list("history", filter, limit)

    private fun values(title: String, url: String) = ContentValues().apply {
        put("title", title)
        put("url", url)
        put("time", System.currentTimeMillis())
    }

    private fun list(table: String, filter: String, limit: Int): List<BrowserEntry> {
        val db = h()?.readableDatabase ?: return emptyList()
        // Mit Domain-Regeln ohne Limit holen und danach filtern, damit das Limit nur sichtbare Einträge zählt.
        val sqlLimit: String? = if (HideRules.hasDomainRules()) null else limit.toString()
        val cursor = if (filter.isBlank()) {
            db.query(table, null, null, null, null, null, "time DESC, id DESC", sqlLimit)
        } else {
            val pattern = "%" + filter.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            db.query(
                table, null, "title LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\'", arrayOf(pattern, pattern),
                null, null, "time DESC, id DESC", sqlLimit,
            )
        }
        val result = mutableListOf<BrowserEntry>()
        cursor.use {
            val idCol = it.getColumnIndexOrThrow("id")
            val titleCol = it.getColumnIndexOrThrow("title")
            val urlCol = it.getColumnIndexOrThrow("url")
            val timeCol = it.getColumnIndexOrThrow("time")
            val folderCol = it.getColumnIndex("folder")
            while (it.moveToNext() && result.size < limit) {
                if (HideRules.isHiddenDomain(it.getString(urlCol).orEmpty())) continue
                val folder = if (folderCol >= 0) it.getString(folderCol) ?: "" else ""
                result.add(BrowserEntry(it.getLong(idCol), it.getString(titleCol) ?: "", it.getString(urlCol), it.getLong(timeCol), folder))
            }
        }
        return result
    }

    private class Helper(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            for (table in listOf("bookmarks", "history")) {
                db.execSQL(
                    "CREATE TABLE $table (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                        "title TEXT, url TEXT NOT NULL, time INTEGER NOT NULL)",
                )
            }
            db.execSQL("ALTER TABLE bookmarks ADD COLUMN folder TEXT NOT NULL DEFAULT ''")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("ALTER TABLE bookmarks ADD COLUMN folder TEXT NOT NULL DEFAULT ''")
        }
    }
}

data class ParsedBookmark(val title: String, val url: String, val folder: String)

/** Lesezeichen als HTML (Netscape-Bookmark-Format, wie Chrome/Firefox es lesen). Reine Logik. */
object BookmarkHtml {
    private val anchor = Regex("""<A\s+[^>]*?HREF\s*=\s*"([^"]*)"[^>]*>(.*?)</A>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val folderStart = Regex("""<H3[^>]*>(.*?)</H3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun unescape(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

    fun build(items: List<Triple<String, String, String>>): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        sb.append("<TITLE>Lesezeichen</TITLE>\n<H1>Lesezeichen</H1>\n<DL><p>\n")
        fun a(t: Triple<String, String, String>) =
            "<DT><A HREF=\"${escape(t.second)}\">${escape(t.first.ifBlank { t.second })}</A>\n"
        for (t in items.filter { it.third.isBlank() }) sb.append("    ").append(a(t))
        for ((folder, list) in items.filter { it.third.isNotBlank() }.groupBy { it.third }) {
            sb.append("    <DT><H3>${escape(folder)}</H3>\n    <DL><p>\n")
            for (t in list) sb.append("        ").append(a(t))
            sb.append("    </DL><p>\n")
        }
        sb.append("</DL><p>\n")
        return sb.toString()
    }

    /** Liest Lesezeichen und einen Ordner-Namen (nur eine Ebene; tiefere Ebenen zählen zum Ordner der ersten). */
    fun parse(html: String): List<ParsedBookmark> {
        val result = mutableListOf<ParsedBookmark>()
        var folder = ""
        var depth = 0
        var folderDepth = -1
        val tokens = Regex("""<H3[^>]*>.*?</H3>|<A\s+[^>]*>.*?</A>|<DL[^>]*>|</DL>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in tokens.findAll(html)) {
            val t = m.value
            when {
                t.startsWith("<H3", true) -> {
                    if (folderDepth < 0 || depth <= folderDepth) {
                        folder = unescape(folderStart.find(t)?.groupValues?.get(1)?.replace(Regex("<[^>]*>"), "")?.trim() ?: "")
                        folderDepth = depth
                    }
                }
                t.startsWith("<DL", true) -> depth++
                t.startsWith("</DL", true) -> {
                    depth--
                    if (folderDepth >= 0 && depth <= folderDepth) { folder = ""; folderDepth = -1 }
                }
                else -> {
                    val g = anchor.find(t)?.groupValues ?: continue
                    val url = unescape(g[1].trim())
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        result.add(ParsedBookmark(unescape(g[2].replace(Regex("<[^>]*>"), "").trim()), url, folder))
                    }
                }
            }
        }
        return result
    }
}
