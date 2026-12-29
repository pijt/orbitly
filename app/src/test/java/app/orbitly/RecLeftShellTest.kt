package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RecLeftShellTest {
    private val vol = "/storage/emulated/0"
    private val base = "$vol/Android/data"

    private fun split(bytes: ByteArray, chunk: Int): Pair<List<String>, Int> {
        val out = ArrayList<String>()
        val s = RecLeftPathSplitter { out += it }
        var i = 0
        while (i < bytes.size) { val n = minOf(chunk, bytes.size - i); s.write(bytes, i, n); i += n }
        return out to s.dropped
    }

    @Test fun namesWithLineBreaksAndUmlautsSurviveAnyChunking() {
        val names = listOf("/a/zeile\neins.jpg", "/a/ ü \t'\"\$(x).txt", "/b/\uD83D\uDE00")
        val bytes = names.joinToString("") { it + "\u0000" }.toByteArray()
        for (chunk in 1..bytes.size) assertEquals(names to 0, split(bytes, chunk))
    }

    @Test fun cutOffAndUnusablePathsAreNotReported() {
        assertEquals(listOf("/a") to 0, split("/a\u0000/b/halb".toByteArray(), 4))
        assertEquals(listOf("/gut") to 1, split(byteArrayOf(47, 0xC3.toByte(), 0) + "/gut\u0000".toByteArray(), 3))
        assertEquals(listOf("/gut") to 1, split(("/" + "x".repeat(20_000) + "\u0000/gut\u0000").toByteArray(), 1000))
    }

    @Test fun headStopsAtLimit() {
        val h = RecLeftHead(4)
        h.write(byteArrayOf(1, 2, 3))
        try { h.write(byteArrayOf(4, 5, 6)); fail() } catch (e: RecLeftEnough) { }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), h.bytes)
    }

    @Test fun statNeedsOneValidLinePerFile() {
        assertEquals(listOf(5L to 7000L, 0L to 0L), RecLeftShell.parseStat("5 7\n0 0\n", 2))
        for (bad in listOf("5 7\n", "5 7\nstat: x\n", "5 7\n-1 3\n", "5 7\n5 7 8\n", "5 7\n5 99999999999999\n")) {
            assertNull(bad, RecLeftShell.parseStat(bad, 2))
        }
    }

    @Test fun sameRulesAsTheFolderWalk() {
        fun place(rel: String) = RecLeftShell.classify(vol, base, "$base/$rel")?.place
        assertEquals(RecLeftPlace.TRASH_FOLDER, place("app/files/.trash/tief/a.jpg"))
        assertEquals(RecLeftPlace.THUMBNAIL, place("app/files/.thumbnails/klein/a.jpg"))
        assertEquals(RecLeftPlace.SYSTEM_TRASHED, place("app/.trashed-1700000000-a.jpg"))
        for (none in listOf("app/a.jpg", "app/.trash/.nomedia", "app/.trash/.thumbnails/a.jpg", "app/.trash/../a.jpg", "app/.thumbnails/.thumbdata3-1")) {
            assertNull(none, place(none))
        }
        assertNull(RecLeftShell.classify(vol, base, "/anderswo/.trash/a.jpg"))
        assertEquals("$base/app/.trash", RecLeftShell.classify(vol, base, "$base/app/.trash/x/.trash/a")!!.trashRoot)
    }

    @Test fun commandsOnlyReadAndKeepPathsAsArguments() {
        val odd = "$base/a; rm -rf b"
        val all = listOf(RecLeftShell.listCommand(odd), RecLeftShell.existingCommand(listOf(odd)), RecLeftShell.statCommand(listOf(odd)))
        for (c in all) {
            assertTrue(c[0] in setOf("find", "stat"))
            assertTrue(odd in c)
            assertTrue(c.none { it == "-delete" || it.startsWith("-exec") || it == "sh" })
        }
    }
}
