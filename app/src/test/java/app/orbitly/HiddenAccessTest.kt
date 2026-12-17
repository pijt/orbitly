package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/** Reine Logik für versteckte Bereiche, Android/data/obb und Shizuku-Hinweise. */
class HiddenAccessLogicTest {
    @Test
    fun kurzformenDesInternenSpeichers() {
        assertEquals("/storage/emulated/0/Android/data", StorageLogic.canonicalStorage("/sdcard/Android/data"))
        assertEquals("/storage/emulated/0", StorageLogic.canonicalStorage("/storage/self/primary/"))
        assertEquals("/storage/emulated/0/x", StorageLogic.canonicalStorage("/mnt/sdcard/x"))
        assertEquals("/sdcardx/a", StorageLogic.canonicalStorage("/sdcardx/a"))
    }

    @Test
    fun punktSegmenteWerdenAufgeloest() {
        assertEquals("/a/c", StorageLogic.resolveDots("/a/b/../c"))
        assertEquals("/a/b", StorageLogic.resolveDots("/a/./b/"))
        assertEquals("/", StorageLogic.resolveDots("/../.."))
        assertEquals("rel/../x", StorageLogic.resolveDots("rel/../x"))
    }

    @Test
    fun umwegUeberPunktPunktUmgehtDieSperreNicht() {
        assertTrue(StorageLogic.needsShizuku("/storage/emulated/0/Download/../Android/data/com.x"))
        assertTrue(StorageLogic.needsShizuku("/storage/self/primary/Android/obb"))
        assertTrue(StorageLogic.needsShizuku("/storage/1234-ABCD/Android/data"))
        assertFalse(StorageLogic.needsShizuku("/storage/emulated/0/Android"))
        assertFalse(StorageLogic.needsShizuku("/storage/emulated/0/Android/media"))
    }

    @Test
    fun sperreErstAbAndroid11() {
        assertFalse(StorageLogic.needsShizukuOnDevice("/storage/emulated/0/Android/data", 29))
        assertTrue(StorageLogic.needsShizukuOnDevice("/storage/emulated/0/Android/data", 30))
        assertFalse(StorageLogic.needsShizukuOnDevice("/storage/emulated/0/DCIM", 34))
    }

    @Test
    fun versteckterPfad() {
        assertTrue(StorageLogic.isHiddenPath("/storage/emulated/0/.thumbnails/x"))
        assertTrue(StorageLogic.isHiddenPath("/a/.b"))
        assertFalse(StorageLogic.isHiddenPath("/a/b.c"))
        assertFalse(StorageLogic.isHiddenPath("/a/./b"))
    }

    @Test
    fun androidOrdnerAuchFuerSdKarte() {
        val vols = listOf(
            StorageRoot("Interner Speicher", "/storage/emulated/0", RootKind.INTERN),
            StorageRoot("SD-Karte", "/storage/1234-ABCD", RootKind.SD_KARTE),
        )
        val r = StorageLogic.androidRootsFor(vols)
        assertEquals(listOf("/storage/1234-ABCD/Android/data", "/storage/1234-ABCD/Android/obb"), r.map { it.path })
        assertTrue(r.all { it.viaShizuku && it.kind == RootKind.SHIZUKU })
        assertTrue(r.all { StorageLogic.needsShizuku(it.path) })
    }

    @Test
    fun shizukuZustandUndAnleitung() {
        assertEquals(ShizukuState.NICHT_AKTIV, ShizukuGuide.state(false, false))
        assertEquals(ShizukuState.NICHT_AKTIV, ShizukuGuide.state(false, true))
        assertEquals(ShizukuState.BERECHTIGUNG_FEHLT, ShizukuGuide.state(true, false))
        assertEquals(ShizukuState.BEREIT, ShizukuGuide.state(true, true))
        assertTrue(ShizukuGuide.message(ShizukuState.NICHT_AKTIV).contains("Neu prüfen"))
        assertTrue(ShizukuGuide.message(ShizukuState.BERECHTIGUNG_FEHLT).contains("Berechtigung anfragen"))
        assertEquals("", ShizukuGuide.message(ShizukuState.BEREIT))
        assertEquals("Berechtigung anfragen", ShizukuGuide.actionLabel(ShizukuState.BERECHTIGUNG_FEHLT))
        assertEquals("Shizuku öffnen", ShizukuGuide.actionLabel(ShizukuState.NICHT_AKTIV))
    }

