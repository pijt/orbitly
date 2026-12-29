package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nach der Aufnahme-Erlaubnis geht es von selbst weiter: merken, erlauben, erstes Bild, ausführen. */
class ScreenPickResumeStateTest {
    private val hoch = 1080 to 2400
    private val quer = 2400 to 1080
    private fun state() = ScreenPickResumeState<String>(askMs = 60_000, frameMs = 5_000, settleMs = 500)

    @Test fun laeuftNachErlaubnisUndErstemBildGenauEinmal() {
        val s = state()
        val id = s.remember("bereich", hoch, 0)
        assertEquals(ScreenPickResumeState.Step.Idle, s.poll(true, hoch, 100))
        assertEquals(ScreenPickResumeState.Grant.STARTED, s.granted(id, 1_000))
        assertEquals(ScreenPickResumeState.Step.Wait, s.poll(false, hoch, 1_200))
        assertEquals(ScreenPickResumeState.Step.Wait, s.poll(true, hoch, 1_400))
        assertEquals(ScreenPickResumeState.Step.Wait, s.poll(true, hoch, 1_800))
        assertEquals(ScreenPickResumeState.Step.Run("bereich"), s.poll(true, hoch, 1_900))
        assertFalse(s.hasPending)
        assertEquals(ScreenPickResumeState.Step.Idle, s.poll(true, hoch, 2_000))
    }

    @Test fun ablehnenVerwirft() {
        val s = state()
        val id = s.remember("a", null, 0)
        assertTrue(s.denied(id))
        assertFalse(s.hasPending)
        assertFalse(s.denied(id))
        assertEquals(ScreenPickResumeState.Grant.NONE, s.granted(id, 10))
    }

    @Test fun verfaelltNachKurzerZeitUndSagtEs() {
        val s = state()
        val id = s.remember("a", null, 0)
        s.expire(59_999)
        assertTrue(s.hasPending)
        s.expire(60_000)
        assertFalse(s.hasPending)
        assertEquals(ScreenPickResumeState.Grant.EXPIRED, s.granted(id, 60_100))
        // Auch ohne Zeitgeber
        val id2 = s.remember("b", null, 0)
        assertEquals(ScreenPickResumeState.Grant.EXPIRED, s.granted(id2, 70_000))
        assertEquals(ScreenPickResumeState.Step.Idle, s.poll(true, hoch, 70_100))
    }

    @Test fun fremdeOderAlteErlaubnisLoestNichtsAus() {
        val s = state()
        val alt = s.remember("alt", null, 0)
        val neu = s.remember("neu", null, 10)
        assertEquals(ScreenPickResumeState.Grant.NONE, s.granted(0, 20))
        assertEquals(ScreenPickResumeState.Grant.NONE, s.granted(alt, 20))
        assertFalse(s.denied(alt))
        assertTrue(s.hasPending)
        assertEquals(ScreenPickResumeState.Grant.STARTED, s.granted(neu, 20))
    }

    @Test fun ohneBildWirdVerworfen() {
        val s = state()
        s.granted(s.remember("a", null, 0), 0)
        assertEquals(ScreenPickResumeState.Step.Wait, s.poll(false, hoch, 4_999))
        assertEquals(ScreenPickResumeState.Step.NoImage, s.poll(false, hoch, 5_000))
        assertFalse(s.hasPending)
    }

    @Test fun gedrehterBildschirmVerwirftNurBereiche() {
        val s = state()
        s.granted(s.remember("bereich", hoch, 0), 0)
        assertEquals(ScreenPickResumeState.Step.Wait, s.poll(true, quer, 100))
        assertEquals(ScreenPickResumeState.Step.Rotated, s.poll(true, quer, 5_000))
        // Der Dialog hatte nur vorübergehend gedreht
        s.granted(s.remember("bereich", hoch, 0), 0)
        s.poll(true, quer, 100)
        s.poll(true, hoch, 200)
        assertEquals(ScreenPickResumeState.Step.Run("bereich"), s.poll(true, hoch, 700))
        // Ganzer Bildschirm: Drehung egal
        s.granted(s.remember("ganz", null, 0), 0)
        s.poll(true, quer, 100)
        assertEquals(ScreenPickResumeState.Step.Run("ganz"), s.poll(true, quer, 600))
    }
}
