package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HideRulesLogicTest {
    @Test fun globMatchesWholeName() {
        assertTrue(HideRulesLogic.matchesName("Urlaub.private.mp4", "*.private.mp4"))
        assertTrue(HideRulesLogic.matchesName("URLAUB.PRIVATE.MP4", "*.private.mp4"))
        assertFalse(HideRulesLogic.matchesName("Urlaub.mp4", "*.private.mp4"))
        assertTrue(HideRulesLogic.matchesName("a1.txt", "a?.txt"))
    }

    @Test fun dotPatternIsExtension() {
        assertTrue(HideRulesLogic.matchesName("film.MKV", ".mkv"))
        assertFalse(HideRulesLogic.matchesName("film.mp4", ".mkv"))
    }

    @Test fun plainPatternIsNamePart() {
        assertTrue(HideRulesLogic.matchesName("mein_Geheim_video.mp4", "geheim"))
        assertFalse(HideRulesLogic.matchesName("video.mp4", "geheim"))
        assertFalse(HideRulesLogic.matchesName("video.mp4", "  "))
    }

    @Test fun pathMatchesFileOrPattern() {
        assertTrue(HideRulesLogic.matchesPath("/sdcard/A/x.mp4", listOf("/sdcard/A/x.mp4"), emptyList()))
        assertTrue(HideRulesLogic.matchesPath("/sdcard/A/y.private.mp4", emptyList(), listOf("*.private.mp4")))
        assertFalse(HideRulesLogic.matchesPath("/sdcard/A/z.mp4", listOf("/sdcard/A/x.mp4"), listOf("geheim")))
    }

    @Test fun domainRules() {
        assertEquals("beispiel.de", HideRulesLogic.normDomain("https://www.Beispiel.de/pfad?x=1"))
        assertEquals("beispiel.de", HideRulesLogic.normDomain("*.beispiel.de"))
        val d = listOf("beispiel.de")
        assertTrue(HideRulesLogic.matchesDomain("https://beispiel.de/a", d))
        assertTrue(HideRulesLogic.matchesDomain("https://www.beispiel.de/a", d))
        assertTrue(HideRulesLogic.matchesDomain("http://sub.beispiel.de:8080/", d))
        assertFalse(HideRulesLogic.matchesDomain("https://nichtbeispiel.de/", d))
        assertFalse(HideRulesLogic.matchesDomain("", d))
    }

    @Test fun urlDetection() {
        assertTrue(HideRulesLogic.looksLikeUrl("https://beispiel.de/x"))
        assertTrue(HideRulesLogic.looksLikeUrl("www.beispiel.de"))
        assertFalse(HideRulesLogic.looksLikeUrl("zwei Wörter https://beispiel.de"))
    }

    @Test fun percentDecodeAndUriPaths() {
        assertEquals("a b/ä", HideRulesLogic.percentDecode("a%20b/%C3%A4"))
        assertEquals("100%", HideRulesLogic.percentDecode("100%"))
        assertEquals(listOf("/sdcard/DCIM/x y.mp4"), HideRulesLogic.pathsFromUri("file:///sdcard/DCIM/x%20y.mp4", "/sdcard"))
        val p = HideRulesLogic.pathsFromUri("content://com.android.externalstorage.documents/document/primary%3ADCIM%2Fa.mp4", "/sdcard")
        assertEquals(listOf("/sdcard/DCIM/a.mp4"), p)
        assertEquals("a.mp4", HideRulesLogic.nameFromUri("content://x/document/primary%3ADCIM%2Fa.mp4"))
    }

    @Test fun ruleListAddRemove() {
        val l = HideRulesLogic.addRule(listOf("b"), " a ")
        assertEquals(listOf("a", "b"), l)
        assertEquals(l, HideRulesLogic.addRule(l, "a"))
        assertEquals(listOf("b"), HideRulesLogic.removeRule(l, "a"))
    }

    @Test fun stableKeyName() {
        assertEquals("a|b.mp4", ForgetLogic.stableKeyName("s:a|b.mp4|100|200"))
        assertNull(ForgetLogic.stableKeyName("content://x/1"))
    }

    @Test fun dropRecentsRemovesHits() {
        val enc = PlayerHomeLogic.encode(listOf(RecentItem("file:///a/x.mp4", "x", true), RecentItem("file:///a/y.mp4", "y", true)))
        val (out, n) = ForgetLogic.dropRecents(enc) { it.title == "x" }
        assertEquals(1, n)
        assertEquals(listOf("y"), PlayerHomeLogic.decode(out).map { it.title })
    }

    @Test fun dropPathsRemovesHits() {
        val (out, n) = ForgetLogic.dropPaths("/a/x\n/a/y") { it.endsWith("x") }
        assertEquals(1, n)
        assertEquals("/a/y", out)
    }
}
