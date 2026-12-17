package app.orbitly

import app.orbitly.DownloadsLogic.JobAction as A
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class DownloadJobsUiLogicTest {
    @Test
    fun laufendZeigtNurAbbrechen() {
        assertEquals(listOf(A.CANCEL), DownloadsLogic.jobActions(JobState.RUNNING, true, false))
        assertEquals(listOf(A.CANCEL), DownloadsLogic.jobActions(JobState.QUEUED, true, false))
    }

    @Test
    fun fertigZeigtOeffnenOrdnerSchliessen() {
        assertEquals(listOf(A.OPEN, A.FOLDER, A.DISMISS), DownloadsLogic.jobActions(JobState.DONE, true, true))
        assertEquals(listOf(A.DISMISS), DownloadsLogic.jobActions(JobState.DONE, true, false))
    }

    @Test
    fun fehlerUndAbbruchZeigenWiederholen() {
        assertEquals(listOf(A.RETRY, A.DISMISS), DownloadsLogic.jobActions(JobState.FAILED, true, false))
        assertEquals(listOf(A.RETRY, A.DISMISS), DownloadsLogic.jobActions(JobState.CANCELLED, true, false))
        assertEquals(listOf(A.DISMISS), DownloadsLogic.jobActions(JobState.FAILED, false, false))
    }

    @Test
    fun ordnerAusPfad() {
        assertEquals("/storage/emulated/0/Dl", DownloadsLogic.parentDir("/storage/emulated/0/Dl/a.zip"))
        assertNull(DownloadsLogic.parentDir("a.zip"))
        assertNull(DownloadsLogic.parentDir(null))
    }

    @Test
    fun dokumentAdresseNurFuerHauptspeicher() {
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3AMeine%20Dl",
            DownloadsLogic.folderDocUri("/storage/emulated/0/Meine Dl"),
        )
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3A",
            DownloadsLogic.folderDocUri("/sdcard"),
        )
        assertNull(DownloadsLogic.folderDocUri("/storage/1234-ABCD/x"))
    }

    @Test
    fun registerMerktUndRaeumtAuf() {
        val spec = DownloadSpec("https://example.org/a", File("/tmp/x"), "a")
        DownloadRegistry.put(901L, spec)
        DownloadRegistry.put(902L, spec)
        assertEquals(spec, DownloadRegistry.get(901L))
        DownloadRegistry.retainOnly(setOf(902L))
        assertNull(DownloadRegistry.get(901L))
        assertEquals(spec, DownloadRegistry.get(902L))
        DownloadRegistry.remove(902L)
        assertNull(DownloadRegistry.get(902L))
    }
}
