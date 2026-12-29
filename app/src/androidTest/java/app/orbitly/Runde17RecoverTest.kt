package app.orbitly

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/**
 * Runde 17: kleine Abbildquelle durchsuchen, auswählen, speichern, Bytes vergleichen. Quelle und Lesen des Abbilds sind echt
 * (RecSources, RecVolumes, RecCarver); nur die Zuordnung von Zielen und der Shizuku-Zustand werden gestellt.
 */
@RunWith(AndroidJUnit4::class)
class Runde17RecoverTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private class Gateway : RecDeviceGateway() {
        var sameSource = false
        var shell = RecShellState.NOT_RUNNING
        val stick = RecSourceInfo("test:stick", "Teststick", RecSourceType.USB_STORAGE, 0L)
        var bytes = ByteArray(0)

        override fun sources(context: Context) = listOf(
            stick,
            RecSourceInfo("test:karte", "Testkarte", RecSourceType.SD_CARD_ROOT, 0L, "Bitte in einen USB-Kartenleser stecken."),
        )

        override fun open(context: Context, info: RecSourceInfo): RecOpenResult =
            if (info.id == stick.id) RecOpenResult.Opened(Memory(bytes)) else super.open(context, info)

        override fun physicalIdOf(context: Context, path: String): String? = if (sameSource) stick.id else "internal"
        override fun shellState(context: Context) = shell
        override fun requestShell() { shell = RecShellState.READY }
        override fun copyShell(path: String, out: OutputStream, isCancelled: () -> Boolean): Long = error("nicht erwartet")
    }

    private class Memory(private val data: ByteArray) : RecBlockSource {
        override val name = "Teststick"
        override val sizeBytes = data.size.toLong()
        override val sectorSize = 512
        override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
            if (offset >= data.size) return -1
            val n = minOf(length.toLong(), data.size - offset).toInt()
            System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
            return n
        }
        override fun close() = Unit
    }

    private val gateway = Gateway()
    private val image by lazy { File(TestUtil.context.cacheDir, "r17_abbild.img") }

    /** Heiles PNG mitten in leeren Sektoren, ohne Dateisystem. */
    private val png: ByteArray by lazy {
        val bmp = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        for (x in 0 until 96) for (y in 0 until 64) bmp.setPixel(x, y, Color.rgb(x * 2, y * 3, (x * y) % 256))
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Before
    fun vorbereiten() {
        TestUtil.prepareScreen()
        TestUtil.grantOverlayAndNotifications()
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        val disk = ByteArray(1024 * 1024)
        png.copyInto(disk, 128 * 512)
        image.writeBytes(disk)
        gateway.bytes = disk
        TestUtil.instrumentation.runOnMainSync {
            RecControl.reset()
            RecControl.gateway = gateway
        }
    }

    @After
    fun aufraeumen() {
        TestUtil.instrumentation.runOnMainSync { RecControl.reset() }
        image.delete()
    }

    private fun launch() = ActivityScenario.launch<Activity>(
        Intent(TestUtil.context, RecoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Knopf in einer scrollbaren Seite antippen. */
    private fun tap(text: String) {
        rule.waitForTextSafe(text)
        rule.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }

    private fun selectAll() {
        val text = "Alle 1 angezeigten auswählen"
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
        // Der Knopf liegt unten in seinem Listeneintrag: erst ganz in den sichtbaren Bereich holen.
        rule.onNodeWithText(text).performScrollTo().performClick()
        rule.waitForTextSafe("Speichern (1)")
    }

    private fun searchThoroughly() {
        rule.waitForTextSafe("Gründlich suchen")
        assertTrue("Ohne bekanntes Dateisystem keine schnelle Suche", !rule.hasTextSafe("Schnell suchen"))
        tap("Gründlich suchen")
        rule.waitForTextSafe("Suche beendet", substring = true, timeoutMs = 60_000)
        rule.waitForTextSafe("Alle 1 angezeigten auswählen")
    }

    @Test
    fun abbildDurchsuchenAuswaehlenSpeichernUndVergleichen() {
        var folder: File? = null
        try {
            launch().use { scenario ->
                rule.waitForTextSafe("Reste auf diesem Gerät suchen")
                TestUtil.screenshot("r17_10_start")
                TestUtil.instrumentation.runOnMainSync { RecControl.openImage(TestUtil.context, Uri.fromFile(image)) }
                rule.waitForTextSafe("Gründlich suchen")
                TestUtil.screenshot("r17_11_auswahl")
                searchThoroughly()
                scenario.recreate()
                rule.waitForTextSafe("Alle 1 angezeigten auswählen")
                selectAll()
                rule.onAllNodes(hasScrollToNodeAction()).onFirst()
                    .performScrollToNode(hasText("Am Inhalt erkannt", substring = true))
                TestUtil.screenshot("r17_12_funde")
                rule.onNodeWithText("Speichern (1)").performClick()
                rule.waitForTextSafe("Dort frei", substring = true)
                TestUtil.screenshot("r17_13_speichern")
                rule.onNodeWithText("Speichern").performClick()
                rule.waitForTextSafe("Gerettet: 1", timeoutMs = 30_000)
                TestUtil.screenshot("r17_14_bericht")

                val session = (RecControl.stage.value as RecStage.Search).session
                val report = (session.saving.value as RecSaveState.Finished).report
                folder = File(report.folder)
                assertEquals(RecControl.FOLDER, File(report.folder).parentFile?.name)
                val files = File(report.folder).listFiles().orEmpty()
                assertEquals(1, files.size)
                assertArrayEquals(png, files[0].readBytes())
            }
        } finally {
            folder?.deleteRecursively()
        }
    }

    @Test
    fun zielAufDerQuelleWirdAbgelehntUndGesperrtesErklaert() {
        gateway.sameSource = true
        launch().use {
            tap("USB-Stick oder SD-Karte durchsuchen")
            rule.waitForTextSafe("Nicht nutzbar: Bitte in einen USB-Kartenleser stecken.")
            TestUtil.screenshot("r17_20_datentraeger")
            tap("Durchsuchen")
            rule.waitForTextSafe(RecUsbTexts.BEFORE_OPEN)
            TestUtil.screenshot("r17_22_auswerfen")
            assertTrue("Vor der Bestätigung nicht geöffnet", RecControl.stage.value is RecStage.Eject)
            tap("Ist ausgeworfen, weiter")
            searchThoroughly()
            selectAll()
            rule.onNodeWithText("Speichern (1)").performClick()
            rule.waitForTextSafe(RecTexts.SAME_SOURCE)
            rule.onNodeWithText("Speichern").assertIsNotEnabled()
            TestUtil.screenshot("r17_21_ziel_abgelehnt")
            rule.onNodeWithText("Abbrechen").performClick()
            TestUtil.instrumentation.runOnMainSync { RecControl.showStart() }
            rule.waitForTextSafe(RecUsbTexts.AFTER_CLOSE)
        }
    }

    @Test
    fun shizukuZustandWirdNachDemErlaubenNeuGelesen() {
        gateway.shell = RecShellState.NOT_ALLOWED
        launch().use {
            rule.waitForTextSafe("Mit Shizuku suchen")
            rule.onNodeWithText("Mit Shizuku suchen").assertIsNotEnabled()
            tap("Shizuku erlauben")
            // Die echte Abfrage holt die Seite zurück in den Vordergrund; hier genügt das Neu-Anzeigen.
            it.recreate()
            rule.waitForTextSafe(RecTexts.shellState(RecShellState.READY))
            rule.onNodeWithText(RecTexts.shellState(RecShellState.READY)).performScrollTo()
            rule.onNodeWithText("Mit Shizuku suchen").assertIsEnabled().assertIsOn()
            TestUtil.screenshot("r17_30_shizuku_bereit")
        }
    }
}
