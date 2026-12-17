package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiTest {
    private val flat = "app.orbitly/app.orbitly.FloatAccessibilityService"
    private val short = "app.orbitly/.FloatAccessibilityService"

    @Test fun dienstInListeErkannt() {
        assertTrue(isServiceListed("x/y:$flat", flat, short))
        assertTrue(isServiceListed(short.uppercase(), flat, short))
    }

    @Test fun leereOderFremdeListe() {
        assertFalse(isServiceListed(null, flat, short))
        assertFalse(isServiceListed("", flat, short))
        assertFalse(isServiceListed("a/b:c/d", flat, short))
    }

    @Test fun bereicheInFooViewReihenfolge() {
        assertEquals(
            listOf("Berechtigungen", "Flow-Button", "Fenster", "Gesten", "Zwischenablage", "Browser", "Dateien", "Player", "Aussehen", "Sicherung"),
            SettingsSection.entries.map { it.title },
        )
    }
}
