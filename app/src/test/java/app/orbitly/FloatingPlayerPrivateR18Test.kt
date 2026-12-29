package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Der schwebende Player merkt sich nach dem Privat-Modus nichts daraus. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FloatingPlayerPrivateR18Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val normal = listOf("file:///storage/emulated/0/Movies/a.mp4", "file:///storage/emulated/0/Movies/b.mp4")
    private val secret = listOf("file:///storage/emulated/0/Geheim/s.mp4", "file:///storage/emulated/0/Geheim/t.mp4")

    private fun stored() = context.getSharedPreferences("floating_player", Context.MODE_PRIVATE).all.toString()

    @Before fun setUp() {
        PrivateMode.leave()
        FloatingPlayerPrefs.saveLast(context, normal, 1)
    }

    @After fun tearDown() {
        PrivateMode.leave()
        FloatingPlayerPrefs.saveLast(context, emptyList(), 0)
    }

    @Test fun privateListeBleibtImPrivatModus() {
        PrivateMode.enter()
        assertTrue("normale Liste erscheint nicht im Privat-Modus", FloatingPlayerPrefs.lastList(context).isEmpty())
        FloatingPlayerPrefs.saveLast(context, secret, 0)
        FloatingPlayerPrefs.saveLastIndex(context, 1)
        assertEquals(secret, FloatingPlayerPrefs.lastList(context))
        assertEquals(1, FloatingPlayerPrefs.lastIndex(context))
        assertFalse("nichts Privates auf dem Gerät", stored().contains("Geheim"))

        PrivateMode.leave()
        assertEquals(normal, FloatingPlayerPrefs.lastList(context))
        assertEquals(1, FloatingPlayerPrefs.lastIndex(context))
        PrivateMode.enter()
        assertTrue("nach dem Beenden verworfen", FloatingPlayerPrefs.lastList(context).isEmpty())
    }

    @Test fun titelwechselNachModuswechselAendertFremdeListeNicht() {
        PrivateMode.enter()
        FloatingPlayerPrefs.saveLast(context, secret, 0)
        PrivateMode.leave()
        FloatingPlayerPrefs.saveLastIndex(context, 0, startedPrivate = true)
        assertEquals(1, FloatingPlayerPrefs.lastIndex(context))
    }
}
