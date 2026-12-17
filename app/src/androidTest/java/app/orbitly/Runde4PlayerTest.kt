package app.orbitly

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 4: Videoplayer (Start, Pause, Suchen, Fehlerfall) und schwebender Player mit einem selbst erzeugten Mini-MP4. */
@RunWith(AndroidJUnit4::class)
class Runde4PlayerTest {

    private fun playerIntent(uri: Uri) =
        Intent(TestUtil.context, VideoPlayerActivity::class.java)
            .putParcelableArrayListExtra(VideoPlayerActivity.EXTRA_URIS, arrayListOf(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun <T> onMain(block: () -> T): T {
        var out: Result<T>? = null
        TestUtil.instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    @Test
    fun playerStartPauseUndSuchen() {
        val uri = MediaFixtures.mp4(TestUtil.context)
        assumeNotNull("Mini-MP4 konnte auf diesem Emulator nicht erzeugt werden", uri)
        ActivityScenario.launch<VideoPlayerActivity>(playerIntent(uri!!)).use { sc ->
            TestUtil.eventually(30_000, "Player spielt") {
                onMain { VideoPlayerActivity.current?.player?.isPlaying == true }
            }
            Thread.sleep(500)
            TestUtil.screenshot("r4_10_player_spielt")

            onMain { VideoPlayerActivity.current!!.player.pause() }
            TestUtil.eventually(5_000, "Player pausiert") {
                onMain { VideoPlayerActivity.current?.player?.isPlaying == false }
            }
            TestUtil.screenshot("r4_11_player_pause")

            onMain { VideoPlayerActivity.current!!.player.seekTo(1_000) }
            TestUtil.eventually(10_000, "Suchen auf etwa 1 s") {
                onMain { (VideoPlayerActivity.current?.player?.currentPosition ?: 0L) >= 900L }
            }
            Thread.sleep(500)
            TestUtil.screenshot("r4_12_player_gesucht")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun playerMeldetFehlerBeiKaputterDatei() {
        val uri = MediaFixtures.brokenMp4(TestUtil.context)
        ActivityScenario.launch<VideoPlayerActivity>(playerIntent(uri)).use { sc ->
            TestUtil.eventually(30_000, "Player meldet einen Fehler") {
                onMain { VideoPlayerActivity.current?.player?.playerError != null }
            }
            Thread.sleep(800)
            // Der Fehlerdialog ist ein Systemdialog (kein Compose): nur Bild und "kein Absturz".
            TestUtil.screenshot("r4_13_player_fehler")
            assertTrue("Activity ist nach dem Fehler noch da", sc.state.isAtLeast(Lifecycle.State.STARTED))
        }
    }

    @Test
    fun schwebenderPlayerStartetUndWirdGeschlossen() {
        val uri = MediaFixtures.mp4(TestUtil.context)
        assumeNotNull("Mini-MP4 konnte auf diesem Emulator nicht erzeugt werden", uri)
        TestUtil.grantOverlayAndNotifications()
        try {
            var shown = false
            TestUtil.instrumentation.runOnMainSync { shown = FloatingPlayer.show(TestUtil.context, listOf(uri!!)) }
            assertTrue("Schwebender Player wird angezeigt", shown)
            TestUtil.eventually(15_000, "Overlay-Fenster erscheint") { TestUtil.windowMentions() > 0 && FloatingPlayer.isShowing }
            Thread.sleep(2500)
            TestUtil.screenshot("r4_14_schwebender_player")
        } finally {
            TestUtil.instrumentation.runOnMainSync { FloatingPlayer.close() }
        }
        assertTrue(!FloatingPlayer.isShowing)
        TestUtil.screenshot("r4_15_schwebender_player_zu")
    }
}
