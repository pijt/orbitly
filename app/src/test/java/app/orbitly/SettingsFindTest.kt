package app.orbitly

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsFindTest {
    private val groups = listOf(
        SettingsGroup("a", "Darstellung", listOf("textgröße", "Zoom")),
        SettingsGroup("b", "Downloads", listOf("ordner")),
    )

    @Test fun emptyQueryShowsAll() {
        assertEquals(listOf("a", "b"), SettingsFindLogic.visibleIds("", groups))
        assertEquals(listOf("a", "b"), SettingsFindLogic.visibleIds("   ", groups))
    }

    @Test fun matchesTitleAndKeywordsIgnoringCase() {
        assertEquals(listOf("a"), SettingsFindLogic.visibleIds("DARSTEL", groups))
        assertEquals(listOf("a"), SettingsFindLogic.visibleIds("zoom", groups))
        assertEquals(listOf("b"), SettingsFindLogic.visibleIds(" Ordner ", groups))
        assertEquals(listOf("a", "b"), SettingsFindLogic.visibleIds("d", groups))
    }

    @Test fun noHitsAndUnknownId() {
        assertTrue(SettingsFindLogic.noHits("xyz", groups))
        assertFalse(SettingsFindLogic.noHits("", groups))
        assertFalse(SettingsFindLogic.noHits("zoom", groups))
        assertFalse(SettingsFindLogic.isVisible("", groups, "unbekannt"))
        assertTrue(SettingsFindLogic.isVisible("zoom", groups, "a"))
        assertFalse(SettingsFindLogic.isVisible("zoom", groups, "b"))
    }

    @Test fun jumpOnlyWithoutQueryAndToKnownGroup() {
        assertTrue(SettingsFindLogic.shouldJump("", groups, "b"))
        assertFalse(SettingsFindLogic.shouldJump("zoom", groups, "b"))
        assertFalse(SettingsFindLogic.shouldJump("", groups, "x"))
        assertFalse(SettingsFindLogic.shouldJump("", groups, null))
        assertFalse(SettingsFindLogic.shouldJump("", groups, " "))
    }

    @Test fun jumpIntentRoundTrip() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val i = SettingsJump.intent(ctx, SettingsSection.BROWSER, "downloads")
        assertEquals(MainActivity::class.java.name, i.component?.className)
        assertEquals(SettingsJump.Target(SettingsSection.BROWSER, "downloads"), SettingsJump.parse(i))
        assertEquals(SettingsJump.Target(SettingsSection.PLAYER, null), SettingsJump.parse(SettingsJump.intent(ctx, SettingsSection.PLAYER)))
        assertEquals(null, SettingsJump.parse(SettingsJump.intent(ctx, SettingsSection.FILES, "  "))?.group)
    }

    @Test fun parseRejectsBadInput() {
        assertNull(SettingsJump.parse(null))
        assertNull(SettingsJump.parse(Intent()))
        assertNull(SettingsJump.parse(Intent().putExtra(SettingsJump.EXTRA_SECTION, "GIBTS_NICHT")))
    }

    // --- Panels: Gruppenlisten stimmen mit den Blöcken im Quelltext überein ---

    private fun blockIds(file: String): List<String> {
        val f = listOf("src/main/java/app/orbitly/$file", "app/src/main/java/app/orbitly/$file")
            .map(::File).first { it.exists() }
        return Regex("""SettingsGroupBlock\(find, "([a-z]+)"""").findAll(f.readText()).map { it.groupValues[1] }.toList()
    }

    private fun check(file: String, list: List<SettingsGroup>) {
        assertEquals(file, list.map { it.id }, blockIds(file))
        assertEquals(file, list.size, list.map { it.id }.toSet().size)
        list.forEach { assertTrue("$file ${it.id}", it.title.isNotBlank()) }
        list.forEach { g -> assertTrue("$file ${g.id} Titel findbar", SettingsFindLogic.matches(g.title, g)) }
    }

    @Test fun panelGroupsMatchSource() {
        check("BrowserSettingsUi.kt", BrowserSettingsGroups)
        check("FileSettingsUi.kt", FileSettingsGroups)
        check("PlayerSettingsUi.kt", PlayerSettingsGroups)
        check("WindowSettingsUi.kt", WindowSettingsGroups)
        check("FlowSettingsUi.kt", FlowSettingsGroups)
        check("GestureSettingsUi.kt", GestureSettingsGroups)
    }

    @Test fun typicalSearches() {
        assertEquals(listOf("downloads"), SettingsFindLogic.visibleIds("speicherort", BrowserSettingsGroups))
        assertEquals(listOf("papierkorb"), SettingsFindLogic.visibleIds("endgültig", FileSettingsGroups))
        assertEquals(listOf("untertitel"), SettingsFindLogic.visibleIds("untertitel", PlayerSettingsGroups).take(1))
        assertEquals(listOf("zeiten"), SettingsFindLogic.visibleIds("halte", GestureSettingsGroups))
    }
}
