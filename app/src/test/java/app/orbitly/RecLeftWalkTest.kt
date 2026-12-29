package app.orbitly

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecLeftWalkTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun put(path: String, text: String = "x") = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun walk(
        limits: RecLeftLimits = RecLeftLimits(), cancelled: () -> Boolean = { false }, skip: (String) -> Boolean = { false },
    ): Pair<RecLeftWalk, Map<String, RecLeftPlace>> {
        val out = LinkedHashMap<String, RecLeftPlace>()
        val w = RecLeftWalk(limits, cancelled, skip, onVisit = {}, onEntry = { out[it.path.removePrefix(tmp.root.path + "/")] = it.place })
        w.walk(tmp.root.path)
        return w to out
    }

    @Test fun findsLeftoversOnly() {
        put("DCIM/a.jpg")
        put("DCIM/.trashed-1700000000-b.jpg")
        put("DCIM/.thumbnails/5.jpg")
        put("DCIM/.thumbnails/.thumbdata3-1")
        put("Music/.thumbnails/6.jpg")
        put("App/.trash/tief/c.txt")
        put("App/.trash/.thumbnails/d.jpg")
        put("App/.trash/.nomedia")
        put("App/.trash/leer.txt", "")
        put("Trash/sichtbar.txt")
        assertEquals(
            mapOf(
                "DCIM/.trashed-1700000000-b.jpg" to RecLeftPlace.SYSTEM_TRASHED,
                "DCIM/.thumbnails/5.jpg" to RecLeftPlace.THUMBNAIL,
                "DCIM/.thumbnails/.thumbdata3-1" to RecLeftPlace.THUMB_DATA,
                "App/.trash/tief/c.txt" to RecLeftPlace.TRASH_FOLDER,
            ).toSortedMap(),
            walk().second.toSortedMap(),
        )
    }

    @Test fun linksAreNeverFollowed() {
        val outside = Files.createTempDirectory("aussen").toFile()
        try {
            File(outside, "fremd.txt").writeText("x")
            put(".trash/echt.txt")
            Files.createSymbolicLink(File(tmp.root, ".trash/link").toPath(), outside.toPath())
            Files.createSymbolicLink(File(tmp.root, ".trash/kreis").toPath(), tmp.root.toPath())
            Files.createSymbolicLink(File(tmp.root, ".trash/datei.txt").toPath(), File(outside, "fremd.txt").toPath())
            assertEquals(setOf(".trash/echt.txt"), walk().second.keys)
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test fun skippedFoldersStayClosed() {
        put("Geheim/.trash/a.txt")
        put("Offen/.trash/b.txt")
        assertEquals(setOf("Offen/.trash/b.txt"), walk(skip = { it.endsWith("/Geheim") }).second.keys)
    }

    @Test fun limitsAreReported() {
        repeat(20) { put(".trash/$it.txt") }
        val (few, found) = walk(RecLeftLimits(maxEntries = 10))
        assertTrue(few.limited)
        assertTrue(found.size < 20)
        put("a/b/c/.trash/x.txt")
        val (flat, shallow) = walk(RecLeftLimits(maxDepth = 2))
        assertTrue(flat.limited)
        assertTrue("a/b/c/.trash/x.txt" !in shallow)
    }

    @Test fun cancelStops() {
        repeat(20) { put(".trash/$it.txt") }
        var asked = 0
        assertTrue(walk(cancelled = { ++asked > 5 }).second.size < 20)
    }

    @Test fun missingRootCountsAsUnreadable() {
        val w = RecLeftWalk(RecLeftLimits(), { false }, { false }, {}, {})
        w.walk(File(tmp.root, "fehlt").path)
        assertEquals(1, w.unreadableDirs)
    }
}
