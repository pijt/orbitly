package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLibraryR3Test {
    private fun e(title: String, video: Boolean, w: Int = 0, h: Int = 0, size: Long = 0) =
        MediaEntry("u/$title", title, "Movies/", "Movies", 1000, 0, size, video, w, h)

    private fun v(vararg e: MediaEntry) = e.map { MediaItemView(it, false, 0f) }

    @Test fun kindFilter() {
        val l = v(e("a", true), e("b", false))
        assertEquals(1, MediaLibrary.filterKind(l, MediaKind.VIDEO).size)
        assertEquals("b", MediaLibrary.filterKind(l, MediaKind.AUDIO)[0].entry.title)
        assertEquals(2, MediaLibrary.filterKind(l, MediaKind.ALL).size)
    }

    @Test fun queryFilter() {
        val l = v(e("Urlaub Strand.mp4", true), e("Konzert.mp3", false))
        assertEquals(2, MediaLibrary.filterQuery(l, "  ").size)
        assertEquals(1, MediaLibrary.filterQuery(l, "strand urlaub").size)
        assertEquals(0, MediaLibrary.filterQuery(l, "xyz").size)
    }

    @Test fun foldersWithoutMatchesDisappear() {
        val f = MediaLibrary.group(listOf(e("a.mp4", true), e("b.mp3", false)), 0)
        assertEquals(1, MediaLibrary.filterFolders(f, MediaKind.AUDIO, "").size)
        assertTrue(MediaLibrary.filterFolders(f, MediaKind.ALL, "zzz").isEmpty())
    }

    @Test fun infoLine() {
        assertEquals("1920\u00d71080", MediaLibrary.resolutionLabel(1920, 1080))
        assertEquals("", MediaLibrary.resolutionLabel(0, 0))
        assertEquals("1,5 MB", MediaLibrary.formatSize(1_572_864))
        assertEquals("12,0 KB", MediaLibrary.formatSize(12 * 1024L))
        assertEquals("1920\u00d71080 \u00b7 1,5 MB", MediaLibrary.infoLine(e("a", true, 1920, 1080, 1_572_864)))
        assertEquals("", MediaLibrary.infoLine(e("a", false, 0, 0, -1)))
    }

    @Test fun permanentDenial() {
        assertTrue(MediaLibrary.permanentlyDenied(true, false, false))
        assertFalse(MediaLibrary.permanentlyDenied(true, false, true))
        assertFalse(MediaLibrary.permanentlyDenied(true, true, false))
        assertFalse(MediaLibrary.permanentlyDenied(false, false, false))
    }
}
