package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Neue Seiten müssen ohne Absturz erscheinen. Fehlende Klassen werden übersprungen. */
@RunWith(AndroidJUnit4::class)
class NewScreensSmokeTest {

    private fun smoke(className: String, shot: String) {
        val cls = runCatching { Class.forName("app.orbitly.$className") }.getOrNull()
        assumeTrue("$className nicht vorhanden", cls != null && Activity::class.java.isAssignableFrom(cls))
        val intent = Intent(TestUtil.context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<Activity>(intent).use {
            Thread.sleep(1500)
            TestUtil.screenshot(shot)
        }
    }

    @Test
    fun videoPlayer() = smoke("VideoPlayerActivity", "10_videoplayer")

    @Test
    fun medienbibliothek() = smoke("MediaLibraryActivity", "11_medienbibliothek")

    @Test
    fun dateimanager() = smoke("FileManagerActivity", "12_dateimanager_neu")
}
