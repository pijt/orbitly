package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageLabelTest {
    private val vols = listOf(
        StorageRoot("Interner Speicher", "/storage/emulated/0", RootKind.INTERN),
        StorageRoot("SD-Karte Foto", "/storage/1234-ABCD", RootKind.SD_KARTE),
    )

    @Test fun labelForFindetDatentraeger() {
        assertEquals("SD-Karte Foto", StorageLogic.labelFor("/storage/1234-ABCD/DCIM/", vols))
        assertEquals("Interner Speicher", StorageLogic.labelFor("/storage/emulated/0", vols))
    }

    @Test fun labelForFallback() {
        assertEquals("Interner Speicher", StorageLogic.labelFor("/data/x", vols))
        assertEquals("?", StorageLogic.labelFor("/data/x", vols, "?"))
    }

    @Test fun volumeLabel() {
        assertEquals("Interner Speicher", StorageLogic.volumeLabel(RootKind.INTERN, "egal"))
        assertEquals("SanDisk USB", StorageLogic.volumeLabel(RootKind.USB, " SanDisk USB "))
        assertEquals("USB-Speicher", StorageLogic.volumeLabel(RootKind.USB, ""))
        assertEquals("SD-Karte", StorageLogic.volumeLabel(RootKind.SD_KARTE, ""))
    }
}
