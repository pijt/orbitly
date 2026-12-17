package app.orbitly

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLogicTest {
    @Test
    fun nurEigeneExportDateienSindVeraltet() {
        assertTrue(EditorLogic.isStaleExport("export_123.mp4"))
        assertTrue(EditorLogic.isStaleExport("export_123.m4a"))
        assertFalse(EditorLogic.isStaleExport("test.wav"))
        assertFalse(EditorLogic.isStaleExport("export_123.txt"))
    }

    @Test
    fun cacheAufraeumenLoeschtNurExportDateien() {
        val dir = createTempDir()
        File(dir, "export_1.mp4").writeText("x")
        File(dir, "export_2.m4a").writeText("x")
        File(dir, "fixture.wav").writeText("x")
        assertEquals(2, EditorLogic.cleanCache(dir))
        assertEquals(listOf("fixture.wav"), dir.list()!!.toList())
        dir.deleteRecursively()
    }

    @Test
    fun drehungLaeuftDurchUndMedia3DrehtGegenDenUhrzeigersinn() {
        assertEquals(90, EditorLogic.nextRotation(0))
        assertEquals(0, EditorLogic.nextRotation(270))
        assertEquals(-90f, EditorLogic.media3Degrees(90), 0f)
        assertEquals(0f, EditorLogic.media3Degrees(0), 0f)
    }

    @Test
    fun groessenschaetzung() {
        assertEquals(1_000_000L, EditorLogic.estimateBytes(800, 0, 10f))
        assertEquals(0L, EditorLogic.estimateBytes(800, 128, -5f))
    }
}
