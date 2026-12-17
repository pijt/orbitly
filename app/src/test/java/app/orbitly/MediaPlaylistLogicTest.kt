package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaPlaylistLogicTest {
    private fun row(name: String, size: Long = 0, mod: Long = 0, dur: Long? = null, w: Int? = null, h: Int? = null) =
        PlaylistRow(FileItem(name, "/m/$name", false, size, mod), dur, w, h)

    private fun names(l: List<PlaylistRow>) = l.map { it.item.name }

    private val data = listOf(
        row("b.mp4", size = 30, mod = 3, dur = 60_000, w = 1920, h = 1080),
        row("A.mp3", size = 10, mod = 1, dur = 200_000),
        row("c.mkv", size = 20, mod = 2, dur = 30_000, w = 1080, h = 1920),
        row("d.mp4", size = 40, mod = 4),
    )

    @Test fun nameAscIgnoresCase() =
        assertEquals(listOf("A.mp3", "b.mp4", "c.mkv", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.NAME, true)))

    @Test fun nameDesc() =
        assertEquals(listOf("d.mp4", "c.mkv", "b.mp4", "A.mp3"), names(MediaPlaylistLogic.sort(data, PlaylistKey.NAME, false)))

    @Test fun dateAsc() =
        assertEquals(listOf("A.mp3", "c.mkv", "b.mp4", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.DATE, true)))

    @Test fun sizeDesc() =
        assertEquals(listOf("d.mp4", "b.mp4", "c.mkv", "A.mp3"), names(MediaPlaylistLogic.sort(data, PlaylistKey.SIZE, false)))

    @Test fun durationAscUnknownLastInBothDirections() {
        assertEquals(listOf("c.mkv", "b.mp4", "A.mp3", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.DURATION, true)))
        assertEquals(listOf("A.mp3", "b.mp4", "c.mkv", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.DURATION, false)))
    }

    @Test fun resolutionUnknownLast() {
        // gleiche Pixelzahl: Gleichstand nach Name
        assertEquals(listOf("b.mp4", "c.mkv", "A.mp3", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.RESOLUTION, true)))
    }

    @Test fun aspectAscPortraitBeforeLandscape() =
        assertEquals(listOf("c.mkv", "b.mp4", "A.mp3", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.ASPECT, true)))

    @Test fun typeAscByExtensionThenName() =
        assertEquals(listOf("c.mkv", "A.mp3", "b.mp4", "d.mp4"), names(MediaPlaylistLogic.sort(data, PlaylistKey.TYPE, true)))

    @Test fun moveUpAndDown() {
        val l = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), MediaPlaylistLogic.move(l, 1, -1))
        assertEquals(listOf("a", "c", "b"), MediaPlaylistLogic.move(l, 1, 1))
    }

    @Test fun moveOutsideKeepsList() {
        val l = listOf("a", "b", "c")
        assertEquals(l, MediaPlaylistLogic.move(l, 0, -1))
        assertEquals(l, MediaPlaylistLogic.move(l, 2, 1))
        assertEquals(l, MediaPlaylistLogic.move(l, 5, 1))
    }

    @Test fun removeOnlyFromList() {
        val l = listOf("a", "b", "c")
        assertEquals(listOf("a", "c"), MediaPlaylistLogic.remove(l, 1))
        assertEquals(l, MediaPlaylistLogic.remove(l, 3))
    }

    @Test fun aspectText() {
        assertEquals("16:9", MediaPlaylistLogic.aspectText(1920, 1080))
        assertEquals("9:16", MediaPlaylistLogic.aspectText(1080, 1920))
        assertEquals("2.39:1", MediaPlaylistLogic.aspectText(2390, 1000))
        assertNull(MediaPlaylistLogic.aspectText(null, 100))
        assertNull(MediaPlaylistLogic.aspectText(0, 100))
    }
}
