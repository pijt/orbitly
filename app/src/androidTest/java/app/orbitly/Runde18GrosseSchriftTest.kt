package app.orbitly

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.MediaStore
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runde 18: Startansichten mit Schriftgröße 200 %. Die wichtigste Aktion jeder Ansicht muss sichtbar oder per Scrollen
 * erreichbar und dann mindestens 48 dp hoch zu sehen sein. Je Ansicht ein Screenshot.
 */
@RunWith(AndroidJUnit4::class)
class Runde18GrosseSchriftTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx: Context get() = TestUtil.context
    private var scaleBefore = "1.0"

    private fun readScale(): Float? = TestUtil.shell("settings get system font_scale").trim().toFloatOrNull()

    @Before
    fun grosseSchrift() {
        // Nicht gesetzt oder Rest eines abgebrochenen Laufs: normale Größe ist der Ausgangszustand.
        scaleBefore = (readScale()?.takeIf { it < 1.9f } ?: 1.0f).toString()
        TestUtil.prepareScreen()
        TestUtil.shell("settings put system font_scale 2.0")
        TestUtil.eventually(10_000, "Schriftgröße 200 % gesetzt") { readScale() == 2.0f }
    }

    /** Läuft auch, wenn der Test oder [grosseSchrift] scheitert. */
    @After
    fun schriftZuruecksetzen() {
        TestUtil.eventually(15_000, "Schriftgröße zurückgesetzt") {
            TestUtil.shell("settings put system font_scale $scaleBefore")
            readScale() == scaleBefore.toFloat()
        }
    }

    private fun exists(matcher: SemanticsMatcher): Boolean = try {
        rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    } catch (e: IllegalStateException) {
        false // noch keine Compose-Oberfläche
    }

    /** Sucht [matcher], wenn nötig durch Scrollen der Listen (dort gibt es nur sichtbare Einträge). */
    private fun reach(matcher: SemanticsMatcher): Boolean {
        if (exists(matcher)) return true
        val lists = try {
            rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size
        } catch (e: IllegalStateException) {
            0
        }
        for (i in 0 until lists) {
            try {
                rule.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(matcher)
                return true
            } catch (e: AssertionError) {
                // nicht in dieser Liste
            }
        }
        return false
    }

    private fun listHeightsDp(): List<Float> = runCatching {
        rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes()
            .map { n -> with(n.layoutInfo.density) { n.boundsInRoot.height.toDp().value } }
    }.getOrDefault(emptyList())

    /** Sichtbare Höhe aller Listen in dp: Bleibt neben dem Kopf genug Platz? */
    private fun listHeights(): String = listHeightsDp().joinToString { "${it.toInt()} dp" }

    private fun pruefe(cls: Class<out Activity>, was: String, aktion: SemanticsMatcher, bild: String) {
        ActivityScenario.launch<Activity>(Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use { sc ->
            var scale = 0f
            TestUtil.eventually(15_000, "$was mit großer Schrift offen") {
                sc.onActivity { scale = it.resources.configuration.fontScale }
                scale >= 1.9f
            }
            val matcher = aktion and hasClickAction()
            val end = System.currentTimeMillis() + 30_000
            while (!reach(matcher) && System.currentTimeMillis() < end) Thread.sleep(300)
            if (!exists(matcher)) {
                TestUtil.screenshot(bild)
                throw AssertionError("$was: Hauptaktion nicht erreichbar (${aktion.description}). ${TestUtil.focusInfo()}")
            }
            // Die Liste kann beim Öffnen noch einmal neu laden; dann verschwindet die Zeile kurz und wird erneut gesucht.
            for (versuch in 1..5) {
                reach(matcher)
                // Zu niedrige Liste: performScrollTo fände nie ein Ende, deshalb vorher klar scheitern.
                listHeightsDp().minOrNull()?.let {
                    if (it < 96f) {
                        TestUtil.screenshot(bild)
                        throw AssertionError("$was: Für die Liste bleiben nur $it dp. Alle Listen: ${listHeights()}, Aufgaben: ${JobRunner.shared.jobs.value.size}")
                    }
                }
                val ok = runCatching {
                    if (exists(matcher and hasAnyAncestor(hasScrollAction()))) rule.onAllNodes(matcher).onFirst().performScrollTo()
                    rule.waitForIdle()
                    exists(matcher)
                }
                if (ok.getOrDefault(false)) break
                if (versuch == 5) {
                    TestUtil.screenshot(bild)
                    throw AssertionError("$was: Zeile verschwindet beim Scrollen. Sichtbare Listenhöhen: ${listHeights()}", ok.exceptionOrNull())
                }
                Thread.sleep(500)
            }
            println("$was: Listenhöhen ${listHeights()}")
            rule.waitForIdle()
            Thread.sleep(500)
            TestUtil.screenshot(bild)

            val node = rule.onAllNodes(matcher).onFirst()
            node.assertIsDisplayed()
            val semantics = node.fetchSemanticsNode()
            // boundsInRoot ist auf den sichtbaren Teil beschnitten: Eine halb verdeckte Schaltfläche fällt damit auf.
            val seen = with(semantics.layoutInfo.density) { semantics.boundsInRoot.height.toDp().value }
            assertTrue("$was: Hauptaktion nur $seen dp hoch sichtbar. Listenhöhen: ${listHeights()}", seen >= 47.5f)
        }
    }

    @Test
    fun einstellungen() {
        TestUtil.grantOverlayAndNotifications()
        pruefe(MainActivity::class.java, "Einstellungen", hasText("Schwebenden Button starten"), "r18_10_gross_einstellungen")
    }

    @Test
    fun dateimanager() {
        val name = "0_r18_gross"
        val mode = FileHomePrefs.mode(ctx)
        val dir = FileSettings.startDir(ctx)
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        TestUtil.shell("mkdir -p /sdcard/$name")
        try {
            FileHomePrefs.setMode(ctx, FmStartMode.FOLDER)
            FileSettings.setString(ctx, "fm_start_dir", "")
            pruefe(FileManagerActivity::class.java, "Dateimanager", hasContentDescription("Ordner, $name", substring = true), "r18_11_gross_dateimanager")
        } finally {
            FileHomePrefs.setMode(ctx, mode)
            FileSettings.setString(ctx, "fm_start_dir", dir)
            TestUtil.shell("rm -rf /sdcard/$name")
        }
    }

    /** Führt [block] mit der Liste „Zuletzt gespielt“ = [item] (oder leer) aus und stellt die alte Liste wieder her. */
    private fun mitZuletzt(item: RecentItem?, block: () -> Unit) {
        val prefs = ctx.getSharedPreferences("playerhome", Context.MODE_PRIVATE)
        val before = prefs.getString("recent", null)
        prefs.edit().remove("recent").commit()
        try {
            if (item != null) PlayerRecents(ctx).record(item)
            block()
        } finally {
            prefs.edit().putString("recent", before).commit()
        }
    }

    @Test
    fun video() = mitZuletzt(null) {
        pruefe(PlayerHomeActivity::class.java, "Video", hasText(PlayerHomeLogic.Entry.OPEN_FILE.label), "r18_12_gross_video")
    }

    @Test
    fun musik() {
        TestUtil.shell("pm grant ${TestUtil.pkg} android.permission.READ_MEDIA_AUDIO")
        val prefs = ctx.getSharedPreferences("musichome", Context.MODE_PRIVATE)
        val start = prefs.getString("start_view", null)
        prefs.edit().remove("start_view").commit()
        try {
            mitZuletzt(RecentItem(MediaFixtures.wav(ctx).toString(), "R18 Testton", false)) {
                pruefe(MusicHomeActivity::class.java, "Musik", hasText("Weiter: R18 Testton"), "r18_13_gross_musik")
            }
        } finally {
            prefs.edit().putString("start_view", start).commit()
        }
    }

    @Test
    fun galerie() {
        for (p in listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO")) TestUtil.shell("pm grant ${TestUtil.pkg} android.permission.$p")
        val prefs = GalleryPrefs(ctx)
        val before = prefs.load().startView
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "r18_gross.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Orbitly")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("Testbild angelegt", uri)
        try {
            val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
            resolver.openOutputStream(uri!!)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            prefs.saveStartView(GalleryView.ALL)
            pruefe(GalleryHomeActivity::class.java, "Galerie", hasContentDescription("r18_gross", substring = true), "r18_14_gross_galerie")
        } finally {
            prefs.saveStartView(before)
            resolver.delete(uri!!, null, null)
        }
    }

    @Test
    fun downloads() {
        val file = File(ctx.cacheDir, "r18_gross.txt").apply { writeText("Test") }
        val runner = JobRunner.shared
        val id = runner.submit(kind = JobKind.DOWNLOAD, title = "r18_gross.txt", work = { JobOutcome(message = "Fertig", payload = file.path) })
        try {
            TestUtil.eventually(10_000, "Test-Download fertig") { runner.info(id)?.state == JobState.DONE }
            pruefe(DownloadsActivity::class.java, "Downloads", hasText(DownloadsLogic.JobAction.OPEN.label), "r18_15_gross_downloads")
        } finally {
            runner.dismiss(id)
            file.delete()
        }
    }

    @Test
    fun zwischenablage() {
        ClipboardStore.init(ctx)
        val text = "r18gross${System.currentTimeMillis()}"
        ClipboardStore.add(text)
        try {
            pruefe(ClipboardActivity::class.java, "Zwischenablage", hasText("Kopieren"), "r18_16_gross_zwischenablage")
        } finally {
            ClipboardStore.query(text, 5).forEach { ClipboardStore.delete(it.id) }
        }
    }
}
