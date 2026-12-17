package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLaunchTest {
    private val neu = listOf(
        GestureAction.OPEN_VIDEO_PLAYER,
        GestureAction.OPEN_FILE_MANAGER,
        GestureAction.OPEN_GALLERY,
        GestureAction.OPEN_MUSIC_PLAYER,
    )

    @Test fun keineBedienungshilfeNoetig() {
        neu.forEach { assertFalse(it.name, it.needsAccessibility) }
    }

    @Test fun zielZuordnung() {
        assertEquals(AppTarget.VIDEO_PLAYER, AppLaunchLogic.targetFor(action = GestureAction.OPEN_VIDEO_PLAYER))
        assertEquals(AppTarget.FILE_MANAGER, AppLaunchLogic.targetFor(action = GestureAction.OPEN_FILE_MANAGER))
        assertEquals(AppTarget.GALLERY, AppLaunchLogic.targetFor(action = GestureAction.OPEN_GALLERY))
        assertEquals(AppTarget.MUSIC_PLAYER, AppLaunchLogic.targetFor(action = GestureAction.OPEN_MUSIC_PLAYER))
        assertNull(AppLaunchLogic.targetFor(action = GestureAction.HOME))
    }

    @Test fun klassennamen() {
        assertEquals("app.orbitly.GalleryHomeActivity", AppTarget.GALLERY.className)
        assertEquals("app.orbitly.MusicHomeActivity", AppTarget.MUSIC_PLAYER.className)
        assertEquals("app.orbitly.FileManagerActivity", AppTarget.FILE_MANAGER.className)
        assertEquals("app.orbitly.PlayerHomeActivity", AppTarget.VIDEO_PLAYER.className)
    }

    @Test fun imFlowMenuKatalogUndGruppe() {
        val verfuegbar = FlowMenuModel.available(emptyList())
        neu.forEach {
            assertTrue(it.name, it in verfuegbar)
            assertEquals(ActionGroup.GENERAL, it.group)
            assertTrue(it.description.isNotBlank())
        }
        assertEquals(GestureAction.entries.size, GestureAction.grouped().sumOf { it.second.size })
    }

    @Test fun fehlermeldung() {
        assertEquals("Galerie konnte nicht geöffnet werden", AppLaunchLogic.failureMessage(target = AppTarget.GALLERY))
    }
}
