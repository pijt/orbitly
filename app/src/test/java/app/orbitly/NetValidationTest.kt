package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetValidationTest {
    @Test fun gueltig() = assertNull(validateNetInput("NAS", "192.168.1.5", "21"))
    @Test fun nameFehlt() = assertEquals("Name fehlt", validateNetInput(" ", "h", "21"))
    @Test fun hostFehlt() = assertEquals("Host fehlt", validateNetInput("a", "", "21"))
    @Test fun hostUngueltig() = assertEquals("Host ungültig", validateNetInput("a", "h/x", "21"))
    @Test fun portUngueltig() {
        assertEquals("Port ungültig", validateNetInput("a", "h", "0"))
        assertEquals("Port ungültig", validateNetInput("a", "h", "abc"))
        assertEquals("Port ungültig", validateNetInput("a", "h", "70000"))
    }
}
