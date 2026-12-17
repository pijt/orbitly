package app.orbitly

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runde 12: Diashow-Intervall in der Bildansicht und Schriftgröße im Texteditor
 * (Editor über geteilten Text, `EXTRA_TEXT`, also ohne Datei). Nichts davon ist bisher gelaufen.
 */
@RunWith(AndroidJUnit4::class)
class Runde12ViewerTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @org.junit.Before
    fun ruhigerStart() {
        TestUtil.prepareScreen()
    }

    private fun hasDesc(desc: String): Boolean =
        try {
            rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
        } catch (e: IllegalStateException) {
            false
        }

    @Test
    fun diashowIntervallWechseltUndSchaltetWeiter() {
        val ctx = TestUtil.context
        val dir = File(ctx.cacheDir, "r12slides").apply { deleteRecursively(); mkdirs() }
        val files = listOf("a-bild1.png", "a-bild2.png").mapIndexed { i, name ->
            File(dir, name).also { f ->
                val bmp = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(if (i == 0) Color.BLUE else Color.RED)
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        try {
            // file:// mit mehreren Bildern im Ordner: die App sucht die Geschwister selbst.
            val intent = Intent(ctx, ViewerActivity::class.java)
                .setDataAndType(Uri.fromFile(files[0]), "image/png")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<Activity>(intent).use {
                rule.waitForTextSafe("(1/2)", substring = true)
                rule.waitForTextSafe("Intervall 3 s")
                rule.waitForTextSafe("Diashow starten")
                Thread.sleep(300)
                TestUtil.screenshot("r12_10_diashow_start")

                // Intervall durchschalten: 3 -> 5
                rule.onAllNodesWithText("Intervall 3 s").onFirst().performClick()
                rule.waitForTextSafe("Intervall 5 s")
                // weiter bis zum Umbruch auf 2 s (5 -> 10 -> 15 -> 30 -> 2)
                listOf("Intervall 5 s" to "Intervall 10 s", "Intervall 10 s" to "Intervall 15 s",
                    "Intervall 15 s" to "Intervall 30 s", "Intervall 30 s" to "Intervall 2 s").forEach { (von, nach) ->
                    rule.onAllNodesWithText(von).onFirst().performClick()
                    rule.waitForTextSafe(nach)
                }
                TestUtil.screenshot("r12_11_diashow_intervall_2s")

                // Diashow mit 2 s: nach kurzer Zeit steht Bild 2 da
                rule.onAllNodesWithText("Diashow starten").onFirst().performClick()
                rule.waitForTextSafe("Diashow stoppen")
                rule.waitForTextSafe("(2/2)", substring = true, timeoutMs = 15_000)
                TestUtil.screenshot("r12_12_diashow_bild2")
                rule.onAllNodesWithText("Diashow stoppen").onFirst().performClick()
                rule.waitForTextSafe("Diashow starten")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun editorSchriftgroesseAendertSich() {
        val ctx = TestUtil.context
        val intent = Intent(ctx, ViewerActivity::class.java)
            .putExtra(Intent.EXTRA_TEXT, "Zeile eins\nZeile zwei")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<Activity>(intent).use {
            val start = EditorFontLogic.DEFAULT
            rule.waitUntil(20_000) { hasDesc("Schrift größer") }
            assertTrue("Startgröße $start sichtbar", rule.hasTextSafe("$start"))
            TestUtil.screenshot("r12_20_editor_schrift_start")

            rule.onAllNodesWithContentDescription("Schrift größer").onFirst().performScrollTo().performClick()
            rule.waitForTextSafe("${start + 1}")
            rule.onAllNodesWithContentDescription("Schrift größer").onFirst().performScrollTo().performClick()
            rule.waitForTextSafe("${start + 2}")
            rule.onAllNodesWithContentDescription("Schrift kleiner").onFirst().performScrollTo().performClick()
            rule.waitForTextSafe("${start + 1}")
            TestUtil.screenshot("r12_21_editor_schrift_groesser")
        }
    }
}
