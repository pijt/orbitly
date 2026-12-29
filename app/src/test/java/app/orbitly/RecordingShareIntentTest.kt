package app.orbitly

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** „Ansehen“ und „Teilen“ nach einer Aufnahme müssen genau die übergebene Datei meinen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecordingShareIntentTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val uri = Uri.parse("content://media/external/video/media/42")

    @Test
    fun ansehenOeffnetDieseDatei() {
        val intent = ScreenshotStore.viewVideoIntent(context, uri)
        assertEquals(uri, intent.data)
        assertEquals("video/mp4", intent.type)
        assertEquals(ViewerActivity::class.java.name, intent.component?.className)
    }

    @Test
    @Suppress("DEPRECATION")
    fun teilenGibtDieseDateiWeiter() {
        val chooser = ScreenshotStore.shareVideoIntent(uri)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
    }
}
