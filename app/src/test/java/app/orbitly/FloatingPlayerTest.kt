package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingPlayerTest {
    @Test fun startgroesseOhneVideoIst16zu9() {
        val s = FloatingPlayerLogic.initialSize(1000, 2000, 0, 0, 100, 300)
        assertEquals(600, s.width)
        assertEquals(338 + 100, s.height)
    }

    @Test fun hochformatVideoWirdAufBildschirmhoeheBegrenzt() {
        val s = FloatingPlayerLogic.initialSize(1000, 800, 900, 1600, 100, 300)
        assertEquals(800, s.height)
        assertEquals(394, s.width)
    }

    @Test fun mindestbreiteWirdEingehalten() {
        val s = FloatingPlayerLogic.initialSize(400, 2000, 1600, 900, 50, 300)
        assertEquals(300, s.width)
    }

    @Test fun positionBleibtImBildschirm() {
        assertEquals(FloatingPlayerLogic.Pos(0, 0), FloatingPlayerLogic.clampPosition(-50, -5, 400, 300, 1000, 2000))
        assertEquals(FloatingPlayerLogic.Pos(600, 1700), FloatingPlayerLogic.clampPosition(900, 1900, 400, 300, 1000, 2000))
    }

    @Test fun fensterGroesserAlsBildschirmErgibtNull() {
        assertEquals(FloatingPlayerLogic.Pos(0, 0), FloatingPlayerLogic.clampPosition(50, 50, 1200, 2200, 1000, 2000))
    }

    @Test fun beschriftung() {
        assertEquals("Pause", FloatingPlayerLogic.playLabel(true))
        assertEquals("Abspielen", FloatingPlayerLogic.playLabel(false))
    }
}

class FloatingPlayerLogicErweitertTest {
    private val L = FloatingPlayerLogic

    @Test fun tempoZyklus() {
        assertEquals(1.25f, L.nextSpeed(1f), 0f)
        assertEquals(0.5f, L.nextSpeed(8f), 0f)
        assertEquals(1f, L.nextSpeed(3.3f), 0f)
    }

    @Test fun tempoBeschriftung() {
        assertEquals("1x", L.speedLabel(1f))
        assertEquals("1,5x", L.speedLabel(1.5f))
        assertEquals("0,75x", L.speedLabel(0.75f))
    }

    @Test fun stummUndSpur() {
        assertEquals("Stumm", L.muteLabel(false))
        assertEquals("Ton an", L.muteLabel(true))
        assertEquals(1, L.nextIndex(0, 3))
        assertEquals(0, L.nextIndex(2, 3))
        assertEquals(0, L.nextIndex(-1, 3))
        assertEquals(-1, L.nextIndex(0, 0))
    }

    @Test fun seitenverhaeltnisModi() {
        assertEquals(FloatingPlayerLogic.Aspect.FILL, L.nextAspect(FloatingPlayerLogic.Aspect.FIT))
        assertEquals(FloatingPlayerLogic.Aspect.FIT, L.nextAspect(FloatingPlayerLogic.Aspect.ZOOM))
        assertEquals(FloatingPlayerLogic.Aspect.ZOOM, L.aspectFromName("ZOOM"))
        assertEquals(FloatingPlayerLogic.Aspect.FIT, L.aspectFromName("x"))
        assertEquals(FloatingPlayerLogic.Aspect.FIT, L.aspectFromName(null))
    }

    @Test fun hoeheZurBreite() {
        assertEquals(450 + 100, L.heightForWidth(800, 16, 9, 100))
        assertEquals(450 + 100, L.heightForWidth(800, 0, 0, 100))
    }

    @Test fun gemerkteGroesseWirdBegrenzt() {
        assertEquals(null, L.restoreBounds(0, 0, 10, 10, 160, 120, 1000, 2000))
        val r = L.restoreBounds(5000, 50, 900, 1900, 160, 120, 1000, 2000)!!
        assertEquals(FloatingPlayerLogic.Size(1000, 120), r.first)
        assertEquals(FloatingPlayerLogic.Pos(0, 1880), r.second)
    }

    @Test fun suchen() {
        assertEquals(0L, L.seekTarget(3000, -10000, 60000))
        assertEquals(60000L, L.seekTarget(55000, 10000, 60000))
        assertEquals(15000L, L.seekTarget(5000, 10000, 0))
        assertEquals(500, L.progress(30000, 60000))
        assertEquals(0, L.progress(100, 0))
        assertEquals(30000L, L.positionFromProgress(500, 60000))
    }

    @Test fun zeitFormat() {
        assertEquals("0:05", L.formatTime(5000))
        assertEquals("1:05", L.formatTime(65000))
        assertEquals("1:01:01", L.formatTime(3661000))
        assertEquals("0:00", L.formatTime(-5))
    }
}
