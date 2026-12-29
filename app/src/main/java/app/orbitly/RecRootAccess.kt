package app.orbitly

import java.io.File
import java.io.IOException
import rikka.shizuku.Shizuku

/** Befehle über Shizuku, mit oder ohne Root. Kein Zusammensetzen für eine Shell: Jeder Teil ist ein eigenes Argument. */
internal object RecRootShizuku : RecRootRunner {
    override fun capture(command: RecRootCommand) = ShizukuBridge.exec(command.args.toTypedArray(), 10_000L)
    override fun start(command: RecRootCommand): Process = ShizukuBridge.startProcess(command.args.toTypedArray())

    /** Ändert sich, wenn Shizuku neu mit oder ohne Root gestartet wird. */
    fun userId(): Int = runCatching { Shizuku.getUid() }.getOrDefault(-1)
}

/** Befehle über `su`. Jeder Aufruf kann die Root-Abfrage zeigen, deshalb erst nach Auswahl durch den Menschen. */
internal class RecRootSu(private val su: String) : RecRootRunner {
    override fun capture(command: RecRootCommand): Pair<Int, String> = try {
        // Der erste Aufruf wartet auf die Antwort des Menschen in der Root-App.
        ShizukuBridge.collect(start(command), if (command.args.first() == "id") 60_000L else 15_000L)
    } catch (e: IOException) {
        Pair(-1, "")
    }

    override fun start(command: RecRootCommand): Process = ProcessBuilder(su, "-c", command.shellLine())
        .redirectError(File("/dev/null"))
        .start()

    companion object {
        private val DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/product/bin", "/debug_ramdisk", "/su/bin")

        /** Sucht nur nach der Datei und startet nichts. */
        fun find(): RecRootSu? = DIRS.map { "$it/su" }
            .firstOrNull { runCatching { File(it).exists() }.getOrDefault(false) }
            ?.let(::RecRootSu)
    }
}
