package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runde 16: Nachfrage vor dem Schließen, Mindestlänge des Ausschnitts, verständliche Fehlertexte. */
class MediaEditorR16Test {
    private val start = MediaEditorSettings(
        audioOnly = false, targetHeight = 0, hevc = false, rotation = 0, mute = false,
        videoKbps = 2000, startMs = 0L, endMs = 10_000L,
    )

    @Test fun nachfrageNurBeiUngespeichertenAenderungen() {
        val cut = start.copy(startMs = 2_000L)
        assertFalse(EditorLogic.hasUnsaved(current = start, initial = start, exported = null))
        assertTrue(EditorLogic.hasUnsaved(current = cut, initial = start, exported = null))
        assertFalse(EditorLogic.hasUnsaved(current = cut, initial = start, exported = cut))
        assertTrue(EditorLogic.hasUnsaved(current = cut.copy(mute = true), initial = start, exported = cut))
    }

    @Test fun ausschnittBehaeltMindestlaenge() {
        assertTrue(EditorLogic.spanAllowed(startMs = 0f, endMs = 500f, durationMs = 10_000L))
        assertFalse(EditorLogic.spanAllowed(startMs = 400f, endMs = 500f, durationMs = 10_000L))
        assertTrue(EditorLogic.spanAllowed(startMs = 0f, endMs = 300f, durationMs = 300L))
        assertFalse(EditorLogic.spanAllowed(startMs = 100f, endMs = 300f, durationMs = 300L))
    }

    @Test fun fehlertextZeigtKeineTechnischeMeldung() {
        val text = EditorLogic.errorText("Codec exception: CodecInfo{type=VideoEncoder}")
        assertFalse(text.contains("Codec"))
        assertTrue(text.contains("Das Original ist unverändert"))
        assertEquals(
            "Die fertige Datei konnte nicht gespeichert werden. Prüfe, ob genug Speicher frei ist.",
            EditorLogic.errorText("Die fertige Datei konnte nicht gespeichert werden."),
        )
    }
}
