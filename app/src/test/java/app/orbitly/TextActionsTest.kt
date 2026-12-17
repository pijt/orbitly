package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TextActionsTest {
    @Test
    fun erkenntTelefonnummer() {
        val number = TextActions.phone("Ruf an: +49 531 391-1234 bitte")
        assertNotNull(number)
        assertEquals("+49 531 391-1234", number)
    }

    @Test
    fun kurzeZahlenSindKeineTelefonnummer() {
        assertNull(TextActions.phone("Bestellnummer 12"))
        assertNull(TextActions.phone("Jahr 2024"))
    }

    @Test
    fun erkenntLink() {
        assertEquals("https://example.com/a?b=1", TextActions.url("siehe https://example.com/a?b=1 danke"))
        assertNull(TextActions.url("kein link hier"))
    }

    @Test
    fun erkenntDeutscheAdresse() {
        assertEquals(
            "Musterstraße 12, 12345 Musterstadt",
            TextActions.address("Musterstraße 12\n12345 Musterstadt"),
        )
    }

    @Test
    fun normalerTextHatKeineAdresse() {
        assertNull(TextActions.address("Hallo Welt"))
    }
}
