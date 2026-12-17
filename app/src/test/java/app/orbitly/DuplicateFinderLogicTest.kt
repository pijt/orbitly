package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class DuplicateFinderLogicTest {
    private fun c(
        name: String,
        size: Long = 100,
        mod: Long = 0,
        dur: Long? = null,
        w: Int? = null,
        h: Int? = null,
        dir: String = "/x",
    ) = DupCandidate(FileItem(name, "$dir/$name", false, size, mod), dur, w, h)

    private fun names(groups: List<List<DupCandidate>>) = groups.map { g -> g.map { it.item.name } }

    @Test fun normalizeName() {
        assertEquals("film", DuplicateFinderLogic.normalizeName("Film.MP4"))
        assertEquals("film", DuplicateFinderLogic.normalizeName("Film (1).mp4"))
        assertEquals("film", DuplicateFinderLogic.normalizeName("film_copy.mp4"))
        assertEquals("film", DuplicateFinderLogic.normalizeName("Film (2)_copy (1).mkv"))
        assertEquals("film (a)", DuplicateFinderLogic.normalizeName("film (a).mp4"))
        assertEquals(".hidden", DuplicateFinderLogic.normalizeName(".hidden"))
    }

    @Test fun noCriteriaNoGroups() {
        assertEquals(emptyList<List<DupCandidate>>(), DuplicateFinderLogic.group(listOf(c("a"), c("b")), DupCriteria()))
    }

    @Test fun sizeOnly() {
        val g = DuplicateFinderLogic.group(listOf(c("a", 1), c("b", 1), c("c", 2)), DupCriteria(size = true))
        assertEquals(listOf(listOf("a", "b")), names(g))
    }

    @Test fun criteriaAreAnded() {
        val list = listOf(c("a.mp4", 1), c("b.mp4", 1), c("c.mkv", 1))
        assertEquals(listOf(listOf("a.mp4", "b.mp4", "c.mkv")), names(DuplicateFinderLogic.group(list, DupCriteria(size = true))))
        assertEquals(
            listOf(listOf("a.mp4", "b.mp4")),
            names(DuplicateFinderLogic.group(list, DupCriteria(size = true, extension = true))),
        )
    }

    @Test fun similarName() {
        val list = listOf(c("Film.mp4", 1), c("film (1).mkv", 2), c("Film_copy.avi", 3), c("Other.mp4", 4))
        assertEquals(
            listOf(listOf("film (1).mkv", "Film.mp4", "Film_copy.avi")),
            names(DuplicateFinderLogic.group(list, DupCriteria(name = true))),
        )
    }

    @Test fun durationToleranceZeroIsExact() {
        val list = listOf(c("a", dur = 60_000), c("b", dur = 60_000), c("c", dur = 61_000))
        assertEquals(listOf(listOf("a", "b")), names(DuplicateFinderLogic.group(list, DupCriteria(duration = true))))
    }

    @Test fun durationToleranceSeconds() {
        val list = listOf(c("a", dur = 60_000), c("b", dur = 61_000), c("c", dur = 62_500), c("d", dur = 90_000))
        val g = DuplicateFinderLogic.group(list, DupCriteria(duration = true, durationToleranceSec = 1))
        assertEquals(listOf(listOf("a", "b")), names(g))
        val g2 = DuplicateFinderLogic.group(list, DupCriteria(duration = true, durationToleranceSec = 2))
        assertEquals(listOf(listOf("a", "b", "c")), names(g2))
    }

    @Test fun unknownDurationLeftOut() {
        val list = listOf(c("a", dur = null), c("b", dur = null))
        assertEquals(emptyList<List<DupCandidate>>(), DuplicateFinderLogic.group(list, DupCriteria(duration = true)))
    }

    @Test fun resolutionAndAspect() {
        val list = listOf(
            c("a", w = 1920, h = 1080), c("b", w = 1920, h = 1080), c("c", w = 1280, h = 720), c("d", w = 640, h = 360),
        )
        assertEquals(listOf(listOf("a", "b")), names(DuplicateFinderLogic.group(list, DupCriteria(resolution = true))))
        assertEquals(
            listOf(listOf("a", "b", "c", "d")),
            names(DuplicateFinderLogic.group(list, DupCriteria(aspect = true))),
        )
        assertEquals(
            listOf(listOf("a", "b")),
            names(DuplicateFinderLogic.group(list, DupCriteria(aspect = true, resolution = true))),
        )
    }

    @Test fun checksumImpliesSizeAndSplitsByHash() {
        val list = listOf(c("a", 5), c("b", 5), c("c", 5), c("d", 7), c("e", 7))
        val hashes = mapOf("a" to "h1", "b" to "h1", "c" to "h2", "d" to "h3", "e" to "h4")
        val hashed = ArrayList<String>()
        val g = DuplicateFinderLogic.group(list, DupCriteria(checksum = true)) { hashed += it.item.name; hashes[it.item.name] }
        assertEquals(listOf(listOf("a", "b")), names(g))
        assertEquals(5, hashed.size)
    }

    @Test fun checksumOnlyForSameSize() {
        val list = listOf(c("a", 1), c("b", 2), c("c", 3), c("d", 3))
        val hashed = ArrayList<String>()
        DuplicateFinderLogic.group(list, DupCriteria(checksum = true)) { hashed += it.item.name; "x" }
        assertEquals(listOf("c", "d"), hashed.sorted())
        assertEquals(2, DuplicateFinderLogic.hashCount(DuplicateFinderLogic.preGroups(list, DupCriteria(checksum = true))))
    }

    @Test fun unreadableFileDropsOutOfChecksumGroup() {
        val list = listOf(c("a", 5), c("b", 5))
        val g = DuplicateFinderLogic.group(list, DupCriteria(checksum = true)) { if (it.item.name == "a") null else "h" }
        assertTrue(g.isEmpty())
    }

    @Test fun biggestGroupFirst() {
        val list = listOf(c("a", 1), c("b", 1), c("c", 2), c("d", 2), c("e", 2))
        assertEquals(listOf(listOf("c", "d", "e"), listOf("a", "b")), names(DuplicateFinderLogic.group(list, DupCriteria(size = true))))
    }

    @Test fun keepSuggestions() {
        val g = listOf(c("old", size = 5, mod = 1), c("mid", size = 9, mod = 2), c("new", size = 7, mod = 3))
        assertEquals(setOf("/x/mid", "/x/new"), DuplicateFinderLogic.markKeepOldest(g))
        assertEquals(setOf("/x/old", "/x/mid"), DuplicateFinderLogic.markKeepNewest(g))
        assertEquals(setOf("/x/old", "/x/new"), DuplicateFinderLogic.markKeepLargest(g))
    }

    @Test fun keepTieKeepsSmallestPath() {
        val g = listOf(c("b", size = 5, mod = 1), c("a", size = 5, mod = 1))
        assertEquals(setOf("/x/b"), DuplicateFinderLogic.markKeepOldest(g))
    }

    @Test fun sha256KnownValue() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DuplicateFinderLogic.sha256(ByteArrayInputStream("abc".toByteArray())),
        )
    }

    @Test fun collectRespectsRecursiveFlag() {
        val root = java.nio.file.Files.createTempDirectory("dup").toFile()
        try {
            File(root, "a.txt").writeText("1")
            val sub = File(root, "sub").apply { mkdir() }
            File(sub, "b.txt").writeText("22")
            val entries = listOf(
                FileItem("a.txt", File(root, "a.txt").path, false, 1, 0),
                FileItem("sub", sub.path, true, 0, 0),
            )
            assertEquals(listOf("a.txt"), DuplicateFinderLogic.collect(entries, false).map { it.name })
            assertEquals(listOf("a.txt", "b.txt"), DuplicateFinderLogic.collect(entries, true).map { it.name }.sorted())
        } finally {
            root.deleteRecursively()
        }
    }
}
