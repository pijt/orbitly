package app.orbitly

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore

/** Startoptionen der Galerie (SharedPreferences `gallery`). */
data class GalleryPrefsState(
    val startView: GalleryView = GalleryView.ALBUMS,
    val sort: MediaSort = GalleryLogic.DEFAULT_SORT,
)

/** Kodierung der Startoptionen (rein, testbar). */
object GalleryPrefsCodec {
    /** Nur Alben oder Alle sind als Startansicht erlaubt; alles andere/leer = Alben. */
    fun decodeStartView(s: String?): GalleryView =
        GalleryView.values().firstOrNull { it.name == s && it != GalleryView.RECENT } ?: GalleryView.ALBUMS

    /** Fehlt der Wert oder ist der Schlüssel unbekannt/nicht erlaubt: Standard (Datum, neueste zuerst). */
    fun decodeSort(s: String?): MediaSort {
        if (s == null) return GalleryLogic.DEFAULT_SORT
        val d = MediaSort.decode(s)
        return if (d.key in GalleryLogic.SORT_KEYS && s.startsWith(d.key.name)) d else GalleryLogic.DEFAULT_SORT
    }
}

class GalleryPrefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("gallery", Context.MODE_PRIVATE)

    fun load() = GalleryPrefsState(
        startView = GalleryPrefsCodec.decodeStartView(p.getString("startView", null)),
        sort = GalleryPrefsCodec.decodeSort(p.getString("sort", null)),
    )

    fun saveStartView(v: GalleryView) {
        p.edit().putString("startView", GalleryPrefsCodec.decodeStartView(v.name).name).apply()
    }

    fun saveSort(s: MediaSort) {
        p.edit().putString("sort", s.encode()).apply()
    }
}

/** Zugriff auf MediaStore, Teilen und Löschen für die Galerie. */
object GalleryStore {
    /** Liest Bilder und Videos. Ohne Medienrecht kommt eine leere Liste (die Oberfläche fragt das Recht ab). */
    fun query(resolver: ContentResolver): List<GalleryItem> =
        (queryTable(resolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, isImage = true) +
            queryTable(resolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isImage = false))
            .filterNot { HideRules.isHiddenMedia(it.entry.folderKey, it.entry.title, it.entry.dataPath) }

    private fun queryTable(resolver: ContentResolver, table: Uri, isImage: Boolean): List<GalleryItem> {
        // DURATION nur bei Videos abfragen (die Bilder-Tabelle hat die Spalte nicht sicher).
        val projection = (listOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DATA,
        ) + if (isImage) emptyList() else listOf(MediaStore.MediaColumns.DURATION)).toTypedArray()
        val out = ArrayList<GalleryItem>()
        try {
            resolver.query(table, projection, null, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iDur = c.getColumnIndex(MediaStore.MediaColumns.DURATION)
                val iAdd = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iPath = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val iData = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                while (c.moveToNext()) {
                    val takenMs = c.getLong(iTaken)
                    val addedSec = c.getLong(iAdd)
                    out += GalleryItem(
                        entry = MediaEntry(
                            uri = ContentUris.withAppendedId(table, c.getLong(iId)).toString(),
                            title = c.getString(iName).orEmpty(),
                            folderKey = c.getString(iPath).orEmpty(),
                            folderName = c.getString(iBucket).orEmpty(),
                            durationMs = if (iDur >= 0) c.getLong(iDur) else 0L,
                            // Aufnahmedatum, wenn vorhanden, sonst Hinzufügedatum.
                            dateAddedSec = if (takenMs > 0) takenMs / 1000 else addedSec,
                            sizeBytes = c.getLong(iSize),
                            isVideo = !isImage,
                            width = c.getInt(iW),
                            height = c.getInt(iH),
                            dataPath = c.getString(iData).orEmpty(),
                        ),
                        isImage = isImage,
                    )
                }
            }
        } catch (e: SecurityException) {
            // Recht fehlt: leere Liste.
        }
        return out
    }

    /** Teilen-Auswahl für eine oder mehrere Dateien (Leserecht per ClipData). */
    fun shareIntent(items: List<GalleryItem>): Intent? {
        if (items.isEmpty()) return null
        val uris = items.map { Uri.parse(it.uri) }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = GalleryLogic.shareMime(items)
        val clip = android.content.ClipData.newRawUri("Galerie", uris[0])
        for (u in uris.drop(1)) clip.addItem(android.content.ClipData.Item(u))
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Teilen")
    }

    /**
     * Löscht die Dateien über den MediaStore. Rückgabe: Uris, die nicht gelöscht werden durften
     * (Android 11+: dafür fragt die Activity per [MediaStore.createDeleteRequest] das System).
     */
    fun delete(resolver: ContentResolver, items: List<GalleryItem>): List<GalleryItem> {
        val failed = ArrayList<GalleryItem>()
        for (item in items) {
            val ok = try {
                resolver.delete(Uri.parse(item.uri), null, null) > 0
            } catch (e: SecurityException) {
                false
            } catch (e: RuntimeException) {
                false
            }
            if (!ok) failed += item
        }
        return failed
    }
}
