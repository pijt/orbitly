package app.orbitly

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardWatcherTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clipboard get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @Before
    fun setUp() {
        ClipboardStore.init(context)
    }

    @Test
    fun normalerTextWirdGespeichert() {
        clipboard.setPrimaryClip(ClipData.newPlainText("t", "zq-watch-1"))
        assertEquals(ClipResult.STORED, ClipboardWatcher.readClip(context))
        assertEquals(1, ClipboardStore.query("zq-watch-1", 5).size)
    }

    @Test
    fun sensibleEintraegeWerdenNichtGespeichert() {
        val clip = ClipData.newPlainText("t", "zq-watch-geheim")
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(clip)
        assertEquals(ClipResult.SKIPPED, ClipboardWatcher.readClip(context))
        assertTrue(ClipboardStore.query("zq-watch-geheim", 5).isEmpty())
    }

    @Test
    fun leererTextWirdUebersprungen() {
        clipboard.setPrimaryClip(ClipData.newPlainText("t", "   "))
        assertEquals(ClipResult.SKIPPED, ClipboardWatcher.readClip(context))
    }

    @Test
    fun statusMeldetErfolg() {
        clipboard.setPrimaryClip(ClipData.newPlainText("t", "zq-watch-status"))
        ClipboardWatcher.readAndReport(context)
        assertTrue(ClipboardStore.status.startsWith("Zuletzt gespeichert"))
    }
}
