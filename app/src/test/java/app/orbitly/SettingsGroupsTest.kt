package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsGroupsTest {
    @Test fun jederBereichGenauEinerGruppe() {
        val all = SettingsTileGroup.entries.flatMap { it.sections }
        assertEquals(SettingsSection.entries.toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
        SettingsSection.entries.forEach { assertTrue(settingsGroupOf(it).sections.contains(it)) }
    }

    @Test fun gruppenReihenfolge() {
        assertEquals(
            listOf("Einrichtung", "Button und Bedienung", "Apps", "Allgemein"),
            SettingsTileGroup.entries.map { it.title },
        )
        assertEquals(SettingsSection.PERMISSIONS, settingsOrdered("").first())
        assertEquals(SettingsSection.BACKUP, settingsOrdered("").last())
    }

    @Test fun kurzbeschreibungenNichtLeer() {
        SettingsSection.entries.forEach { assertTrue(settingsSummary(it).isNotBlank()) }
    }

    @Test fun sucheFiltertInReihenfolge() {
        assertEquals(listOf(SettingsSection.FILES), settingsOrdered("papierkorb"))
        assertTrue(settingsOrdered("xyzxyz").isEmpty())
    }

    @Test fun berechtigungsHinweis() {
        assertNull(permissionsHint(0))
        assertEquals("1 Berechtigung fehlt", permissionsHint(1))
        assertEquals("3 Berechtigungen fehlen", permissionsHint(3))
    }

    @Test fun navigationUndTitel() {
        assertNull(settingsSectionOrNull(""))
        assertNull(settingsSectionOrNull("GIBTS_NICHT"))
        assertEquals(SettingsSection.PLAYER, settingsSectionOrNull("PLAYER"))
        assertEquals("Orbitly", settingsHeaderTitle(null))
        assertEquals("Player", settingsHeaderTitle(SettingsSection.PLAYER))
    }

    @Test fun zuletztGeoeffnetNeuesteVornOhneDopplung() {
        assertEquals("FILES", SettingsRecent.push("", "FILES"))
        assertEquals("PLAYER,FILES", SettingsRecent.push("FILES", "PLAYER"))
        assertEquals("FILES,PLAYER", SettingsRecent.push("FILES,PLAYER", "FILES"))
        assertEquals("D,C,B", SettingsRecent.push("C,B,A", "D"))
        assertEquals(listOf(SettingsSection.PLAYER, SettingsSection.FILES), SettingsRecent.parse("PLAYER,GIBTS_NICHT,FILES,PLAYER"))
        assertTrue(SettingsRecent.parse("").isEmpty())
    }

    @Test fun suchtrefferMitBereichsangabe() {
        assertTrue(settingsGroupHits("").isEmpty())
        val hits = settingsGroupHits("speicherort")
        assertEquals(listOf("Browser › Downloads"), hits.map { settingsHitLabel(it) })
        assertEquals("Apps", settingsHitArea(SettingsSection.BROWSER))
        assertEquals("Einrichtung", settingsHitArea(SettingsSection.PERMISSIONS))
        assertTrue(settingsGroupHits("xyzxyz").isEmpty())
    }
}
