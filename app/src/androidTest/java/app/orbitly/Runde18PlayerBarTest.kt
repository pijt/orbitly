package app.orbitly

import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 18: Steuerleiste im Querformat (eine Knopfzeile, „Mehr“) und Wiedergabe-Knopf am Ende der Datei. */
@RunWith(AndroidJUnit4::class)
class Runde18PlayerBarTest {
    private val device: UiDevice = UiDevice.getInstance(TestUtil.instrumentation)

    private fun find(what: String, selector: BySelector): UiObject2 {
        val found = device.wait(Until.findObject(selector), 10_000)
        assertNotNull("$what ist zu sehen", found)
        return found
    }

    private fun <T> onMain(block: () -> T): T {
        var out: Result<T>? = null
        TestUtil.instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    @Test
    fun querformatHatEineKnopfzeileUndMehr() {
        val uri = MediaFixtures.mp4(TestUtil.context)
        assumeNotNull("Mini-MP4 konnte auf diesem Emulator nicht erzeugt werden", uri)
        TestUtil.prepareScreen()
        val intent = Intent(TestUtil.context, VideoPlayerActivity::class.java)
            .putParcelableArrayListExtra(VideoPlayerActivity.EXTRA_URIS, arrayListOf(uri!!))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<VideoPlayerActivity>(intent).use { sc ->
            // Das Video dauert 2 s; am Ende bleibt die Leiste stehen.
            TestUtil.eventually(30_000, "Video ist zu Ende") {
                onMain { VideoPlayerActivity.current?.player?.playbackState == androidx.media3.common.Player.STATE_ENDED }
            }
            sc.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            TestUtil.eventually(10_000, "Querformat") { device.displayWidth > device.displayHeight }

            val more = find("„Mehr“", By.desc("Mehr")).visibleBounds
            val play = find("„Wiedergabe“", By.desc("Wiedergabe")).visibleBounds
            val back = find("„Zurück“", By.desc("Zurück")).visibleBounds
            val line = find("Zeitleiste", By.desc("Zeitleiste")).visibleBounds
            TestUtil.screenshot("r18_30_player_quer")
            assertEquals("Wiedergabe und „Mehr“ in einer Zeile", play.centerY().toFloat(), more.centerY().toFloat(), 4f)
            assertEquals("Zurück und „Mehr“ in einer Zeile", back.centerY().toFloat(), more.centerY().toFloat(), 4f)
            assertTrue("Zeitleiste liegt darüber", line.centerY() < play.top)
            val min = 48 * TestUtil.context.resources.displayMetrics.density - 2
            for (b in listOf(more, play, back)) assertTrue("mindestens 48 dp: $b", b.width() >= min && b.height() >= min)

            find("„Mehr“", By.desc("Mehr")).click()
            find("Seitenverhältnis in „Mehr“", By.textStartsWith("Seitenverhältnis"))
            TestUtil.screenshot("r18_31_player_mehr")
            device.pressBack()
            assertTrue("Menü ist zu", device.wait(Until.gone(By.textStartsWith("Seitenverhältnis")), 5_000))

            // Am Ende startet „Wiedergabe“ von vorn.
            find("„Wiedergabe“", By.desc("Wiedergabe")).click()
            TestUtil.eventually(10_000, "Wiedergabe beginnt von vorn") {
                onMain { VideoPlayerActivity.current?.player?.playbackState != androidx.media3.common.Player.STATE_ENDED }
            }
        }
    }
}
