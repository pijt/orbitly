package app.orbitly

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 18: „Zurück“ im Player mit ein- und ausgeschalteter Hintergrundwiedergabe. */
@RunWith(AndroidJUnit4::class)
class Runde18PlayerTest {
    private val ctx get() = TestUtil.context
    private var backgroundBefore = false
    private lateinit var endBefore: EndBehavior

    private fun <T> onMain(block: () -> T): T {
        var out: Result<T>? = null
        TestUtil.instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    @Before fun setUp() {
        TestUtil.grantOverlayAndNotifications()
        backgroundBefore = PlayerStore(ctx).backgroundAudio
        endBefore = PlayerSettings.endBehavior(ctx)
        // Der Testton dauert nur eine Sekunde: wiederholen, damit die Wiedergabe nicht von selbst endet.
        PlayerSettings.setEndBehavior(ctx, EndBehavior.LOOP_ONE)
    }

    @After fun tearDown() {
        PlaybackService.stop(ctx)
        PlayerStore(ctx).backgroundAudio = backgroundBefore
        PlayerSettings.setEndBehavior(ctx, endBefore)
        TestUtil.eventually(10_000, "Kein Player bleibt übrig") {
            PlaybackService.stop(ctx)
            onMain { VideoPlayerActivity.current?.owner?.finish(); VideoPlayerActivity.current == null }
        }
    }

    private fun intent(uri: Uri?) = Intent(ctx, VideoPlayerActivity::class.java)
        .also { i -> if (uri != null) i.putParcelableArrayListExtra(VideoPlayerActivity.EXTRA_URIS, arrayListOf(uri)) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun playThenBack(background: Boolean): PlayerEngine {
        PlayerStore(ctx).backgroundAudio = background
        val sc = ActivityScenario.launch<VideoPlayerActivity>(intent(MediaFixtures.wav(ctx)))
        TestUtil.eventually(30_000, "Player spielt") { onMain { VideoPlayerActivity.current?.player?.isPlaying == true } }
        val engine = onMain { VideoPlayerActivity.current!! }
        sc.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        TestUtil.eventually(20_000, "Player-Fenster ist zu") { sc.state == Lifecycle.State.DESTROYED }
        return engine
    }

    @Test fun mitOptionSpieltDerTonNachZurueckWeiterUndLaesstSichUebernehmen() {
        val engine = playThenBack(background = true)
        assertSame("Derselbe Player bleibt", engine, onMain { VideoPlayerActivity.current })
        assertTrue("Kein Fenster besitzt ihn", onMain { engine.owner == null })
        TestUtil.eventually(10_000, "Ton läuft weiter") { onMain { engine.player.isPlaying } }

        // Steuerung wie in der Benachrichtigung.
        ctx.startService(Intent(ctx, PlaybackService::class.java).setAction(PlaybackLogic.ACTION_PLAY_PAUSE))
        TestUtil.eventually(10_000, "Pause über den Dienst") { onMain { !engine.player.playWhenReady } }
        ctx.startService(Intent(ctx, PlaybackService::class.java).setAction(PlaybackLogic.ACTION_PLAY_PAUSE))
        TestUtil.eventually(10_000, "Weiter über den Dienst") { onMain { engine.player.isPlaying } }

        // Erneutes Öffnen ohne Datei, wie über Mini-Player und Benachrichtigung.
        ctx.startActivity(intent(null))
        TestUtil.eventually(20_000, "Neues Fenster übernimmt") { onMain { engine.owner != null } }
        assertSame(engine, onMain { VideoPlayerActivity.current })
        TestUtil.eventually(10_000, "Ton läuft noch") { onMain { engine.player.isPlaying } }
        assertNotNull(onMain { engine.player.currentMediaItem })
        TestUtil.screenshot("r18_2_player_uebernommen")
    }

    @Test fun ohneOptionEndetDerTonMitZurueck() {
        playThenBack(background = false)
        TestUtil.eventually(10_000, "Player ist freigegeben") { onMain { VideoPlayerActivity.current == null } }
    }
}
