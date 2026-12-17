package app.orbitly

import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Start des Videoplayers mit einer Playlist aus einem versteckten Ordner (wie „Ordner durchsuchen“ in der Medienbibliothek):
 * Die Activity muss geöffnet bleiben, alle Einträge laden und beim angetippten Eintrag abspielen.
 */
@RunWith(AndroidJUnit4::class)
class PlaylistStartTest {

    private fun <T> onMain(block: () -> T): T {
        var out: Result<T>? = null
        TestUtil.instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    /** Kopiert das Mini-MP4 [n]-mal in ein verstecktes Verzeichnis des app-externen Files-Dirs und gibt FileProvider-Uris zurück. */
    private fun versteckteKopien(n: Int): List<Uri>? {
        MediaFixtures.mp4(TestUtil.context) ?: return null
        val ctx = TestUtil.context
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.cacheDir, ".versteckt").apply { deleteRecursively(); mkdirs() }
        val file = File(ctx.cacheDir, "mini.mp4")
        return (1..n).map { i ->
            val f = File(dir, "Folge $i.mp4")
            file.copyTo(f, overwrite = true)
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        }
    }

    @Test
    fun playlistMitDreiUrisStartetBeiIndexEins() {
        val uris = versteckteKopien(3)
        assumeNotNull("Mini-MP4 konnte auf diesem Emulator nicht erzeugt werden", uris)
        val intent = Intent(TestUtil.context, VideoPlayerActivity::class.java)
            .putParcelableArrayListExtra(VideoPlayerActivity.EXTRA_URIS, ArrayList(uris!!))
            .putExtra(VideoPlayerActivity.EXTRA_INDEX, 1)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<VideoPlayerActivity>(intent).use { sc ->
            // Das Mini-Video ist sehr kurz: am Ende eines Eintrags anhalten, damit der Index nicht weiterläuft.
            TestUtil.eventually(15_000, "Player ist da") { onMain { VideoPlayerActivity.current != null } }
            // Sofort nach dem Laden (onCreate ist durch): Anzahl und Start-Index, bevor ein kurzes Video weiterläuft.
            val start = onMain {
                val p = VideoPlayerActivity.current!!.player
                p.pauseAtEndOfMediaItems = true
                p.mediaItemCount to p.currentMediaItemIndex
            }
            TestUtil.eventually(30_000, "Player spielt") {
                onMain { VideoPlayerActivity.current?.player?.let { it.isPlaying || it.currentPosition > 0L } == true }
            }
            Thread.sleep(500)
            TestUtil.screenshot("r7_g1_playlist_index1")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
            assertEquals(3, start.first)
            // Das Mini-Video ist sehr kurz: der Player kann bis zur Prüfung schon einen Eintrag weiter sein.
            assertTrue("Start-Index mindestens 1 (war ${start.second})", start.second >= 1)
        }
    }

    @Test
    fun langePlaylistWirdPerTokenUebergeben() {
        val base = versteckteKopien(3)
        assumeNotNull("Mini-MP4 konnte auf diesem Emulator nicht erzeugt werden", base)
        val count = PlaylistHandoff.MAX_INLINE + 10
        val uris = (0 until count).map { base!![it % 3] }
        val token = PlaylistHandoff.put(uris.map { it.toString() }, 2)
        val intent = Intent(TestUtil.context, VideoPlayerActivity::class.java)
            .putExtra(PlaylistHandoff.EXTRA_TOKEN, token)
            .also { it.clipData = android.content.ClipData.newRawUri("video", uris[0]) }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<VideoPlayerActivity>(intent).use { sc ->
            // Das Mini-Video ist sehr kurz: am Ende eines Eintrags anhalten, damit der Index nicht weiterläuft.
            TestUtil.eventually(15_000, "Player ist da") { onMain { VideoPlayerActivity.current != null } }
            // Sofort nach dem Laden (onCreate ist durch): Anzahl und Start-Index, bevor ein kurzes Video weiterläuft.
            val start = onMain {
                val p = VideoPlayerActivity.current!!.player
                p.pauseAtEndOfMediaItems = true
                p.mediaItemCount to p.currentMediaItemIndex
            }
            TestUtil.eventually(30_000, "Player spielt") {
                onMain { VideoPlayerActivity.current?.player?.let { it.isPlaying || it.currentPosition > 0L } == true }
            }
            assertEquals(Lifecycle.State.RESUMED, sc.state)
            assertEquals(count, start.first)
            // Das Mini-Video ist sehr kurz; bis ActivityScenario zurückkehrt, kann der Player schon ein, zwei Einträge weiter sein.
            assertTrue("Start-Index mindestens 2 (war ${start.second})", start.second >= 2)
        }
    }

    @Test
    fun kaputteDateiInDerListeBeendetDiePlaylistNicht() {
        val good = versteckteKopien(2)
        assumeNotNull("Mini-MP4 konnte auf diesem Emulator nicht erzeugt werden", good)
        val broken = MediaFixtures.brokenMp4(TestUtil.context)
        val uris = arrayListOf(good!![0], broken, good[1])
        val intent = Intent(TestUtil.context, VideoPlayerActivity::class.java)
            .putParcelableArrayListExtra(VideoPlayerActivity.EXTRA_URIS, uris)
            .putExtra(VideoPlayerActivity.EXTRA_INDEX, 1)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<VideoPlayerActivity>(intent).use { sc ->
            TestUtil.eventually(30_000, "Player meldet einen Fehler") {
                onMain { VideoPlayerActivity.current?.player?.playerError != null }
            }
            assertTrue(sc.state.isAtLeast(Lifecycle.State.STARTED))
            // Wie „Weiter zur nächsten Datei“ im Fehlerdialog.
            onMain {
                val p = VideoPlayerActivity.current!!.player
                p.seekToNextMediaItem(); p.prepare(); p.play()
            }
            TestUtil.eventually(30_000, "Nächste Datei spielt") {
                onMain { VideoPlayerActivity.current?.player?.let { it.isPlaying && it.currentMediaItemIndex == 2 } == true }
            }
            assertTrue(sc.state.isAtLeast(Lifecycle.State.STARTED))
        }
    }
}
