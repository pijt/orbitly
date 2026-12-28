package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Privates darf nicht in den Speichern des Normalbetriebs landen oder dort bleiben. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class R16PrivateLeakTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val folder = "/storage/emulated/0/R16Geheim"

    @Before fun setUp() {
        PrivateMode.leave()
        ClipboardStore.init(context)
    }

    @After fun tearDown() {
        PrivateMode.leave()
        PrivateAreas.remove(context, folder)
    }

    @Test fun kopiertesImPrivatModusKommtNichtInDenVerlauf() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("t", "zq-r16-privat"))
        val before = ClipboardStore.status
        PrivateMode.enter()
        assertEquals(ClipResult.SKIPPED, ClipboardWatcher.readAndReport(context))
        PrivateMode.leave()
        assertTrue(ClipboardStore.query("zq-r16-privat", 5).isEmpty())
        assertEquals("kein Hinweis im normalen Status", before, ClipboardStore.status)
    }

    @Test fun vergessenLeertBesuchteOrdnerUndSchwebendenPlayer() {
        FileNavRecentFolders.record(context, "$folder/Unterordner")
        FileNavRecentFolders.record(context, "/storage/emulated/0/Download")
        FloatingPlayerPrefs.saveLast(context, listOf("file://$folder/a.mp4"), 0)
        PrivateAreas.add(context, folder)
        Forget.purge(context)
        val rest = FileNavRecentFolders.load(context)
        assertFalse(rest.any { it.startsWith(folder) })
        assertTrue(rest.contains("/storage/emulated/0/Download"))
        assertTrue(FloatingPlayerPrefs.lastList(context).isEmpty())
    }

    @Test fun ausgeblendeteAngehefteteZaehlenNicht() {
        val path = "$folder/x.txt"
        ClipboardStore.add(path)
        val id = ClipboardStore.query(path, 5).single().id
        ClipboardStore.setPinned(id, true)
        val before = ClipboardStore.pinnedCount()
        PrivateAreas.add(context, folder)
        assertEquals(before - 1, ClipboardStore.pinnedCount())
        ClipboardStore.delete(id)
    }

    @Test fun privatenVerlaufLoeschenLaesstNormalenStehen() {
        FileNavRecentFolders.record(context, "/storage/emulated/0/Normal")
        PrivateMode.enter()
        FileNavRecentFolders.record(context, folder)
        PrivateMode.clearHistory(context)
        assertTrue(FileNavRecentFolders.load(context).isEmpty())
        PrivateMode.leave()
        assertTrue(FileNavRecentFolders.load(context).contains("/storage/emulated/0/Normal"))
    }
}
