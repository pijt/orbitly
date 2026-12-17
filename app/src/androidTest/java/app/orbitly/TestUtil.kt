package app.orbitly

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail

object TestUtil {
    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val context: Context get() = instrumentation.targetContext
    val pkg: String get() = context.packageName

    /** Ohne dieses Flag schaltet UiAutomation alle Bedienungshilfen-Dienste ab. */
    private val uiAutomation get() =
        instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    /** Führt einen Shell-Befehl mit Shell-Rechten aus und wartet auf das Ende. */
    fun shell(command: String): String {
        val pfd = uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    fun eventually(timeoutMs: Long = 10_000, what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (runCatching(check).getOrDefault(false)) return
            Thread.sleep(250)
        }
        fail("Zeitüberschreitung: $what")
    }

    /** Bildschirmfoto nach /sdcard/orb-shots, das die CI als Ergebnis einsammelt. */
    fun screenshot(name: String) {
        shell("mkdir -p /sdcard/orb-shots")
        shell("screencap -p /sdcard/orb-shots/$name.png")
    }

    fun grantOverlayAndNotifications() {
        shell("appops set $pkg SYSTEM_ALERT_WINDOW allow")
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
    }

    fun windowMentions(): Int =
        shell("dumpsys window windows").split(pkg).size - 1

    /**
     * Ruhiger Ausgangszustand vor Oberflächen-Tests: Bildschirm an, Sperre weg, Systemdialoge und
     * Benachrichtigungsleiste zu, schwebender Button aus. Fehler dabei werden ignoriert.
     */
    fun prepareScreen() {
        runCatching { context.stopService(android.content.Intent(context, OverlayService::class.java)) }
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("cmd statusbar collapse")
        shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
        Thread.sleep(500)
    }

    /** Eine Zeile für Fehlermeldungen: welche Activity ist oben, wer hat den Fokus. */
    fun focusInfo(): String = runCatching {
        val focus = shell("dumpsys window").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it }
            .joinToString(" | ") { it.trim() }
        val resumed = shell("dumpsys activity activities").lines().firstOrNull { "ResumedActivity" in it }?.trim()
        val dump = runCatching {
            shell("uiautomator dump /sdcard/diag.xml")
            Regex("text=\"([^\"]+)\"").findAll(shell("cat /sdcard/diag.xml")).map { it.groupValues[1] }
                .filter { it.isNotBlank() }.take(60).joinToString(" | ")
        }.getOrDefault("kein Dump")
        "Fokus: [$focus] Resumed: [$resumed] Bildschirmtexte: [$dump]"
    }.getOrDefault("Fokus unbekannt")
}
