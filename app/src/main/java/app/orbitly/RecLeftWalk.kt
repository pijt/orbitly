package app.orbitly

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes

/** Grenzen einer Restesuche, damit auch riesige oder kaputte Ordnerbäume enden. */
data class RecLeftLimits(
    val maxDepth: Int = 32,
    val maxEntries: Long = 500_000,
    val maxFound: Int = 20_000,
    /** So viel wird je Sammeldatei gelesen. */
    val maxThumbDataBytes: Long = 2L * 1024 * 1024 * 1024,
    val maxCopies: Int = 5_000,
    val maxCopyBytes: Long = 64L * 1024 * 1024,
)

enum class RecLeftPlace { SYSTEM_TRASHED, TRASH_FOLDER, THUMBNAIL, THUMB_DATA }

/** Datei an einem Ort, an dem Reste liegen. [trashRoot] nur bei [RecLeftPlace.TRASH_FOLDER]. */
data class RecLeftEntry(
    val place: RecLeftPlace,
    val volumeRoot: String,
    val path: String,
    val name: String,
    val size: Long,
    val modifiedAt: Long,
    val trashRoot: String? = null,
    /** Nur über Shizuku lesbar. */
    val viaShell: Boolean = false,
)

/**
 * Geht einen Datenträger durch und meldet Dateien aus Papierkörben und Vorschau-Ordnern. Folgt nie Verknüpfungen, liest nur.
 * [skip] schließt Ordner und Dateien samt Inhalt aus (Privates, gesperrte Bereiche).
 */
class RecLeftWalk(
    private val limits: RecLeftLimits,
    private val isCancelled: () -> Boolean,
    private val skip: (String) -> Boolean,
    private val onVisit: (Long) -> Unit,
    private val onEntry: (RecLeftEntry) -> Unit,
) {
    /** Angesehene Einträge über alle Datenträger. */
    var visited = 0L
        private set

    /** Ordner, die sich nicht öffnen ließen. */
    var unreadableDirs = 0
        private set

    /** Eine Grenze wurde erreicht, die Suche ist also unvollständig. */
    var limited = false
        private set

    private class Dir(val path: Path, val depth: Int, val trashRoot: String?, val thumbs: Boolean)

    fun walk(volumeRoot: String) {
        val root = volumeRoot.trimEnd('/')
        if (skip(root)) return
        val stack = ArrayDeque<Dir>()
        stack.addLast(Dir(Paths.get(root), 0, null, false))
        while (stack.isNotEmpty()) {
            if (isCancelled()) return
            val dir = stack.removeLast()
            val special = ArrayList<Dir>()
            try {
                Files.newDirectoryStream(dir.path).use { kids ->
                    for (kid in kids) {
                        if (isCancelled()) return
                        if (visited >= limits.maxEntries) { limited = true; return }
                        visited++
                        if (visited % 200 == 0L) onVisit(visited)
                        visit(root, dir, kid, stack, special)
                    }
                }
            } catch (e: IOException) {
                unreadableDirs++
            } catch (e: DirectoryIteratorException) {
                unreadableDirs++
            } catch (e: SecurityException) {
                unreadableDirs++
            }
            // Papierkörbe und Vorschau-Ordner zuerst, falls später eine Grenze greift
            stack.addAll(special)
        }
    }

    private fun visit(root: String, dir: Dir, kid: Path, stack: ArrayDeque<Dir>, special: MutableList<Dir>) {
        val attrs = try {
            Files.readAttributes(kid, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (e: IOException) {
            return // inzwischen verschwunden oder nicht lesbar
        } catch (e: SecurityException) {
            return
        }
        if (attrs.isSymbolicLink || attrs.isOther) return
        val path = kid.toString()
        val name = kid.fileName?.toString() ?: return
        if (skip(path)) return
        if (attrs.isDirectory) {
            val kind = RecLeftLogic.dirKind(name)
            // Vorschauen von Papierkorb-Inhalten sind keine eigenen Funde
            if (dir.trashRoot != null && kind == RecLeftDirKind.THUMBNAILS) return
            if (RecLeftLogic.isMusicThumbDir(root, path)) return
            if (dir.depth + 1 > limits.maxDepth) { limited = true; return }
            val trash = dir.trashRoot ?: path.takeIf { kind == RecLeftDirKind.TRASH }
            val next = Dir(kid, dir.depth + 1, trash, trash == null && (dir.thumbs || kind == RecLeftDirKind.THUMBNAILS))
            if (kind == RecLeftDirKind.NORMAL) stack.addLast(next) else special += next
            return
        }
        if (attrs.size() <= 0) return // leer: nichts zu retten
        val place = when {
            RecLeftLogic.parseTrashed(name) != null -> RecLeftPlace.SYSTEM_TRASHED
            dir.trashRoot != null ->
                if (RecLeftLogic.isTrashBookkeeping(name, dir.trashRoot.substringAfterLast('/'))) return else RecLeftPlace.TRASH_FOLDER
            RecLeftLogic.isThumbData(name) -> RecLeftPlace.THUMB_DATA
            dir.thumbs -> RecLeftPlace.THUMBNAIL
            else -> return
        }
        onEntry(
            RecLeftEntry(
                place = place, volumeRoot = root, path = path, name = name, size = attrs.size(),
                modifiedAt = attrs.lastModifiedTime().toMillis(), trashRoot = dir.trashRoot,
            ),
        )
    }
}
