package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardLogParserTest {
    private val denial =
        "12-10 10:00:01.123  1000  1234  1250 E ClipboardService: Denying clipboard access to app.orbitly, application is not in focus nor is it a system service for user 0"

    @Test fun parsesDenial() {
        val d = ClipboardLogParser.parseLine(denial)!!
        assertEquals("12-10 10:00:01.123", d.stamp)
        assertEquals("app.orbitly", d.pkg)
    }

    @Test fun ignoresOtherLines() {
        assertNull(ClipboardLogParser.parseLine("12-10 10:00:01.123  1000  1234  1250 E OtherTag: Denying clipboard access to x, y"))
        assertNull(ClipboardLogParser.parseLine("--------- beginning of system"))
        assertNull(ClipboardLogParser.parseLine(""))
    }

    @Test fun onlyNewerThanLastStamp() {
        val newer = denial.replace("10:00:01.123", "10:00:05.000")
        val out = "--------- beginning of system\n$denial\n$newer\n"
        assertEquals(2, ClipboardLogParser.newDenials(out, null).size)
        val r = ClipboardLogParser.newDenials(out, "12-10 10:00:01.123")
        assertEquals(listOf("12-10 10:00:05.000"), r.map { it.stamp })
    }
}
