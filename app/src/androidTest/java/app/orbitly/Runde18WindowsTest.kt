package app.orbitly

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Mehrere schwebende Fenster: eigener Reiter, Browser zurückholen, Kugeln, Fokus der App darunter, Drehen. */
@RunWith(AndroidJUnit4::class)
class Runde18WindowsTest {
    private val ctx = TestUtil.context
    private val device = UiDevice.getInstance(TestUtil.instrumentation)
    private val elsewhere = By.text("Der Browser ist gerade in einem anderen Fenster offen.")

    private fun onMain(block: () -> Unit) = TestUtil.instrumentation.runOnMainSync(block)

    private fun newWindow() {
        val before = WindowFrame.all().size
        onMain { OverlayService.instance!!.perform(GestureAction.NEW_WINDOW) }
        TestUtil.eventually(15_000, "Fenster ${before + 1} offen") { WindowFrame.all().size == before + 1 }
        Thread.sleep(1500)
    }

    private fun focus() = TestUtil.shell("dumpsys window").lines().filter { "mCurrentFocus" in it }.joinToString()

    @Before fun start() {
        TestUtil.prepareScreen()
        TestUtil.grantOverlayAndNotifications()
        onMain {
            OverlayBus.windowTab = 0
            WindowPrefs.clearBounds(ctx)
        }
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        TestUtil.eventually(15_000, "Dienst läuft") { OverlayService.instance != null }
        Thread.sleep(1500)
    }

    @After fun stop() {
        device.setOrientationNatural()
        device.unfreezeRotation()
        onMain { OverlayService.instance?.closeAllWindows() }
        ctx.stopService(Intent(ctx, OverlayService::class.java))
    }

    @Test fun zweitesFensterUndZurueckholen() {
        newWindow()
        assertEquals("Ein Fenster zeigt den Browser selbst", 0, device.findObjects(elsewhere).size)
        newWindow()
        assertNotNull("Erstes Fenster sagt, wo der Browser ist", device.wait(Until.findObject(elsewhere), 10_000))
        TestUtil.screenshot("r18_9_zwei_fenster")
        // Das vordere Fenster schließen: Das erste bekommt den Browser von selbst zurück.
        device.findObjects(By.desc("Schließen")).maxByOrNull { it.visibleBounds.top }!!.click()
        TestUtil.eventually(10_000, "Hinweis ist weg") { device.findObjects(elsewhere).isEmpty() }
        TestUtil.screenshot("r18_9_zurueck")
    }

    @Test fun kugelnSindUnterscheidbar() {
        newWindow()
        newWindow()
        onMain { WindowFrame.all().forEach { it.minimize() } }
        TestUtil.eventually(10_000, "Zwei Kugeln mit Beschreibung") {
            device.findObjects(By.descStartsWith("Minimiertes Fenster")).map { it.contentDescription }.toSet().size == 2
        }
        TestUtil.screenshot("r18_9_kugeln")
    }

    @Test fun tippenAusserhalbGibtFokusAb() {
        newWindow()
        TestUtil.eventually(10_000, "Fenster hat den Fokus: ${focus()}") { "MainActivity" !in focus() }
        val lp = WindowFrame.all().single().layoutParams as android.view.WindowManager.LayoutParams
        // Knapp über dem Fenster liegt die App darunter.
        device.click(lp.x + lp.width / 2, lp.y - 20)
        TestUtil.eventually(10_000, "App darunter hat den Fokus") { "MainActivity" in focus() }
        device.click(lp.x + 40, lp.y + 40)
        TestUtil.eventually(10_000, "Fenster holt den Fokus zurück") { "MainActivity" !in focus() }
    }

    @Test fun nachDemDrehenImBild() {
        newWindow()
        val frame = WindowFrame.all().single()
        val lp = frame.layoutParams as android.view.WindowManager.LayoutParams
        val before = listOf(lp.x, lp.y, lp.width, lp.height)
        device.setOrientationLeft()
        TestUtil.eventually(10_000, "Fenster liegt quer in der freien Fläche") {
            val a = frame.area()
            a.width > a.height && lp.x >= a.left && lp.y >= a.top &&
                lp.x + lp.width <= a.right && lp.y + lp.height <= a.bottom
        }
        TestUtil.screenshot("r18_9_quer")
        device.setOrientationNatural()
        TestUtil.eventually(10_000, "Alte Lage ist zurück") { before == listOf(lp.x, lp.y, lp.width, lp.height) }
        assertTrue(frame.isAttachedToWindow)
    }
}
