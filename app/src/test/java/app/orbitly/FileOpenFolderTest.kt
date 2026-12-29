package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileOpenFolderTest {
    private val root = "/storage/emulated/0"
    private val ext = "com.android.externalstorage.documents"
    private val tree = mapOf(
        root to listOf("DCIM", "Download", ".versteckt", "geheim", "brief.txt"),
        "$root/DCIM" to listOf("Camera", "Privat"),
        "$root/DCIM/Camera" to emptyList(),
        "$root/DCIM/Privat" to listOf("Unter"),
        "$root/DCIM/Privat/Unter" to emptyList(),
        "$root/Download" to emptyList(),
        "$root/.versteckt" to listOf("Unter"),
        "$root/.versteckt/Unter" to emptyList(),
        "$root/geheim" to listOf("Unter"),
        "$root/geheim/Unter" to emptyList(),
    )

    private fun open(raw: String, private: Boolean = false, links: Map<String, String> = emptyMap()) = FileOpenFolderLogic.resolve(
        raw = raw,
        volumes = listOf(root, "/storage/1234-ABCD"),
        privateActive = private,
        canonical = { links[it] ?: it },
        names = { tree[it] },
        isDir = { it in tree },
        hidden = { it == "$root/DCIM/Privat" || HideRulesLogic.matchesName(HideRulesLogic.fileName(it), "geheim") },
    )

    @Test fun vorhandenerOrdner() {
        assertEquals("$root/DCIM/Camera", open("$root/DCIM/Camera/"))
        assertEquals("$root/Download", open("/sdcard/Download"))
        assertEquals(root, open(root))
    }

    @Test fun nurVorhandeneOrdnerAufDatentraegern() {
        assertNull(open(""))
        assertNull(open("Download"))
        assertNull(open("$root/fehlt"))
        assertNull(open("$root/brief.txt"))
        assertNull(open("/"))
        assertNull(open("/data/data/app.orbitly/shared_prefs"))
        assertNull(open("$root/Download/../../../../data/data"))
        assertNull(open("$root/Download\u0000x"))
        assertNull(open("$root/Download", links = mapOf("$root/Download" to "/data/data/app.orbitly")))
    }

    @Test fun privatesNurImPrivatModus() {
        for (p in listOf("DCIM/Privat", "DCIM/Privat/Unter", "dcim/PRIVAT", "Download/../DCIM/Privat", ".versteckt", ".versteckt/Unter", "geheim/Unter")) {
            assertNull(p, open("$root/$p"))
        }
        assertEquals("$root/DCIM/Privat", open("$root/dcim/PRIVAT", private = true))
        assertEquals("$root/.versteckt/Unter", open("$root/.versteckt/Unter", private = true))
    }

    @Test fun verknuepfungAufPrivatenOrdner() {
        assertNull(open("$root/Download", links = mapOf("$root/Download" to "$root/DCIM/Privat")))
    }

    private fun uri(authority: String?, vararg seg: String) =
        FileOpenFolderLogic.pathFromUri("content", authority, "/" + seg.joinToString("/"), seg.toList(), root)

    @Test fun ordnerIntents() {
        assertEquals("/x/y", FileOpenFolderLogic.pathFromUri("file", "", "/x/y", listOf("x", "y"), root))
        assertEquals("$root/DCIM/Camera", uri(ext, "document", "primary:DCIM/Camera"))
        assertEquals("$root/DCIM", uri(ext, "tree", "primary:DCIM"))
        assertEquals("$root/DCIM/Camera", uri(ext, "tree", "primary:DCIM", "document", "primary:DCIM/Camera"))
        assertEquals(root, uri(ext, "root", "primary"))
        assertEquals("/storage/1234-ABCD/Musik", uri(ext, "document", "1234-ABCD:Musik"))
        assertEquals("$root/Documents/a", uri(ext, "document", "home:a"))
        val dl = "com.android.providers.downloads.documents"
        assertEquals("$root/Download/a", uri(dl, "document", "raw:$root/Download/a"))
        assertEquals("$root/Download", uri(dl, "root", "downloads"))
        assertNull(uri("fremd.app.files", "document", "primary:DCIM"))
        assertNull(uri(ext, "document"))
        assertNull(FileOpenFolderLogic.pathFromUri("http", "a.de", "/x", listOf("x"), root))
        assertNull(FileOpenFolderLogic.pathFromUri(null, null, null, emptyList(), root))
    }

    @Test fun regelTrifftAuchUnterordner() {
        val hit: (String) -> Boolean = { it.endsWith("/geheim") }
        assertTrue(FileNavLogic.anyLevel("/a/geheim/b/c/", hit))
        assertTrue(FileNavLogic.anyLevel("/a/geheim", hit))
        assertFalse(FileNavLogic.anyLevel("/a/b", hit))
        assertFalse(FileNavLogic.anyLevel("", hit))
    }
}
