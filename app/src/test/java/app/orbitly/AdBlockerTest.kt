package app.orbitly

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {
    @Test
    fun blockiertBekannteHostUndSubdomains() {
        assertTrue(AdBlocker.isBlocked("doubleclick.net"))
        assertTrue(AdBlocker.isBlocked("ads.doubleclick.net"))
        assertTrue(AdBlocker.isBlocked("a.b.c.googlesyndication.com"))
    }

    @Test
    fun ignoriertGrossKleinschreibung() {
        assertTrue(AdBlocker.isBlocked("DoubleClick.NET"))
    }

    @Test
    fun blockiertNichtsFremdes() {
        assertFalse(AdBlocker.isBlocked("example.com"))
        assertFalse(AdBlocker.isBlocked("notdoubleclick.net"))
        assertFalse(AdBlocker.isBlocked("www.example.org"))
    }

    @Test
    fun endungAlleinWirdNichtBlockiert() {
        assertFalse(AdBlocker.isBlocked("net"))
        assertFalse(AdBlocker.isBlocked("com"))
        assertFalse(AdBlocker.isBlocked(""))
    }
}

class AdBlockerMatchTest {
    private val builtin = setOf("ads.example.com", "tracker.co.uk")

    @Test
    fun unterdomaenenTreffen() {
        assertTrue(AdBlocker.matches("a.b.ads.example.com", builtin, emptySet()))
        assertTrue(AdBlocker.matches("x.tracker.co.uk", builtin, emptySet()))
    }

    @Test
    fun oberdomaeneUndGeschwisterTreffenNicht() {
        assertFalse(AdBlocker.matches("example.com", builtin, emptySet()))
        assertFalse(AdBlocker.matches("www.example.com", builtin, emptySet()))
        assertFalse(AdBlocker.matches("other.co.uk", builtin, emptySet()))
    }

    @Test
    fun zweiteiligeEndungBlockiertNichtAlles() {
        assertFalse(AdBlocker.matches("shop.example.co.uk", emptySet(), setOf("co.uk")))
        assertFalse(AdBlocker.matches("co.uk", emptySet(), setOf("co.uk")))
        assertTrue(AdBlocker.matches("a.ads.co.uk", emptySet(), setOf("ads.co.uk")))
    }

    @Test
    fun punktAmEndeUndGrossschreibung() {
        assertTrue(AdBlocker.matches("ADS.Example.com.", builtin, emptySet()))
        assertFalse(AdBlocker.matches(".", builtin, emptySet()))
    }

    @Test
    fun listeTrifftUnterdomaenen() {
        assertTrue(AdBlocker.matches("cdn.evil.de", emptySet(), setOf("evil.de")))
        assertFalse(AdBlocker.matches("notevil.de", emptySet(), setOf("evil.de")))
    }
}
