package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class FmRecentsTest {
    @Test fun pushPutsNewestFirstWithoutDuplicate() {
        assertEquals(listOf("/c", "/a", "/b"), FmRecents.push(listOf("/a", "/b"), "/c"))
        assertEquals(listOf("/b", "/a"), FmRecents.push(listOf("/a", "/b"), "/b"))
    }

    @Test fun pushLimitsAndIgnoresBlank() {
        val l = FmRecents.push(listOf("/1", "/2", "/3"), "/4", max = 3)
        assertEquals(listOf("/4", "/1", "/2"), l)
        assertEquals(listOf("/1"), FmRecents.push(listOf("/1"), " "))
    }

    @Test fun encodeDecodeRoundTrip() {
        val l = listOf("/a b/c.txt", "/d")
        assertEquals(l, FmRecents.decode(FmRecents.encode(l)))
        assertEquals(emptyList<String>(), FmRecents.decode(null))
        assertEquals(listOf("/x"), FmRecents.decode("/x\n\n/x"))
    }

    @Test fun existingFilters() {
        assertEquals(listOf("/a"), FmRecents.existing(listOf("/a", "/b")) { it == "/a" })
    }
}
