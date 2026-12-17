package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DupSimilarLogicTest {
    private fun f(name: String, dir: String = "/x", isDir: Boolean = false) =
        FileItem(name, "$dir/$name", isDir, 10, 0)

    private fun c(name: String) = DupCandidate(f(name), null, null, null)

    @Test fun filterPhotos() {
        val files = listOf(f("a.jpg"), f("b.mp4"), f("c.mp3"), f("d.PNG"), f("e.txt"), f("dir.jpg", isDir = true))
        assertEquals(listOf("a.jpg", "d.PNG"), DupSimilarLogic.filterForMode(files, DupMode.PHOTOS).map { it.name })
    }

    @Test fun filterVideosAndMusic() {
        val files = listOf(f("a.jpg"), f("b.mkv"), f("c.flac"), f("d.mov"))
        assertEquals(listOf("b.mkv", "d.mov"), DupSimilarLogic.filterForMode(files, DupMode.VIDEOS).map { it.name })
        assertEquals(listOf("c.flac"), DupSimilarLogic.filterForMode(files, DupMode.MUSIC).map { it.name })
    }

    @Test fun filterExactKeepsAll() {
        val files = listOf(f("a.jpg"), f("b.txt"))
        assertEquals(files, DupSimilarLogic.filterForMode(files, DupMode.EXACT))
    }

    @Test fun offsetText() {
        assertEquals("beginnt bei 12:30 im längeren Video", DupSimilarLogic.offsetText(mapOf("/x/a.mp4" to 750), "/x/a.mp4"))
        assertEquals("beginnt bei 1:01:05 im längeren Video", DupSimilarLogic.offsetText(mapOf("/x/a.mp4" to 3665), "/x/a.mp4"))
        assertNull(DupSimilarLogic.offsetText(mapOf("/x/a.mp4" to 750), "/x/b.mp4"))
    }

    @Test fun settingsLimits() {
        val s = DupSimilarSettings()
        assertEquals(90, s.photoPercent)
        assertEquals(70, s.videoPercent)
        assertEquals(DupFrameMode.FIXED, s.frameMode)
        assertEquals(70, s.withPhotoPercent(10).photoPercent)
        assertEquals(100, s.withPhotoPercent(130).photoPercent)
        assertEquals(50, s.withVideoPercent(0).videoPercent)
        assertEquals(0, s.withToleranceSec(-3).toleranceSec)
    }

    @Test fun progress() {
        assertEquals("3 von 10", DupSimilarLogic.progressText(3, 10))
        assertEquals(0f, DupSimilarLogic.progressFraction(1, 0), 0f)
        assertEquals(0.5f, DupSimilarLogic.progressFraction(5, 10), 0f)
    }

    @Test fun titles() {
        val g = DupResultGroup(listOf(c("a.jpg"), c("b.jpg")), percent = 93)
        assertEquals("Gruppe 1: 2 Dateien, 93 % ähnlich", DupSimilarLogic.groupTitle(0, g))
        assertEquals("Gruppe 2: 2 Dateien", DupSimilarLogic.groupTitle(1, g.copy(percent = null)))
    }

    @Test fun pruneDropsSmallGroups() {
        val g1 = DupResultGroup(listOf(c("a.mp4"), c("b.mp4"), c("c.mp4")), 80, mapOf("/x/c.mp4" to 5))
        val g2 = DupResultGroup(listOf(c("d.mp4"), c("e.mp4")), 90)
        val out = DupSimilarLogic.prune(listOf(g1, g2)) { it != "/x/c.mp4" && it != "/x/e.mp4" }
        assertEquals(1, out.size)
        assertEquals(listOf("a.mp4", "b.mp4"), out[0].candidates.map { it.item.name })
        assertEquals(emptyMap<String, Int>(), out[0].offsetsSec)
    }

    @Test fun comparePair() {
        val g = DupResultGroup(listOf(c("a.jpg"), c("b.jpg"), c("c.jpg")))
        val p = DupSimilarLogic.comparePair(setOf("/x/c.jpg", "/x/a.jpg"), listOf(g))!!
        assertEquals("a.jpg", p.first.name)
        assertEquals("c.jpg", p.second.name)
        assertNull(DupSimilarLogic.comparePair(setOf("/x/a.jpg"), listOf(g)))
        assertNull(DupSimilarLogic.comparePair(setOf("/x/a.jpg", "/x/zz.jpg"), listOf(g)))
    }

    @Test fun framePositions() {
        assertEquals(listOf(0L, 5000L, 9999L), DupSimilarLogic.framePositionsMs(10000))
        assertEquals(listOf(0L), DupSimilarLogic.framePositionsMs(null))
        assertEquals(listOf(0L), DupSimilarLogic.framePositionsMs(0))
    }

    @Test fun details() {
        assertEquals(listOf("1 MB", "1:05", "1920×1080"), DupSimilarLogic.detailParts("1 MB", 65000, 1920, 1080))
        assertEquals(listOf("1 MB"), DupSimilarLogic.detailParts("1 MB", null, null, 1080))
    }

    private fun cd(name: String, size: Long = 10, mod: Long = 0, dur: Long? = null, w: Int? = null, h: Int? = null) =
        DupCandidate(FileItem(name, "/x/$name", false, size, mod), dur, w, h)

    private fun grp(vararg cs: DupCandidate, pct: Int? = null) = DupResultGroup(cs.toList(), pct)

    private fun firstNames(gs: List<DupResultGroup>) = gs.map { it.candidates.first().item.name }

    @Test fun sortKeysPerMode() {
        assertTrue(DupSortKey.SIMILARITY !in DupSort.keysFor(DupMode.EXACT))
        assertTrue(DupSortKey.SIMILARITY in DupSort.keysFor(DupMode.PHOTOS))
        assertEquals(9, DupSort.keysFor(DupMode.EXACT).size)
    }

    @Test fun sortBySimilarityNullsLast() {
        val gs = listOf(grp(cd("a"), cd("b"), pct = 80), grp(cd("c"), cd("d")), grp(cd("e"), cd("f"), pct = 95))
        assertEquals(listOf("e", "a", "c"), firstNames(DupSort.sortGroups(gs, DupSortKey.SIMILARITY, false)))
        assertEquals(listOf("a", "e", "c"), firstNames(DupSort.sortGroups(gs, DupSortKey.SIMILARITY, true)))
    }

    @Test fun sortBySizesAndSavings() {
        val g1 = grp(cd("a", 100), cd("b", 100))
        val g2 = grp(cd("c", 300), cd("d", 10), cd("e", 10))
        assertEquals(listOf("c", "a"), firstNames(DupSort.sortGroups(listOf(g1, g2), DupSortKey.FILE_SIZE, false)))
        assertEquals(listOf("c", "a"), firstNames(DupSort.sortGroups(listOf(g1, g2), DupSortKey.GROUP_SIZE, false)))
        // Ersparnis: g1 = 100, g2 = 20
        assertEquals(listOf("a", "c"), firstNames(DupSort.sortGroups(listOf(g2, g1), DupSortKey.SAVINGS, false)))
    }

    @Test fun sortByDurationResolutionAspect() {
        val g1 = grp(cd("a", dur = 1000, w = 100, h = 100), cd("b"))
        val g2 = grp(cd("c", dur = 5000, w = 200, h = 100), cd("d"))
        val g3 = grp(cd("e"), cd("f"))
        assertEquals(listOf("c", "a", "e"), firstNames(DupSort.sortGroups(listOf(g3, g1, g2), DupSortKey.DURATION, false)))
        assertEquals(listOf("a", "c", "e"), firstNames(DupSort.sortGroups(listOf(g3, g2, g1), DupSortKey.RESOLUTION, true)))
        assertEquals(listOf("c", "a", "e"), firstNames(DupSort.sortGroups(listOf(g3, g1, g2), DupSortKey.ASPECT, false)))
    }

    @Test fun sortByNameDateExtension() {
        val g1 = grp(cd("b.mp4", mod = 5), cd("z.mp4", mod = 50))
        val g2 = grp(cd("A.jpg", mod = 20), cd("c.jpg", mod = 1))
        assertEquals(listOf("A.jpg", "b.mp4"), firstNames(DupSort.sortGroups(listOf(g1, g2), DupSortKey.NAME, true)))
        assertEquals(listOf("b.mp4", "A.jpg"), firstNames(DupSort.sortGroups(listOf(g1, g2), DupSortKey.DATE, false)))
        assertEquals(listOf("A.jpg", "b.mp4"), firstNames(DupSort.sortGroups(listOf(g1, g2), DupSortKey.EXTENSION, true)))
    }

    @Test fun sortFilesKeepsOrderForSimilarity() {
        val files = listOf(cd("c"), cd("a"), cd("b"))
        assertEquals(listOf("c", "a", "b"), DupSort.sortFiles(files, DupSortKey.SIMILARITY, true).map { it.item.name })
        assertEquals(listOf("a", "b", "c"), DupSort.sortFiles(files, DupSortKey.NAME, true).map { it.item.name })
        assertEquals(listOf("c", "b", "a"), DupSort.sortFiles(files, DupSortKey.NAME, false).map { it.item.name })
    }

    @Test fun sortFilesNullsLastBothDirections() {
        val files = listOf(cd("a"), cd("b", dur = 10), cd("c", dur = 5))
        assertEquals(listOf("c", "b", "a"), DupSort.sortFiles(files, DupSortKey.DURATION, true).map { it.item.name })
        assertEquals(listOf("b", "c", "a"), DupSort.sortFiles(files, DupSortKey.DURATION, false).map { it.item.name })
    }

    @Test fun applySortsGroupsAndFiles() {
        val g1 = grp(cd("z", 5), cd("y", 50))
        val g2 = grp(cd("x", 500), cd("w", 1))
        val out = DupSort.apply(listOf(g1, g2), DupSortKey.FILE_SIZE, false)
        assertEquals(listOf(listOf("x", "w"), listOf("y", "z")), out.map { g -> g.candidates.map { it.item.name } })
    }
}
