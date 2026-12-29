package app.orbitly

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Einer der wenigen erlaubten Befehle für Root und Shizuku. Der Konstruktor ist privat: Nur die Funktionen unten bauen Befehle,
 * und nur aus geprüften Gerätenamen und Zahlen. Es gibt keinen schreibenden Befehl.
 */
class RecRootCommand private constructor(val args: List<String>) {
    /** Für `su -c`. Alle Teile bestehen nur aus Zeichen ohne Bedeutung für die Shell. */
    fun shellLine(): String = args.joinToString(" ")

    companion object {
        private val SAFE = Regex("[A-Za-z0-9_./=-]+")
        private val DISK = Regex("mmcblk[0-9]{1,2}")
        private const val STREAM_BLOCK = 65536

        /** Einziges zugelassenes Muster für Kartenlaufwerke; Partitionen, Pfade und Zusätze fallen durch. */
        fun isDiskName(name: String): Boolean = DISK.matches(name)

        fun userId() = build("id", "-u")
        fun partitions() = build("cat", "/proc/partitions")
        fun blockDevices() = build("ls", "/sys/block")
        fun mounts() = build("cat", "/proc/1/mounts")
        fun ownMounts() = build("cat", "/proc/mounts")
        fun diskType(disk: String) = build("cat", "/sys/block/${checked(disk)}/device/type")
        fun diskSize(disk: String) = build("cat", "/sys/block/${checked(disk)}/size")
        fun sectorSize(disk: String) = build("cat", "/sys/block/${checked(disk)}/queue/logical_block_size")

        /** Fortlaufend ab Block [block] (je 64 KiB) bis zum Ende. */
        fun stream(disk: String, block: Long): RecRootCommand {
            require(block >= 0) { "Ungültiger Bereich" }
            return build("dd", "if=/dev/block/${checked(disk)}", "bs=$STREAM_BLOCK", "skip=$block")
        }

        /** Genau [count] Sektoren ab [lba]. */
        fun sectors(disk: String, sectorSize: Int, lba: Long, count: Int): RecRootCommand {
            require(lba >= 0 && count > 0 && sectorSize in 512..STREAM_BLOCK) { "Ungültiger Bereich" }
            return build("dd", "if=/dev/block/${checked(disk)}", "bs=$sectorSize", "skip=$lba", "count=$count")
        }

        private fun checked(disk: String): String {
            require(isDiskName(disk)) { "Ungültiger Gerätename" }
            return disk
        }

        private fun build(vararg args: String): RecRootCommand {
            require(args.all { SAFE.matches(it) }) { "Unerlaubtes Zeichen" }
            return RecRootCommand(args.toList())
        }
    }
}

/** Führt die Befehle über Shizuku oder `su` aus; im Test durch einen Nachbau ersetzt. */
interface RecRootRunner {
    /** Exit-Code und Ausgabe. */
    fun capture(command: RecRootCommand): Pair<Int, String>
    fun start(command: RecRootCommand): Process
}

data class RecRootDisk(val name: String, val sizeBytes: Long, val sectorSize: Int)

/** Zeile aus `/proc/mounts`. */
data class RecRootMount(val source: String, val target: String)

object RecRootLogic {
    data class Partition(val major: Int, val minor: Int, val kib: Long, val name: String)

    fun parsePartitions(text: String): List<Partition> = text.lines().mapNotNull { line ->
        val f = line.trim().split(Regex("\\s+"))
        if (f.size != 4) return@mapNotNull null
        Partition(
            major = f[0].toIntOrNull() ?: return@mapNotNull null,
            minor = f[1].toIntOrNull() ?: return@mapNotNull null,
            kib = f[2].toLongOrNull() ?: return@mapNotNull null,
            name = f[3],
        )
    }

    fun parseMounts(text: String): List<RecRootMount> = text.lines().mapNotNull { line ->
        val f = line.split(' ')
        if (f.size >= 3) RecRootMount(f[0], f[1]) else null
    }

    /** Gerätenummer des Datenträgers, den Android unter der Kennung [uuid] eingebunden hat. */
    fun volumeDevice(mounts: List<RecRootMount>, uuid: String): Pair<Int, Int>? = mounts.firstNotNullOfOrNull { m ->
        if (!m.target.equals("/mnt/media_rw/$uuid", ignoreCase = true)) return@firstNotNullOfOrNull null
        val hit = Regex("/dev/block/vold/public:([0-9]{1,6}),([0-9]{1,8})").matchEntire(m.source)
            ?: return@firstNotNullOfOrNull null
        hit.groupValues[1].toInt() to hit.groupValues[2].toInt()
    }

    /** `mmcblk1p1` und `mmcblk1` gehören zu `mmcblk1`; alles andere null. */
    fun diskOf(partition: String): String? =
        Regex("(mmcblk[0-9]{1,2})(p[0-9]{1,3})?").matchEntire(partition)?.groupValues?.get(1)