    @Test
    fun listenzeileMitLinkUndNamenMitTrennzeichen() {
        val a = ShizukuFiles.parseListLine("0|directory|4096|1700000000|/storage/emulated/0/Android/data/com.x")!!
        assertTrue(a.isDir); assertFalse(a.isLink)
        assertEquals("com.x", a.name)
        assertEquals(1_700_000_000_000L, a.modified)
        val b = ShizukuFiles.parseListLine("1|regular file|12|5|/s/a|b.txt")!!
        assertTrue(b.isLink)
        assertEquals("/s/a|b.txt", b.path)
        assertNull(ShizukuFiles.parseListLine("directory|4096|1|/x"))
        assertNull(ShizukuFiles.parseListLine("2|directory|1|1|/x"))
        assertNull(ShizukuFiles.parseListLine(""))
    }

    @Test
    fun listenSkriptErfasstPunktPunktNamenUndDefekteLinks() {
        val s = ShizukuFiles.LIST_SCRIPT
        assertTrue(s.contains("\"\$1\"/.[!.]*"))
        assertTrue(s.contains("\"\$1\"/..?*"))
        assertTrue(s.contains("[ -L \"\$f\" ]"))
        assertTrue(s.contains("stat -c"))
    }

    @Test
    fun versteckteZaehlenUndNomedia() {
        val l = listOf(
            FileItem(".nomedia", "/a/.nomedia", false, 0, 0),
            FileItem(".cache", "/a/.cache", true, 0, 0),
            FileItem("x.txt", "/a/x.txt", false, 1, 0),
        )
        assertEquals(2, l.hiddenCount())
        assertTrue(l.hasNomedia())
        assertEquals(listOf("x.txt"), l.filterHidden(false).map { it.name })
        assertFalse(listOf(FileItem(".nomedia", "/a/.nomedia", true, 0, 0)).hasNomedia())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HiddenAccessLocalTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun versteckteEintraegeUndNomediaWerdenGelistet() {
        File(tmp.root, ".geheim").mkdir()
        File(tmp.root, ".nomedia").writeText("")
        File(tmp.root, "..zwei").writeText("x")
        File(tmp.root, "a.txt").writeText("x")
        val items = LocalFiles.list(tmp.root.absolutePath).getOrThrow()
        assertEquals(setOf(".geheim", ".nomedia", "..zwei", "a.txt"), items.map { it.name }.toSet())
        assertTrue(items.hasNomedia())
        assertEquals(3, items.hiddenCount())
    }

    @Test
    fun linkWirdErkanntUndFolgtAufOrdner() {
        val target = tmp.newFolder("ziel")
        val link = File(tmp.root, "lnk")
        Files.createSymbolicLink(link.toPath(), target.toPath())
        val items = LocalFiles.list(tmp.root.absolutePath).getOrThrow()
        val l = items.first { it.name == "lnk" }
        assertTrue(l.isLink)
        assertTrue(l.isDir)
        assertFalse(items.first { it.name == "ziel" }.isLink)
        assertEquals(target.absolutePath, FileProps.details(link).linkTarget)
    }

    @Test
    fun loeschenFolgtKeinemLink() {
        val target = tmp.newFolder("ziel")
        File(target, "wichtig.txt").writeText("x")
        val dir = tmp.newFolder("zuLoeschen")
        Files.createSymbolicLink(File(dir, "lnk").toPath(), target.toPath())
        File(dir, "eigen.txt").writeText("y")
        assertNull(LocalFiles.delete(dir.absolutePath))
        assertFalse(dir.exists())
        assertTrue(File(target, "wichtig.txt").exists())
    }

    @Test
    fun linkAlleinLoeschenLaesstZielStehen() {
        val target = tmp.newFolder("ziel")
        File(target, "wichtig.txt").writeText("x")
        val link = File(tmp.root, "lnk")
        Files.createSymbolicLink(link.toPath(), target.toPath())
        assertNull(LocalFiles.delete(link.absolutePath))
        assertFalse(Files.isSymbolicLink(link.toPath()))
        assertNotNull(target.listFiles()?.firstOrNull { it.name == "wichtig.txt" })
    }

    @Test
    fun nichtLesbarerGesperrterPfadNenntShizuku() {
        val r = LocalFiles.list("/storage/emulated/0/Android/data/gibt.es.nicht")
        assertTrue(r.isFailure)
        // API 34 unter Robolectric: Hinweis auf Shizuku
        assertTrue(r.exceptionOrNull()?.message?.contains("Shizuku") == true)
    }
}
