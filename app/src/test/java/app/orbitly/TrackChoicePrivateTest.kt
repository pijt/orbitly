package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Die gemerkte Spurwahl des Privat-Modus bleibt vom Normalbetrieb getrennt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackChoicePrivateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val key = "file:///r18/film.mkv"
    private val normal = SavedTracks(SavedTrack("de", "AAC", 0), null, subtitlesOff = true)
    private val hidden = SavedTracks(SavedTrack("en", "AC-3", 1), SavedTrack("en", null, 0), subtitlesOff = false)

    @Before fun setUp() { PrivateMode.leave() }

    @After fun tearDown() { PrivateMode.leave() }

    @Test fun getrennteSpeicher() {
        PlayerTracks.storeChoice(context, key, normal)
        PrivateMode.enter()
        assertNull("Privat beginnt leer", PlayerTracks.loadChoice(context, key))
        PlayerTracks.storeChoice(context, key, hidden)
        assertEquals(hidden, PlayerTracks.loadChoice(context, key))
        PrivateMode.leave()
        assertEquals(normal, PlayerTracks.loadChoice(context, key))
    }

    @Test fun privateWahlStehtNichtImNormalenSpeicher() {
        val other = "file:///r18/geheim.mkv"
        PrivateMode.enter()
        PlayerTracks.storeChoice(context, other, hidden)
        PrivateMode.leave()
        assertNull(PlayerTracks.loadChoice(context, other))
        val all = context.getSharedPreferences("track_prefs", Context.MODE_PRIVATE).all
        assertFalse(all.any { (k, v) -> "geheim" in k || "geheim" in v.toString() })
        assertFalse("kein Eintrag unter den Positionen", PlayerStore(context).allPositions().keys.any { "geheim" in it })
    }

    @Test fun privatenVerlaufLoeschenEntferntDieWahl() {
        PlayerTracks.storeChoice(context, key, normal)
        PrivateMode.enter()
        PlayerTracks.storeChoice(context, key, hidden)
        PrivateMode.clearHistory(context)
        assertNull(PlayerTracks.loadChoice(context, key))
        PrivateMode.leave()
        assertEquals(normal, PlayerTracks.loadChoice(context, key))
    }
}
