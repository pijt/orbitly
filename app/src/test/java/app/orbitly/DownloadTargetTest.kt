package app.orbitly

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadTargetTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun cleanDirBereinigtPfade() {
        assertEquals("/a/b", DownloadTargetLogic.cleanDir("  /a//b/./ "))
        assertEquals("/a/c", DownloadTargetLogic.cleanDir("/a/b/../c/"))
    }

    @Test
    fun cleanDirLehntUngueltigesAb() {
        assertNull(DownloadTargetLogic.cleanDir(null))
        assertNull(DownloadTargetLogic.cleanDir(""))
        assertNull(DownloadTargetLogic.cleanDir("relativ/pfad"))
        assertNull(DownloadTargetLogic.cleanDir("/"))
        assertNull(DownloadTargetLogic.cleanDir("/.."))
        assertNull(DownloadTargetLogic.cleanDir("/a/../../b"))
        assertNull(DownloadTargetLogic.cleanDir("/a\nb"))
    }

    @Test
    fun uniqueNameOhneKonflikt() {
        assertEquals("a.txt", DownloadTargetLogic.uniqueName("a.txt") { false })
    }

    @Test
    fun uniqueNameZaehltFortlaufend() {
        val taken = setOf("a.txt", "a (1).txt", "a (2).txt")
        assertEquals("a (3).txt", DownloadTargetLogic.uniqueName("a.txt") { it in taken })
        assertEquals("ohne (1)", DownloadTargetLogic.uniqueName("ohne") { it == "ohne" })
        assertEquals(".rc (1)", DownloadTargetLogic.uniqueName(".rc") { it == ".rc" })
    }

    @Test
    fun zielwahl() {
        val d = "/def"
        assertEquals(d, DownloadTargetLogic.initialDir("", "", false, d))
        assertEquals("/x", DownloadTargetLogic.initialDir("/x", "/y", false, d))
        assertEquals("/y", DownloadTargetLogic.initialDir("/x", "/y", true, d))
        assertEquals("/x", DownloadTargetLogic.initialDir("/x", "", true, d))
        assertEquals(d, DownloadTargetLogic.initialDir("kaputt", "auch", true, d))
    }

    @Test
    fun naechsterVorhandenerOrdner() {
        val dirs = setOf("/a", "/a/b")
        assertEquals("/a/b", DownloadTargetLogic.existingAncestor("/a/b/c/d", { it in dirs }, "/fb"))
        assertEquals("/fb", DownloadTargetLogic.existingAncestor("/z/y", { it in dirs }, "/fb"))
    }

    @Test
    fun ordnerWirdAngelegtUndGeprueft() {
        val neu = File(tmp.root, "x/y")
        assertTrue(DownloadTargetLogic.ensureWritableDir(neu))
        assertTrue(neu.isDirectory)
        val datei = tmp.newFile("f")
        assertFalse(DownloadTargetLogic.ensureWritableDir(File(datei, "sub")))
    }

    @Test
    fun pendingPutPeekTake() {
        val id = DownloadPending.put(DownloadPending.Request("https://a.b/c", null, null, null, null, null, "c"))
        assertNotNull(DownloadPending.peek(id))
        assertEquals("c", DownloadPending.take(id)?.name)
        assertNull(DownloadPending.peek(id))
    }

    @Test
    fun zielpfadAusLokalerAdresse() {
        assertEquals("/storage/emulated/0/Download/a b.pdf", DownloadsLogic.displayPath("file:///storage/emulated/0/Download/a%20b.pdf"))
        assertNull(DownloadsLogic.displayPath("content://downloads/1"))
        assertNull(DownloadsLogic.displayPath(null))
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class DownloadSettingsTest {
    @org.junit.Before
    fun setUp() {
        BrowserSettings.load(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        BrowserSettings.updateDownloadDir("")
        BrowserSettings.updateAskBeforeDownload(false)
    }

    @Test
    fun ordnerEinstellung() {
        assertTrue(BrowserSettings.updateDownloadDir(" /storage/emulated/0/Foo/ "))
        assertEquals("/storage/emulated/0/Foo", BrowserSettings.downloadDir)
        assertFalse(BrowserSettings.updateDownloadDir("relativ"))
        assertEquals("/storage/emulated/0/Foo", BrowserSettings.downloadDir)
        assertTrue(BrowserSettings.updateDownloadDir(""))
        assertEquals("", BrowserSettings.downloadDir)
    }

    @Test
    fun fragenSchalterUndZuletzt() {
        BrowserSettings.updateAskBeforeDownload(true)
        assertTrue(BrowserSettings.askBeforeDownload)
        BrowserSettings.updateLastDownloadDir("/a/b")
        assertEquals("/a/b", BrowserSettings.lastDownloadDir)
        BrowserSettings.updateLastDownloadDir("ungültig")
        assertEquals("/a/b", BrowserSettings.lastDownloadDir)
    }
}
