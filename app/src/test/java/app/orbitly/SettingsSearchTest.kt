package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    @Test fun leereSucheTrifftAlles() {
        assertTrue(SettingsSection.entries.all { settingsMatches("  ", it) })
    }

    @Test fun titelUndStichwortTreffen() {
        assertTrue(settingsMatches("browser", SettingsSection.BROWSER))
        assertTrue(settingsMatches("Papierkorb", SettingsSection.FILES))
        assertFalse(settingsMatches("papierkorb", SettingsSection.PLAYER))
    }

    @Test fun einklappenSchaltetUm() {
        assertEquals("FILES", toggled("", "FILES"))
        assertEquals("", toggled("FILES", "FILES"))
        assertEquals("FILES,PLAYER", toggled("FILES", "PLAYER"))
    }
}
