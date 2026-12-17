package app.orbitly

import app.orbitly.TextEditorLogic.LineEnding
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEditorTest {

    @Test fun utf8OhneBom() {
        val d = TextEditorLogic.decode("Grüße".toByteArray(Charsets.UTF_8))
        assertEquals("Grüße", d.text)
        assertEquals(Charsets.UTF_8, d.charset)
        assertFalse(d.bom)
    }

    @Test fun utf8MitBomRoundtrip() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "äö".toByteArray(Charsets.UTF_8)
        val d = TextEditorLogic.decode(bytes)
        assertEquals("äö", d.text)
        assertTrue(d.bom)
        assertArrayEquals(bytes, TextEditorLogic.encode(d.text, d.charset, d.bom))
    }

    @Test fun utf16Bom() {
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Hi€".toByteArray(Charsets.UTF_16LE)
        val d = TextEditorLogic.decode(le)
        assertEquals("Hi€", d.text)
        assertEquals(Charsets.UTF_16LE, d.charset)
        assertArrayEquals(le, TextEditorLogic.encode(d.text, d.charset, d.bom))
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "Hi".toByteArray(Charsets.UTF_16BE)
        assertEquals(Charsets.UTF_16BE, TextEditorLogic.decode(be).charset)
    }

    @Test fun latin1WennKeinGueltigesUtf8() {
        val bytes = byteArrayOf('M'.code.toByte(), 0xFC.toByte(), 'l'.code.toByte())
        val d = TextEditorLogic.decode(bytes)
        assertEquals("Mül", d.text)
        assertEquals("Windows-1252", TextEditorLogic.charsetLabel(d))
        assertArrayEquals(bytes, TextEditorLogic.encode(d.text, d.charset, d.bom))
    }

    @Test fun leereDatei() {
        assertEquals("", TextEditorLogic.decode(ByteArray(0)).text)
    }

    @Test fun zeilenenden() {
        assertEquals(LineEnding.CRLF, TextEditorLogic.detectLineEnding("a\r\nb\r\nc"))
        assertEquals(LineEnding.LF, TextEditorLogic.detectLineEnding("a\nb\r\nc\n"))
        assertEquals(LineEnding.CR, TextEditorLogic.detectLineEnding("a\rb\rc"))
        assertEquals(LineEnding.LF, TextEditorLogic.detectLineEnding("ohne"))
        val n = TextEditorLogic.normalize("a\r\nb\rc\n")
        assertEquals("a\nb\nc\n", n)
        assertEquals("a\r\nb\r\n", TextEditorLogic.applyLineEnding("a\nb\n", LineEnding.CRLF))
    }

    @Test fun zeilen() {
        assertEquals(1, TextEditorLogic.lineCount(""))
        assertEquals(3, TextEditorLogic.lineCount("a\nb\nc"))
        assertEquals("1\n2\n3", TextEditorLogic.lineNumbers("a\nb\nc"))
        assertEquals(1, TextEditorLogic.lineOfOffset("a\nb", 1))
        assertEquals(2, TextEditorLogic.lineOfOffset("a\nb", 2))
        assertEquals(0, TextEditorLogic.offsetOfLine("a\nb\nc", 1))
        assertEquals(2, TextEditorLogic.offsetOfLine("a\nb\nc", 2))
        assertEquals(4, TextEditorLogic.offsetOfLine("a\nb\nc", 3))
        assertEquals(5, TextEditorLogic.offsetOfLine("a\nb\nc", 99))
    }

    @Test fun suchen() {
        assertEquals(listOf(0, 4), TextEditorLogic.findAll("abc abc", "abc", false))
        assertEquals(listOf(0, 4), TextEditorLogic.findAll("abc ABC", "abc", true))
        assertEquals(listOf(0), TextEditorLogic.findAll("abc ABC", "abc", false))
        assertTrue(TextEditorLogic.findAll("abc", "", true).isEmpty())
        assertEquals(listOf(0, 2), TextEditorLogic.findAll("aaaa", "aa", false))
    }

    @Test fun naechsterTrefferMitUmbruch() {
        assertEquals(4, TextEditorLogic.findNext("abc abc", "abc", 1, false))
        assertEquals(0, TextEditorLogic.findNext("abc abc", "abc", 5, false))
        assertEquals(-1, TextEditorLogic.findNext("abc", "x", 0, false))
    }

    @Test fun ersetzen() {
        assertEquals("x x" to 2, TextEditorLogic.replaceAll("abc abc", "abc", "x", false))
        assertEquals("abc" to 0, TextEditorLogic.replaceAll("abc", "q", "x", false))
        assertEquals("abc ABC" to 0, TextEditorLogic.replaceAll("abc ABC", "ABd", "x", false))
        assertEquals("abc x", TextEditorLogic.replaceAt("abc abc", 4, "abc", "x", false))
        assertNull(TextEditorLogic.replaceAt("abc abc", 1, "abc", "x", false))
        assertNull(TextEditorLogic.replaceAt("abc", 5, "abc", "x", false))
    }
}