    /**
     * Sucht das Laufwerk der Karte. [uuid] null = Android kennt kein Dateisystem darauf.
     * null, wenn es keine oder keine eindeutige Karte gibt. Interner Speicher (Typ MMC, UFS) wird nie geliefert.
     * Ohne Root sind manche Angaben gesperrt. Dann zählt nur, was Android selbst als Wechseldatenträger einbindet.
     */
    fun findCard(runner: RecRootRunner, uuid: String?): RecRootDisk? {
        val partitions = runner.text(RecRootCommand.partitions())?.let(::parsePartitions).orEmpty()
        val listed = runner.text(RecRootCommand.blockDevices())?.split(Regex("\\s+"))?.toSet()
        val mounts = (runner.text(RecRootCommand.mounts()) ?: runner.text(RecRootCommand.ownMounts()))
            ?.let(::parseMounts).orEmpty()
        val types = partitions.map { it.name }.distinct()
            .filter { RecRootCommand.isDiskName(it) && (listed == null || it in listed) && !isSystemDisk(it, mounts) }
            .associateWith { runner.text(RecRootCommand.diskType(it))?.trim() }

        val device = uuid?.let { volumeDevice(mounts, it) }
        val name = if (device != null) {
            partitions.firstOrNull { it.major == device.first && it.minor == device.second }
                ?.let { diskOf(it.name) }
                ?.takeIf { it in types && (types[it] == null || types[it] == "SD") }
        } else {
            types.filterValues { it == "SD" }.keys.singleOrNull()
        } ?: return null

        val kib = partitions.first { it.name == name }.kib
        // Der Kernel zählt hier immer in 512-Byte-Einheiten.
        val units = runner.text(RecRootCommand.diskSize(name))?.trim()?.toLongOrNull()
            ?: kib.takeIf { it in 1..Long.MAX_VALUE / 1024 }?.times(2) ?: return null
        val sector = runner.text(RecRootCommand.sectorSize(name)).let { if (it == null) 512 else it.trim().toIntOrNull() }
        if (sector == null || sector !in 512..RecBufferedSource.MAX_SECTOR || sector and (sector - 1) != 0) return null
        if (units !in 1..Long.MAX_VALUE / 512 || (units * 512) % sector != 0L) return null
        return RecRootDisk(name, units * 512, sector)
    }

    sealed interface Access {
        class Open(val runner: RecRootRunner, val disk: RecRootDisk) : Access
        data object ShizukuFailed : Access
        data object RootDenied : Access
        data object NotReadable : Access
        data object NoWay : Access
    }

    /**
     * Erst Shizuku ausprobieren, nur bei Misserfolg `su`: Nur `su` zeigt eine Abfrage. [shizuku] null = nicht erlaubt,
     * [su] null = nicht vorhanden. Erst nach Auswahl der Karte durch den Menschen aufrufen.
     */
    fun access(uuid: String?, shizuku: RecRootRunner?, su: RecRootRunner?): Access {
        shizuku?.let { runner -> readableCard(runner, uuid)?.let { return Access.Open(runner, it) } }
        if (su == null) return if (shizuku != null) Access.ShizukuFailed else Access.NoWay
        val (code, id) = su.capture(RecRootCommand.userId())
        if (code != 0 || id.trim() != "0") return Access.RootDenied
        return readableCard(su, uuid)?.let { Access.Open(su, it) } ?: Access.NotReadable
    }

    fun readableCard(runner: RecRootRunner, uuid: String?): RecRootDisk? =
        findCard(runner, uuid)?.takeIf { canRead(runner, it) }

    /** Kleiner echter Leseversuch: Das Ergebnis entscheidet, nicht die Benutzerkennung. */
    fun canRead(runner: RecRootRunner, disk: RecRootDisk): Boolean {
        val reader = RecRootReader(runner, disk, timeoutMs = 5_000)
        return try {
            reader.readAt(0, ByteArray(disk.sectorSize), 0, disk.sectorSize)
            true
        } catch (e: IOException) {
            false
        } finally {
            reader.close()
        }
    }

    private fun isSystemDisk(disk: String, mounts: List<RecRootMount>): Boolean = mounts.any { m ->
        (m.target == "/" || SYSTEM_DIRS.any { m.target == it || m.target.startsWith("$it/") }) &&
            diskOf(m.source.substringAfterLast('/')) == disk
    }

    private val SYSTEM_DIRS = listOf("/data", "/system", "/vendor", "/product", "/metadata", "/cache", "/persist")

    private fun RecRootRunner.text(command: RecRootCommand): String? =
        capture(command).let { (code, out) -> if (code == 0) out else null }
}

