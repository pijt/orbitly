package app.orbitly

import java.nio.ByteBuffer
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecLeftThumbDataTest {
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    /** Kleinstes JPEG-Gerüst: Zusatzabschnitt (mit eingebettetem Endezeichen), Bildmaße, Bilddaten, Ende. */
    private fun jpeg(payload: Int, seed: Long = 1): ByteArray {
        val data = ByteArray(payload).also { Random(seed).nextBytes(it) }
        for (i in data.indices) if (data[i] == 0xFF.toByte()) data[i] = 0
        return hex("FF D8 FF E1 00 06 FF D8 FF D9 FF C0 00 0B 08 00 10 00 10 01 01 11 00 FF DA 00 08 01 01 00 00 3F 00") +
            data + hex("FF 00 FF D0 11 FF D9")
    }

    private fun block(id: Int, image: ByteArray, target: ByteArray, length: Int = image.size) {
        ByteBuffer.wrap(target, id * RecLeftThumbData.BLOCK, RecLeftThumbData.BLOCK).put(1).putLong(77L).putInt(length).put(image)
    }

    private fun run(file: ByteArray, withIds: Boolean = true, chunk: Int = 8192, cancelled: () -> Boolean = { false }): Pair<Boolean, List<RecLeftJpeg>> {
        val out = ArrayList<RecLeftJpeg>()
        val done = RecLeftThumbData.extract(
            size = file.size.toLong(), withIds = withIds,
            read = { at, b, start, len ->
                val n = minOf(len, chunk, file.size - at.toInt())
                if (n > 0) System.arraycopy(file, at.toInt(), b, start, n)
                n
            },
            isCancelled = cancelled, found = { out += it; true },
        )
        return done to out
    }

    @Test fun endIsExactAndIgnoresEmbeddedEnd() {
        val j = jpeg(100)
        assertEquals(j.size, RecLeftThumbData.jpegEnd(j + ByteArray(50), 0, j.size + 50))
        for (cut in 0 until j.size) assertEquals("Schnitt $cut", -1, RecLeftThumbData.jpegEnd(j, 0, cut))
    }

    @Test fun incompleteStructureIsRejected() {
        assertEquals(-1, RecLeftThumbData.jpegEnd(hex("FF D8 FF D9"), 0, 4))
        assertEquals(-1, RecLeftThumbData.jpegEnd(hex("FF D8 FF E0 FF FF 00 00 FF D9"), 0, 10))
        assertEquals(-1, RecLeftThumbData.jpegEnd(hex("FF D8 FF E0 00 00 FF D9"), 0, 8))
    }

    @Test fun blocksGiveImagesWithIds() {
        val file = ByteArray(300 * RecLeftThumbData.BLOCK)
        // Block 104 liegt auf der Grenze zwischen zwei Lesefenstern (1 MiB)
        val images = listOf(1, 2, 104, 105, 209, 299).associateWith { jpeg(3000 + it * 20, it.toLong()) }
        images.forEach { (id, j) -> block(id, j, file) }
        val (done, found) = run(file)
        assertTrue(done)
        assertEquals(images.keys.map { it.toLong() }, found.map { it.mediaId })
        found.forEach { assertArrayEquals(images[it.mediaId!!.toInt()], it.bytes) }
    }

    @Test fun everyWindowBoundaryKeepsTheImage() {
        val j = jpeg(40)
        for (shift in -60..60) {
            val at = 1024 * 1024 + shift
            val file = ByteArray(at + 500)
            j.copyInto(file, at)
            val (done, found) = run(file, withIds = false, chunk = 1 shl 20)
            assertTrue(done)
            assertEquals(listOf(at.toLong()), found.map { it.offset })
        }
    }

    @Test fun idOnlyWithMatchingHeader() {
        val file = ByteArray(5 * RecLeftThumbData.BLOCK)
        block(1, jpeg(50), file, length = 9)
        jpeg(60).copyInto(file, 23_456)
        block(4, jpeg(70), file)
        assertEquals(listOf(null, null, 4L), run(file).second.map { it.mediaId })
        assertTrue(run(file, withIds = false).second.all { it.mediaId == null })
    }

    @Test fun halfOverwrittenImageIsNotReported() {
        val file = ByteArray(2 * RecLeftThumbData.BLOCK)
        block(1, jpeg(5000).copyOf(4000), file)
        assertTrue(run(file).second.isEmpty())
    }

    @Test fun cancelAndShortReadEnd() {
        assertFalse(run(ByteArray(50_000), cancelled = { true }).first)
        val done = RecLeftThumbData.extract(100, true, read = { _, _, _, _ -> -1 }, isCancelled = { false }, found = { true })
        assertFalse(done)
    }

    @Test fun randomBytesNeverCrash() {
        val r = Random(7)
        repeat(300) {
            val b = ByteArray(4000).also(r::nextBytes)
            for (i in b.indices) if (r.nextInt(4) == 0) b[i] = 0xFF.toByte()
            for (i in 0 until b.size - 2 step 97) { b[i] = 0xFF.toByte(); b[i + 1] = 0xD8.toByte(); b[i + 2] = 0xFF.toByte() }
            run(b)
        }
    }
}
