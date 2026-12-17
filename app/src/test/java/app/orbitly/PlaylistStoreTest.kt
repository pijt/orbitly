package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Prüft nur Logik und Textdateien in einem temporären Ordner; keine Mediendateien, kein Player, keine Oberfläche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val a = listOf("/m/a.mp4", "/m/ä b.mp3")

    @Test fun saveAddsAndOverwritesCaseInsensitive() {
        val one = PlaylistStoreLogic.save(emptyList(), "  Abend  ", a).lists
        assertEquals(listOf("Abend"), one.map { it.name })
        val two = PlaylistStoreLogic.save(one, "abend", listOf("/m/x.mp4")).lists
        assertEquals(1, two.size)
        assertEquals(listOf("/m/x.mp4"), two[0].paths)
    }

    @Test fun saveRejectsBlankName() {
        val r = PlaylistStoreLogic.save(emptyList(), "   ", a)
        assertNotNull(r.error)
        assertEquals(emptyList<SavedPlaylist>(), r.lists)
    }

    @Test fun renameAndConflicts() {
        val l = PlaylistStoreLogic.save(PlaylistStoreLogic.save(emptyList(), "A", a).lists, "B", a).lists
        assertEquals(listOf("C", "B"), PlaylistStoreLogic.rename(l, "A", "C").lists.map { it.name })
        assertNotNull(PlaylistStoreLogic.rename(l, "A", "b").error)
        assertNotNull(PlaylistStoreLogic.rename(l, "A", " ").error)
        assertNotNull(PlaylistStoreLogic.rename(l, "Z", "Y").error)
        assertNull(PlaylistStoreLogic.rename(l, "A", "a").error)
    }

    @Test fun deleteRemovesOnlyThatList() {
        val l = PlaylistStoreLogic.save(PlaylistStoreLogic.save(emptyList(), "A", a).lists, "B", a).lists
        assertEquals(listOf("B"), PlaylistStoreLogic.delete(l, "A").map { it.name })
    }

    @Test fun jsonRoundTripKeepsOrderAndUmlauts() {
        val l = listOf(SavedPlaylist("Größe", a), SavedPlaylist("Leer", emptyList()))
        assertEquals(l, PlaylistStoreLogic.fromJson(PlaylistStoreLogic.toJson(l)))
    }

    @Test fun brokenJsonGivesEmptyList() {
        assertEquals(emptyList<SavedPlaylist>(), PlaylistStoreLogic.fromJson("{kaputt"))
        assertEquals(emptyList<SavedPlaylist>(), PlaylistStoreLogic.fromJson(""))
    }

    @Test fun m3uRoundTrip() {
        val text = PlaylistStoreLogic.toM3u(a)
        assertEquals("#EXTM3U\n#EXTINF:-1,a.mp4\n/m/a.mp4\n#EXTINF:-1,ä b.mp3\n/m/ä b.mp3\n", text)
        assertEquals(M3uImport(a, 0), PlaylistStoreLogic.parseM3u(text))
    }

    @Test fun parseHandlesBomCrlfFileUrisAndSkips() {
        val text = "﻿#EXTM3U\r\n\r\n#EXTINF:1,x\r\n/m/a.mp4\r\nfile:///m/a%20b.mp3\r\nhttp://x/y.m3u8\r\nrel/c.mp4\r\n"
        val r = PlaylistStoreLogic.parseM3u(text)
        assertEquals(listOf("/m/a.mp4", "/m/a b.mp3"), r.paths)
        assertEquals(2, r.skipped)
    }

    @Test fun parseResolvesRelativeWithBaseDir() {
        assertEquals(listOf("/m/rel/c.mp4"), PlaylistStoreLogic.parseM3u("rel/c.mp4\n", baseDir = "/m/").paths)
    }

    @Test fun exportFileNameIsSafe() {
        assertEquals("a_b.m3u8", PlaylistStoreLogic.exportFileName("a/b"))
        assertEquals("Wiedergabeliste.m3u8", PlaylistStoreLogic.exportFileName(" "))
    }

    @Test fun storePersistsAcrossInstances() {
        val f = tmp.newFile("playlists.json")
        f.delete()
        val s1 = PlaylistStore(f)
        assertEquals(emptyList<SavedPlaylist>(), s1.load())
        assertNull(s1.save("A", a))
        assertNull(s1.save("B", listOf("/m/x.mp4")))
        assertNotNull(s1.rename("A", "B"))
        assertNull(s1.rename("A", "C"))
        s1.delete("B")
        assertEquals(listOf(SavedPlaylist("C", a)), PlaylistStore(f).load())
    }
}
