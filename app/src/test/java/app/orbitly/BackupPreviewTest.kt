package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupPreviewTest {
    private val value = mapOf<String, Any>("k" to 1)

    @Test fun bereicheOhneDopplungInFesterReihenfolge() {
        val areas = BackupPreviewLogic.areas(mapOf("player_store" to value, "gallery" to value, "orbitly_prefs" to value))
        assertEquals(listOf("Aussehen, Flow-Button, Fenster und Gesten", "Player, Musik und Galerie"), areas)
    }

    @Test fun leereDateienZaehlenNicht() {
        assertTrue(BackupPreviewLogic.areas(mapOf("orbitly_prefs" to emptyMap())).isEmpty())
    }

    /** Der private Bereich wird nie genannt; unbekannte Dateien erscheinen ohne Namen. */
    @Test fun unbekanntesUndPrivatesBleibtNamenlos() {
        val areas = BackupPreviewLogic.areas(mapOf("private_areas" to value, "hide_rules" to value, "orbitly_private" to value, "xyz" to value))
        assertEquals(listOf("Weitere App-Daten"), areas)
        assertFalse(BackupPreviewLogic.question(areas, null).contains("privat", ignoreCase = true))
    }

    @Test fun zeitpunkt() {
        assertEquals(5_000L, BackupPreviewLogic.createdAt(BackupLogic.toJson(mapOf("a" to value), 5_000L)))
        assertNull(BackupPreviewLogic.createdAt("{}"))
        assertNull(BackupPreviewLogic.createdAt("kein json"))
    }

    @Test fun rueckfrageNenntBereicheUndFolge() {
        val q = BackupPreviewLogic.question(listOf("Browser", "Dateimanager"), 1_700_000_000_000L)
        assertTrue(q.contains("• Browser") && q.contains("• Dateimanager"))
        assertTrue(q.contains("überschrieben") && q.contains("nicht rückgängig"))
        assertTrue(q.contains("2023"))
        assertFalse(BackupPreviewLogic.question(listOf("Browser"), null).contains("ist vom"))
    }
}
