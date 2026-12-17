package app.orbitly

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JobMediaLogicTest {
    private fun spec(
        audioOnly: Boolean = false,
        hasVideo: Boolean = true,
        start: Long = 0,
        end: Long = 60_000,
        name: String = "urlaub.mov",
    ) = MediaExportSpec(
        Uri.parse("content://x/1"), name, hasVideo, 60_000, audioOnly, start, end, 720, false, 0, false, 2000,
    )

    @Test
    fun dateinamenWieImEditor() {
        assertEquals("urlaub_komprimiert.mp4", MediaJobLogic.outName(spec()))
        assertEquals("urlaub_audio.m4a", MediaJobLogic.outName(spec(audioOnly = true)))
        assertEquals("lied_gekuerzt.m4a", MediaJobLogic.outName(spec(audioOnly = true, hasVideo = false, name = "lied.mp3")))
        assertEquals("mp4", MediaJobLogic.extension(spec()))
        assertEquals("m4a", MediaJobLogic.extension(spec(audioOnly = true)))
        assertEquals("video/mp4", MediaJobLogic.mime(spec()))
        assertEquals("audio/mp4", MediaJobLogic.mime(spec(audioOnly = true)))
    }

    @Test
    fun ausschnittErkennung() {
        assertFalse(MediaJobLogic.isTrimmed(spec()))
        assertFalse(MediaJobLogic.isTrimmed(spec(end = 59_600)))
        assertTrue(MediaJobLogic.isTrimmed(spec(end = 59_000)))
        assertTrue(MediaJobLogic.isTrimmed(spec(start = 1000)))
    }

    @Test
    fun titel() {
        assertEquals("Komprimieren: urlaub.mov", MediaJobLogic.title(spec()))
        assertEquals("Komprimieren und Schneiden: urlaub.mov", MediaJobLogic.title(spec(start = 5000)))
        assertEquals("Audio extrahieren: urlaub.mov", MediaJobLogic.title(spec(audioOnly = true)))
        assertEquals("Audio schneiden: l.mp3", MediaJobLogic.title(spec(audioOnly = true, hasVideo = false, name = "l.mp3")))
    }

    @Test
    fun laufendeExportDateienBleibenImCache() {
        val dir = createTempDir()
        File(dir, "export_1.mp4").writeText("x")
        File(dir, "export_2.m4a").writeText("x")
        assertEquals(1, EditorLogic.cleanCache(dir, setOf("export_1.mp4")))
        assertEquals(listOf("export_1.mp4"), dir.list()!!.toList())
        dir.deleteRecursively()
    }
}
