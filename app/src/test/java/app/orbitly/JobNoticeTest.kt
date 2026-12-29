package app.orbitly

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Benachrichtigungen ohne Namen, Fehlertexte ohne Rohtext, Hilfslogik für Namen und Einhängepunkte. */
class JobNoticeTest {
    private val job = JobInfo(
        1, JobKind.DOWNLOAD, "Download: geheim.pdf", JobState.RUNNING,
        OpProgress(5, 10, "geheim.pdf", 0, 1, 1024 * 1024, 3), message = "Fehler: geheim.pdf fehlt",
    )

    @Test
    fun diskretNenntNieEinenNamen() {
        for (s in JobState.values()) {
            val j = job.copy(state = s)
            val text = JobNotice.title(j, true) + " " + JobNotice.body(j, true)
            assertFalse(text, "geheim" in text)
            assertFalse(text, "rivat" in text) // kein Hinweis auf den Modus
            assertTrue(JobNotice.body(j, true).isNotBlank())
        }
        assertEquals("Download", JobNotice.title(job, true))
        assertEquals("1,0 MB/s · noch 3 s", JobNotice.body(job, true))
        assertEquals("Läuft …", JobNotice.body(job.copy(progress = null), true))
    }

    @Test
    fun sonstBleibtAllesWieBisher() {
        assertEquals("Download: geheim.pdf", JobNotice.title(job, false))
        for (s in JobState.values()) assertEquals(JobText.body(job.copy(state = s)), JobNotice.body(job.copy(state = s), false))
    }

    @Test
    fun modusBeimEinreihenGiltBisZumEnde() = runBlocking {
        var active = true
        val gate = CompletableDeferred<Unit>()
        val r = JobRunner(CoroutineScope(Dispatchers.Default), discreet = { active })
        val a = r.submit(JobKind.FILE, "x", { gate.await(); JobOutcome("ok") })
        active = false
        val b = r.submit(JobKind.FILE, "y", { JobOutcome("ok") })
        gate.complete(Unit)
        r.await(a); r.await(b)
        assertTrue(r.isDiscreet(a))
        assertFalse(r.isDiscreet(b))
        assertTrue(r.isDiscreet(99))
    }

    @Test
    fun umwandlungUndShellOhneRohtext() {
        val raw = "Invalid track index -1 in MediaMuxer"
        assertFalse(raw in JobErrorText.conversion(IllegalStateException(raw)))
        assertTrue("Speicherplatz" in JobErrorText.conversion(IOException("write failed: ENOSPC (No space left on device)")))
        assertFalse("bad" in JobErrorText.shell("cp: bad '/x': Is a directory"))
        assertTrue("Kein Zugriff" in JobErrorText.shell("mv: /x: Permission denied"))
    }

    @Test
    fun videoMeldungenOhneFachsprache() {
        for (m in listOf(HlsPlaylist.MSG_ENCRYPTED, HlsPlaylist.MSG_LIVE, HlsPlaylist.MSG_BYTERANGE, HlsPlaylist.MSG_INVALID)) {
            for (word in listOf("HLS", "Byte", "Segment", "AES", "%s", "Wiedergabeliste")) assertFalse(m, word in m)
        }
    }

    @Test
    fun zwischennamenPassenInsDateisystem() {
        assertEquals(".a.txt.neu", FopSide.name("a.txt", FopSide.NEW) { false })
        val n = FopSide.name("🙂".repeat(63), FopSide.OLD) { it.length < 5 }
        assertTrue(n.toByteArray().size <= 255)
        assertFalse('\uFFFD' in String(n.toByteArray()))
        assertTrue(FopSide.fit("ü".repeat(200) + ".txt", 100).endsWith("ü.txt"))
    }

    @Test
    fun einhaengepunkte() {
        val info = "21 1 0:20 / / rw - ext4 /dev/a rw\n30 21 0:40 / /storage/emulated rw - fuse f rw\n" +
            "31 30 0:41 / /storage/emulated/0/Android/data rw - f2fs d rw\n32 21 0:42 / /mnt/a\\040b rw - ext4 d rw"
        val p = FopMounts.points(info)
        assertEquals("/storage/emulated", FopMounts.of(p, "/storage/emulated/0/Download"))
        assertEquals("/storage/emulated/0/Android/data", FopMounts.of(p, "/storage/emulated/0/Android/data/app"))
        assertEquals("/storage/emulated", FopMounts.of(p, "/storage/emulated/0/Android/database"))
        assertEquals("/mnt/a b", FopMounts.of(p, "/mnt/a b/c"))
        assertNull(FopMounts.of(emptyList(), "/x"))
    }
}
