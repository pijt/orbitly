package app.orbitly

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Environment
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 18: Teilen, Löschen und „Rückgängig“ im Bildbetrachter; Nachbarbilder per Token. */
@RunWith(AndroidJUnit4::class)
class Runde18BetrachterTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val dir = File(Environment.getExternalStorageDirectory(), "Pictures/r18betrachter")

    @Before
    fun vorbereiten() {
        TestUtil.prepareScreen()
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
    }

    @After
    fun aufraeumen() {
        dir.deleteRecursively()
        PlaylistHandoff.clear()
    }

    private fun bild(folder: File, name: String): File = File(folder, name).also { f ->
        folder.mkdirs()
        val bmp = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLUE)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun uri(f: File) = FileProvider.getUriForFile(TestUtil.context, "${TestUtil.pkg}.files", f)

    private fun view(f: File) = Intent(TestUtil.context, ViewerActivity::class.java)
        .setDataAndType(uri(f), "image/png")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun hasDesc(desc: String) = rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun loeschenZeigtNaechstesBildUndRueckgaengigHoltEsZurueck() {
        val files = listOf("a.png", "b.png", "c.png").map { bild(dir, it) }
        val token = PlaylistHandoff.put(files.map { uri(it).toString() }, 1)
        val intent = view(files[1]).putExtra(PlaylistHandoff.EXTRA_TOKEN, token)
        ActivityScenario.launch<ViewerActivity>(intent).use {
            rule.waitForTextSafe("(2/3)")
            rule.waitForTextSafe("Löschen")
            TestUtil.screenshot("r18_betrachter_leiste")
            rule.onAllNodesWithContentDescription("Bild löschen").onFirst().performClick()
            rule.waitForTextSafe("1 Datei löschen?")
            assertTrue("Erst nach der Rückfrage löschen", files[1].exists())
            TestUtil.screenshot("r18_betrachter_rueckfrage")
            // Der Knopf des Dialogs, nicht der in der Leiste (der hat eine eigene Beschreibung).
            rule.onNode(hasText("Löschen") and !hasContentDescription("Bild löschen")).performClick()
            rule.waitForTextSafe("(2/2)")
            rule.waitForTextSafe("c.png")
            assertFalse("Datei liegt noch am alten Ort", files[1].exists())
            rule.waitForTextSafe("Rückgängig")
            TestUtil.screenshot("r18_betrachter_geloescht")
            rule.onAllNodesWithText("Rückgängig").onFirst().performClick()
            rule.waitForTextSafe("(2/3)")
            rule.waitForTextSafe("b.png")
            assertTrue("Datei ist wieder da", files[1].exists())
        }
    }

    /** Bilder aus dem Zwischenspeicher (z. B. aus dem Browser): Teilen ja, Löschen nein. */
    @Test
    fun zwischenspeicherBildHatKeinLoeschen() {
        val cache = File(TestUtil.context.cacheDir, "r18betrachter")
        try {
            ActivityScenario.launch<ViewerActivity>(view(bild(cache, "netz.png"))).use {
                rule.waitForTextSafe("Teilen")
                Thread.sleep(1500)
                assertFalse("Löschen darf hier nicht angeboten werden", hasDesc("Bild löschen"))
            }
        } finally {
            cache.deleteRecursively()
        }
    }
}
