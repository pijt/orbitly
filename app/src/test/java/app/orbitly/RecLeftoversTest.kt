package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ganze Suche über den (nachgebildeten) internen Speicher. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecLeftoversTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    // Dieselbe Wurzel wie die App: Robolectric legt je Testklasse einen neuen Speicherordner an, die App merkt sich den ersten.
    private val root: File = File(StorageRoots.volumes(context).first { it.kind == RootKind.INTERN }.path)
    private val secret get() = File(root, "R17Geheim").path

    private class Sink : RecSink {
        val items = ArrayList<RecFound>()
        override var isCancelled = false
        override fun found(item: RecFound) { items += item }
        override fun progress(done: Long, total: Long) {}
        override fun unreadable(offset: Long, length: Long) {}
    }

    private fun put(path: String, bytes: ByteArray = byteArrayOf(1, 2, 3)) =
        File(root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun scan() = Sink().also { RecLeftovers.scan(context, it) }.items

    @Before fun setUp() {
        PrivateMode.leave()
        PrivateAreas.init(context)
        PrivateAreas.add(context, secret)
    }

    @After fun tearDown() {
        PrivateMode.leave()
        PrivateAreas.remove(context, secret)
        listOf("R17Geheim", "R17Offen", ".Orbitly-Papierkorb", "DCIM/.thumbnails").forEach { File(root, it).deleteRecursively() }
    }

    @Test fun ownTrashWithFormerPlaceButWithoutPrivateFiles() {
        put(".Orbitly-Papierkorb/a.txt")
        put(".Orbitly-Papierkorb/.a.txt.trashinfo", TrashInfo.format("${root.path}/R17Offen/a.txt", 1).toByteArray())
        put(".Orbitly-Papierkorb/b.txt")
        put(".Orbitly-Papierkorb/.b.txt.trashinfo", TrashInfo.format("$secret/b.txt", 1).toByteArray())
        put("R17Geheim/.trash/c.txt")
        put("R17Offen/.trashed-1700000000-d.txt")
        val items = scan()
        assertEquals(setOf("a.txt", "d.txt"), items.mapNotNull { it.name }.toSet())
        assertTrue(items.all { it.origin == RecOrigin.LEFTOVER && it.folder == "R17Offen" })
        PrivateMode.enter()
        assertEquals(setOf("a.txt", "b.txt", "c.txt", "d.txt"), scan().mapNotNull { it.name }.toSet())
    }

    @Test fun collectedPreviewBecomesCopyAndIsCleanedUp() {
        val image = listOf(
            0xFF, 0xD8, 0xFF, 0xC0, 0, 11, 8, 0, 16, 0, 16, 1, 1, 0x11, 0, 0xFF, 0xDA, 0, 8, 1, 1, 0, 0, 0x3F, 0, 5, 6, 7, 0xFF, 0xD9,
        ).map { it.toByte() }.toByteArray()
        val source = put("DCIM/.thumbnails/.thumbdata4-1", ByteArray(500) + image + ByteArray(500))
        val item = scan().single()
        val copy = File((item.location as RecLocation.FilePath).path)
        assertTrue(copy.path.startsWith(context.cacheDir.path))
        assertArrayEquals(image, copy.readBytes())
        assertEquals("Nur eine kleine Vorschau", item.note!!.take(24))
        source.delete()
        assertTrue(scan().isEmpty())
        assertTrue(!copy.exists())
    }
}
