package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupLogicTest {
    private val sample = mapOf(
        "orbitly_prefs" to mapOf<String, Any?>(
            "s" to "text", "i" to 7, "l" to 5_000_000_000L, "f" to 1.5f, "b" to true,
            "set" to setOf("a", "b"),
        ),
        "fm_prefs" to mapOf<String, Any?>("x" to false),
    )

    @Test fun roundTripKeepsTypes() {
        val parsed = BackupLogic.parse(BackupLogic.toJson(sample, 1L))
        assertEquals(sample, parsed)
        val v = parsed.getValue("orbitly_prefs")
        assertTrue(v["i"] is Int); assertTrue(v["l"] is Long); assertTrue(v["f"] is Float)
        assertTrue(v["set"] is Set<*>)
    }

    @Test fun excludesLibraryFiles() {
        assertFalse(BackupLogic.isAppPrefs("com.google.android.gms.x"))
        assertFalse(BackupLogic.isAppPrefs("androidx.preference"))
        assertFalse(BackupLogic.isAppPrefs("WebViewChromiumPrefs"))
        assertFalse(BackupLogic.isAppPrefs("mlkit.common"))
        assertFalse(BackupLogic.isAppPrefs("com.android.x"))
        assertTrue(BackupLogic.isAppPrefs("orbitly_net"))
        assertEquals("fm_prefs", BackupLogic.fileToPrefsName("fm_prefs.xml"))
        assertEquals(null, BackupLogic.fileToPrefsName("androidx.x.xml"))
        assertEquals(null, BackupLogic.fileToPrefsName("fm_prefs.bak"))
    }

    private fun invalid(text: String): String =
        try { BackupLogic.parse(text); fail("erwartet InvalidBackup"); "" } catch (e: BackupLogic.InvalidBackup) { e.message!! }

    @Test fun rejectsInvalidFiles() {
        assertTrue(invalid("kein json").contains("gültige Sicherung"))
        assertTrue(invalid("{}").contains("keine Sicherung"))
        assertTrue(invalid("""{"version":99,"prefs":{}}""").contains("Version"))
        assertTrue(invalid("""{"version":1,"prefs":{"a":{"k":{"t":"zzz","v":1}}}}""").contains("Werttyp"))
        assertTrue(invalid("""{"version":1,"prefs":{"com.google.x":{}}}""").contains("Dateinamen"))
    }

    @Test fun suggestedName() {
        assertEquals("orbitly-sicherung-2026-12-13.json", BackupLogic.suggestedName("2026-12-13"))
    }
}