/**
 * Liest die Karte über `dd`. Fortlaufendes Lesen nutzt einen einzigen Prozess, denn jeder Root-Aufruf kostet Zeit;
 * kleine Stücke (Umgebung defekter Sektoren) werden einzeln und genau gelesen.
 */
class RecRootReader(
    private val runner: RecRootRunner,
    private val disk: RecRootDisk,
    private val timeoutMs: Long = 30_000,
) : RecRawReader {
    override val sizeBytes = disk.sizeBytes
    override val sectorSize = disk.sectorSize

    private var process: Process? = null
    private var input: InputStream? = null
    private var position = 0L
    private val watchdog: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "RecRootWatchdog").apply { isDaemon = true }
    }

    override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int) {
        require(offset >= 0 && length > 0 && offset <= sizeBytes - length) { "Außerhalb des Datenträgers" }
        require(offset % sectorSize == 0L && length % sectorSize == 0) { "Nicht an Sektoren ausgerichtet" }
        try {
            if (length < STREAM_MIN) {
                stop()
                launch(RecRootCommand.sectors(disk.name, sectorSize, offset / sectorSize, length / sectorSize), offset)
                fill(buffer, bufferOffset, length)
                stop()
            } else {
                if (input == null || offset < position || offset - position > SKIP_MAX) {
                    stop()
                    launch(RecRootCommand.stream(disk.name, offset / BLOCK), offset / BLOCK * BLOCK)
                }
                val scratch = ByteArray(8192)
                while (position < offset) fill(scratch, 0, minOf(scratch.size.toLong(), offset - position).toInt())
                fill(buffer, bufferOffset, length)
            }
        } catch (e: IOException) {
            stop()
            if (!isPresent()) throw RecSourceGoneException(RecUsbTexts.CARD_REMOVED)
            throw e
        }
    }

    private fun launch(command: RecRootCommand, start: Long) {
        val p = runner.start(command)
        process = p
        input = p.inputStream
        position = start
    }

    private fun fill(buffer: ByteArray, offset: Int, length: Int) {
        val stream = input ?: throw IOException("Kein Lesevorgang")
        val running = process
        // Hängt das Lesen, beendet der Wächter den Prozess; das Lesen endet dann mit einem Fehler.
        val guard = watchdog.schedule(
            {
                runCatching { running?.destroy() }
                runCatching { stream.close() }
            },
            timeoutMs, TimeUnit.MILLISECONDS,
        )
        try {
            var done = 0
            while (done < length) {
                val n = stream.read(buffer, offset + done, length - done)
                if (n < 0) throw IOException("Abschnitt nicht lesbar")
                done += n
                position += n
            }
        } finally {
            guard.cancel(false)
        }
    }

    /** Prüft die Kernel-Liste; ist sie selbst nicht lesbar, gilt die Karte als vorhanden (nur ein Lesefehler). */
    private fun isPresent(): Boolean {
        val (code, out) = runner.capture(RecRootCommand.partitions())
        if (code != 0) return true
        val kib = RecRootLogic.parsePartitions(out).firstOrNull { it.name == disk.name }?.kib ?: return false
        return kib == disk.sizeBytes / 1024
    }

    private fun stop() {
        runCatching { input?.close() }
        runCatching { process?.destroy() }
        input = null
        process = null
    }

    override fun close() {
        stop()
        watchdog.shutdownNow()
    }

    private companion object {
        const val BLOCK = 65536L
        const val STREAM_MIN = 256 * 1024
        const val SKIP_MAX = 4L * 1024 * 1024
    }
}

/** Texte für die Oberfläche. */
object RecRootTexts {
    private const val USB_READER = "Stecke die Karte in einen USB-Kartenleser und schließe ihn an."

    /** Weder Shizuku noch Root vorhanden. */
    const val NO_ACCESS =
        "Android gibt Apps keinen direkten Zugriff auf eine Karte im Gerät. $USB_READER Das geht ohne Root. " +
            "Alternativ geht es mit Root-Rechten, auf manchen Geräten auch mit Shizuku."
    const val SHIZUKU_NOT_ALLOWED =
        "Erlaube der App zuerst Shizuku. Dann probiert sie, ob sich die Karte direkt lesen lässt; " +
            "auf vielen Geräten klappt das nicht. Sicherer ist ein USB-Kartenleser."
    const val SHIZUKU_FAILED =
        "Shizuku darf die Karte auf diesem Gerät nicht direkt lesen, gelöschte Dateien lassen sich so nicht suchen. " +
            "$USB_READER Alternativ geht es mit Root-Rechten."
    const val ROOT_DENIED = "Die App hat keine Root-Rechte bekommen. Erlaube sie in deiner Root-App. Oder: $USB_READER"
    const val CARD_NOT_READABLE = "Die Karte im Gerät lässt sich nicht direkt lesen. $USB_READER"
}
