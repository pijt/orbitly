package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBitsTest {
    @Test fun naechsterSchrittBeimStart() {
        assertEquals(SettingsStartStep.OVERLAY, SettingsBitsLogic.startStep(overlayOk = false, running = false))
        assertEquals(SettingsStartStep.START, SettingsBitsLogic.startStep(overlayOk = true, running = false))
        assertEquals(SettingsStartStep.RUNNING, SettingsBitsLogic.startStep(overlayOk = true, running = true))
    }

    @Test fun kurzanleitungFolgtDerBelegung() {
        assertEquals(
            listOf(
                "Tippen: ${GestureAction.TEXT_PICKER.label}",
                "Doppeltippen: ${GestureAction.FLOW_MENU.label}",
                "Lange drücken: ${GestureAction.TOGGLE_WINDOW.label}",
            ),
            SettingsBitsLogic.gestureLines { GestureTuning.RECOMMENDED[it] ?: GestureAction.NONE },
        )
        assertTrue(SettingsBitsLogic.gestureLines { GestureAction.NONE }.isEmpty())
        assertTrue(SettingsBitsLogic.gestureLines { GestureAction.OPEN_PRIVATE }.isEmpty())
    }

    @Test fun massangabenOhneFachwort() {
        assertEquals("100 %", SettingsBitsLogic.percentOf(56, 56))
        assertEquals("50 %", SettingsBitsLogic.percentOf(32, 64))
        assertEquals("0,30 s", SettingsBitsLogic.seconds(300))
    }

    @Test fun sucheMitAlltagswoertern() {
        fun hits(q: String) = settingsOrdered(q)
        assertTrue(SettingsSection.BROWSER in hits("werbung"))
        assertTrue(SettingsSection.FLOW_BUTTON in hits("bildschirmfoto"))
        assertTrue(SettingsSection.APPEARANCE in hits("Dark Mode"))
        assertTrue(SettingsSection.BACKUP in hits("neues handy"))
        assertTrue(SettingsSection.CLIPBOARD in hits("einfuegen"))
    }

    @Test fun mehrereWoerterMuessenAlleVorkommen() {
        assertTrue(settingsMatches("button groesse", SettingsSection.FLOW_BUTTON))
        assertFalse(settingsMatches("button papierkorb", SettingsSection.FLOW_BUTTON))
    }

    @Test fun flowMenueUndAufnahmeSindSprungziele() {
        val labels = settingsGroupHits("menü").map { settingsHitLabel(it) }
        assertTrue("Flow-Button › Flow-Menü" in labels)
        assertTrue("Flow-Button › Screenshot und Aufnahme" in settingsGroupHits("mikrofon").map { settingsHitLabel(it) })
    }
}
