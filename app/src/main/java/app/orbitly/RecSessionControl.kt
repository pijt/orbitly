package app.orbitly

import android.content.Context
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Alles, was die Oberfläche von Quellen und Suchverfahren braucht. Tests setzen in [RecControl.gateway] eigene Quellen ein. */
interface RecGateway {
    fun sources(context: Context): List<RecSourceInfo>
    fun open(context: Context, info: RecSourceInfo): RecOpenResult
    fun imageFile(context: Context, uri: Uri): RecSourceInfo?
    fun physicalIdOf(context: Context, path: String): String?
    fun volumes(source: RecBlockSource): List<RecVolume>
    fun entryScanner(volume: RecVolume): RecScanner
    fun contentScanner(kinds: Set<RecKind>): RecScanner
    fun leftovers(context: Context, sink: RecSink, useShizuku: Boolean)

    /** Was der letzten Reste-Suche fehlte, oder null. */
    fun leftoversHint(context: Context): String?
    fun shellState(context: Context): RecShellState
    fun requestShell()
    fun copyShell(path: String, out: OutputStream, isCancelled: () -> Boolean): Long
}

/** Stand von Shizuku, wie ihn die Startseite zeigt. */
enum class RecShellState { NOT_INSTALLED, NOT_RUNNING, NOT_ALLOWED, READY }

/** Die echten Quellen und Suchverfahren. */
open class RecDeviceGateway : RecGateway {
    override fun sources(context: Context) = RecSources.list(context)
    override fun open(context: Context, info: RecSourceInfo) = RecSources.open(context, info)
    override fun imageFile(context: Context, uri: Uri) = RecSources.imageFile(context, uri)
    override fun physicalIdOf(context: Context, path: String) = RecSources.physicalIdOf(context, path)
    override fun volumes(source: RecBlockSource) = RecVolumes.list(source)
    override fun entryScanner(volume: RecVolume): RecScanner = RecFatScanner(volume)

    // Ohne „skip“: Gelöschte Einträge können überschrieben sein; was dort heute liegt, soll die gründliche Suche finden.
    // Doppelte Funde führt RecCollector zusammen.
    override fun contentScanner(kinds: Set<RecKind>): RecScanner = RecCarver(kinds = kinds)
    override fun leftovers(context: Context, sink: RecSink, useShizuku: Boolean) = RecLeftovers.scan(context, sink, useShizuku)
    override fun leftoversHint(context: Context): String? =
        listOfNotNull(RecLeftovers.accessHint(context), RecLeftovers.scanHint()).joinToString(" ").ifEmpty { null }

    override fun shellState(context: Context): RecShellState = when {
        RecShell.available() -> if (RecShell.hasPermission()) RecShellState.READY else RecShellState.NOT_ALLOWED
        isInstalled(context, ShizukuGuide.PACKAGE) -> RecShellState.NOT_RUNNING
        else -> RecShellState.NOT_INSTALLED
    }

    override fun requestShell() = RecShell.requestPermission()
    override fun copyShell(path: String, out: OutputStream, isCancelled: () -> Boolean): Long = RecShell.copyTo(path, out, isCancelled)

    private fun isInstalled(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
}

/** Geöffneter Datenträger vor dem Start der Suche. */
class RecOpened(val info: RecSourceInfo, val source: RecSharedSource, val volumes: List<RecVolume>) {
    val quickPossible: Boolean get() = volumes.any { it.supported }
}

/** Wo der Ablauf gerade steht. Bewusst keine Datenklassen: verglichen wird die Instanz. */
sealed interface RecStage {
    class Start(val message: String? = null) : RecStage
    class Devices(val message: String? = null) : RecStage

    /** USB: Vor dem Öffnen muss der Mensch bestätigen, dass der Speicher ausgeworfen ist. */
    class Eject(val info: RecSourceInfo) : RecStage
    class Opening(val info: RecSourceInfo?) : RecStage
    class Permission(val info: RecSourceInfo) : RecStage
    class Choose(val opened: RecOpened) : RecStage
    class Search(val session: RecSession) : RecStage
}

/** Ergebnis der Prüfung eines Zielordners. */
data class RecTargetInfo(
    val path: String,
    val verdict: RecTargetVerdict,
    val neededBytes: Long,
    val freeBytes: Long,
) {
    val missingBytes: Long get() = RecSpace.missing(neededBytes, freeBytes)
}

/**
 * Ablauf der Wiederherstellung, unabhängig von der Activity: überlebt Drehen und Verlassen.
 * Suchen und Speichern laufen als Aufgaben über [Jobs]; deren Texte enthalten nie Dateinamen.
 */
object RecControl {
    private const val PREFS = "recover_state"
    private const val KEY_RUNNING = "running"
    private const val KEY_FOLDER = "folder"
    const val FOLDER = "Orbitly-Wiederhergestellt"

    @Volatile var gateway: RecGateway = RecDeviceGateway()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _stage = MutableStateFlow<RecStage>(RecStage.Start())
    val stage: StateFlow<RecStage> = _stage

    private var checkedInterruption = false

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Hat Android die App mitten in Suche oder Speichern beendet? Einmal je App-Start prüfen und sagen. */
    fun checkInterrupted(context: Context) {
        if (checkedInterruption) return
        checkedInterruption = true
        val p = prefs(context)
        val what = p.getString(KEY_RUNNING, null) ?: return
        val folder = p.getString(KEY_FOLDER, null)
        p.edit().clear().apply()
        val message = if (what == "save") {
            HideRules.init(context)
            PrivateAreas.init(context)
            RecTexts.saveInterrupted(RecPrivacy.folderToName(folder, HideRules::isHiddenPath)?.let { DownloadsLogic.friendlyFolder("$it/x") })
        } else {
            "Die letzte Suche wurde unterbrochen, weil die App beendet wurde. Am Datenträger wurde nichts verändert. Bitte neu starten."
        }
        val current = _stage.value
        if (current is RecStage.Start) _stage.compareAndSet(current, RecStage.Start(message))
        if (folder != null) scope.launch {
            // Nur die eigenen halbfertigen Teildateien, erkennbar an der Endung.
            File(folder).listFiles()?.filter { it.isFile && it.name.endsWith(RecSaver.PART) }?.forEach { it.delete() }
        }
    }

    fun showStart(message: String? = null) = leaveTo(RecStage.Start(message))

    fun showDevices(message: String? = null) = leaveTo(RecStage.Devices(message))

    /** Verlässt den bisherigen Schritt und gibt eine geöffnete Quelle frei. */
    private fun leaveTo(target: RecStage) {
        // Austauschen in einem Zug: Wird im selben Moment das Öffnen fertig, bliebe die Quelle sonst für immer offen.
        val old = _stage.getAndUpdate { now ->
            val used = when (now) {
                is RecStage.Opening -> now.info
                is RecStage.Choose -> now.opened.info
                is RecStage.Search -> now.session.info
                else -> null
            }
            if (used?.type == RecSourceType.USB_STORAGE) withReplugNote(target) else target
        }
        when (old) {
            is RecStage.Choose -> scope.launch { old.opened.source.close() }
            is RecStage.Search -> {
                Jobs.cancel(old.session.searchJob)
                Jobs.cancel(old.session.saveJob)
                scope.launch { old.session.close() }
            }
            else -> Unit
        }
    }

    /** Nach dem Freigeben sagen, dass Android den Speicher erst nach neuem Einstecken wieder zeigt. */
    private fun withReplugNote(next: RecStage): RecStage {
        fun text(m: String?) = listOfNotNull(m, RecUsbTexts.AFTER_CLOSE).joinToString(" ")
        return when (next) {
            is RecStage.Start -> RecStage.Start(text(next.message))
            is RecStage.Devices -> RecStage.Devices(text(next.message))
            else -> next
        }
    }

    /** Quelle angetippt: bei USB zuerst die Bestätigung zum Auswerfen, sonst gleich öffnen. */
    fun choose(context: Context, info: RecSourceInfo) {
        if (info.type == RecSourceType.USB_STORAGE) leaveTo(RecStage.Eject(info)) else open(context, info)
    }

    fun openImage(context: Context, uri: Uri) {
        val app = context.applicationContext
        val opening = RecStage.Opening(null)
        leaveTo(opening)
        scope.launch {
            val info = runCatching { gateway.imageFile(app, uri) }.getOrNull()
            val blocked = info?.blockedReason
            when {
                info == null -> _stage.compareAndSet(
                    opening, RecStage.Start("Diese Datei lässt sich nicht als Abbild öffnen. Bitte eine Datei wie .img, .dd oder .bin wählen."),
                )
                blocked != null -> _stage.compareAndSet(opening, RecStage.Start(blocked))
                else -> openNow(app, info, opening)
            }
        }
    }

    /** Bei USB erst nach der Bestätigung aus [RecStage.Eject] aufrufen. */
    fun open(context: Context, info: RecSourceInfo) {
        val app = context.applicationContext
        val opening = RecStage.Opening(info)
        leaveTo(opening)
        scope.launch { openNow(app, info, opening) }
    }

    private fun openNow(app: Context, info: RecSourceInfo, opening: RecStage) {
        fun failed(text: String) =
            if (info.type == RecSourceType.IMAGE_FILE) RecStage.Start(text) else RecStage.Devices(text)
        val result = try {
            gateway.open(app, info)
        } catch (e: Exception) {
            RecOpenResult.Failed("Der Datenträger ließ sich nicht öffnen. Bitte neu einstecken und noch einmal versuchen.")
        }
        when (result) {
            is RecOpenResult.Failed -> _stage.compareAndSet(opening, failed(result.message))
            is RecOpenResult.PermissionRequested -> _stage.compareAndSet(opening, RecStage.Permission(info))
            is RecOpenResult.Opened -> {
                val shared = RecSharedSource(result.source)
                // Unbekannt oder beschädigt: dann bleibt die gründliche Suche.
                val volumes = runCatching { gateway.volumes(shared) }.getOrDefault(emptyList())
                val next = if (shared.isLost) failed("Der Datenträger ist nicht mehr erreichbar. Bitte neu einstecken.")
                else RecStage.Choose(RecOpened(info, shared, volumes))
                if (!_stage.compareAndSet(opening, next) || next !is RecStage.Choose) shared.close()
            }
        }
    }

    /** Hat ein angeschlossenes USB-Gerät inzwischen die Erlaubnis? Fragt nur nach, zeigt keinen Dialog. */
    fun usbAllowed(context: Context): Boolean = runCatching {
        val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
        usb.deviceList.values.any { usb.hasPermission(it) }
    }.getOrDefault(false)

    private val watchPrivateMode by lazy {
        // Funde aus dem Privat-Modus dürfen danach nicht in der Liste stehen bleiben.
        PrivateMode.addListener { on ->
            val now = _stage.value
            if (!on && now is RecStage.Search && now.session.isPrivate) showStart()
        }
    }

    fun startLeftovers(context: Context, useShizuku: Boolean = true) {
        // Doppeltes Antippen: Die erste Suche läuft schon.
        val from = _stage.value as? RecStage.Start ?: return
        watchPrivateMode
        val app = context.applicationContext
        val session = RecSession("Reste auf diesem Gerät", info = null, source = null, isPrivate = PrivateMode.active)
        val search = RecStep("Reste auf diesem Gerät", hint = { gateway.leftoversHint(app) }) { sink ->
            HideRules.init(app)
            PrivateAreas.init(app)
            val visible = object : RecSink by sink {
                override fun found(item: RecFound) {
                    val rules = HideRules.current()
                    val hasRules = rules.files.isNotEmpty() || rules.patterns.isNotEmpty() || PrivateAreas.all().isNotEmpty()
                    if (RecPrivacy.mayShow(item, hasRules, PrivateMode.active)) sink.found(item)
                }
            }
            gateway.leftovers(app, visible, useShizuku)
        }
        launchSearch(app, session, listOf(search), from)
    }

    fun startSearch(context: Context, opened: RecOpened, thorough: Boolean, kinds: Set<RecKind>) {
        val from = (_stage.value as? RecStage.Choose)?.takeIf { it.opened === opened } ?: return
        val session = RecSession(opened.info.title, opened.info, opened.source, kinds)
        val steps = ArrayList<RecStep>()
        val readable = opened.volumes.filter { it.supported }
        readable.forEachIndexed { i, v ->
            val label = "Gelöschte Einträge" + if (readable.size > 1) " (Bereich ${i + 1})" else ""
            steps += RecStep(label) { gateway.entryScanner(v).scan(opened.source, it) }
        }
        if (thorough) steps += RecStep("Suche am Inhalt") { gateway.contentScanner(kinds).scan(opened.source, it) }
        if (steps.isEmpty()) return
        launchSearch(context.applicationContext, session, steps, from)
    }

    private fun launchSearch(app: Context, session: RecSession, steps: List<RecStep>, from: RecStage) {
        if (!_stage.compareAndSet(from, RecStage.Search(session))) return
        prefs(app).edit().putString(KEY_RUNNING, "search").remove(KEY_FOLDER).apply()
        session.searchJob = Jobs.submit(
            context = app,
            kind = JobKind.ANALYSIS,
            title = "Suche nach gelöschten Dateien",
            work = { ctx ->
                val phase = session.run(
                    steps = steps,
                    isCancelled = { ctx.isCancelled },
                    report = { percent, eta, count ->
                        ctx.report(OpProgress(0L, 0L, foundText(count), percent ?: 0, if (percent == null) 0 else 100, 0L, eta))
                    },
                )
                val count = foundText(session.search.value.items.size)
                when (phase) {
                    RecPhase.CANCELLED -> throw CancellationException("Abgebrochen")
                    RecPhase.LOST -> JobOutcome.failed("Der Datenträger ist nicht mehr erreichbar. Bis dahin: $count.")
                    RecPhase.FAILED -> JobOutcome.failed("Der Datenträger ließ sich nicht auswerten.")
                    else -> JobOutcome("Suche beendet: $count")
                }
            },
            onDone = { info, _ ->
                // Greift, wenn die Aufgabe abgebrochen wurde, bevor sie anlief, oder unerwartet endete.
                session.finish(if (info.state == JobState.CANCELLED) RecPhase.CANCELLED else RecPhase.FAILED)
                clearMarker(app, session)
            },
        )
    }

    /** Nur für die aktuelle Suche: Eine ältere, gerade abgebrochene darf die Merkung der neuen nicht löschen. */
    private fun clearMarker(app: Context, session: RecSession) {
        val now = _stage.value
        if (now !is RecStage.Search || now.session === session) prefs(app).edit().clear().apply()
    }

    fun foundText(count: Int): String = if (count == 1) "1 Fund" else "$count Funde"

    /** Vorgabe: Download/Orbitly-Wiederhergestellt/<Datum Uhrzeit>, noch nicht angelegt und noch nicht vorhanden. */
    fun defaultTarget(): String {
        @Suppress("DEPRECATION")
        val base = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
        return File(base, FileNaming.unique(RecNames.folder(System.currentTimeMillis())) { File(base, it).exists() }).path
    }

    /** Prüft Platz und Lage des Ziels; blockierend, legt nichts an. */
    fun checkTarget(context: Context, session: RecSession, items: List<RecEntry>, path: String): RecTargetInfo {
        val existing = DownloadTargetLogic.existingAncestor(path, { File(it).isDirectory })
        val targetId = if (session.info == null) null else runCatching { gateway.physicalIdOf(context, existing) }.getOrNull()
        return RecTargetInfo(
            path = path,
            verdict = RecTargetCheck.check(session.info, targetId),
            neededBytes = RecSpace.needed(items.map { it.found.sizeBytes }),
            freeBytes = File(existing).usableSpace,
        )
    }

    /** [acceptUnknown]: Der Mensch hat bestätigt, dass das Ziel nicht auf der Quelle liegt. */
    fun startSave(context: Context, session: RecSession, items: List<RecEntry>, path: String, acceptUnknown: Boolean) {
        if (items.isEmpty() || session.saving.value is RecSaveState.Running) return
        val app = context.applicationContext
        session.saving.value = RecSaveState.Running(0, 0, items.size, -1L)
        prefs(app).edit().putString(KEY_RUNNING, "save").putString(KEY_FOLDER, path).apply()
        session.saveJob = Jobs.submit(
            context = app,
            kind = JobKind.FILE,
            title = "Gefundene Dateien speichern",
            work = { ctx ->
                val report = refusal(app, session, items, path, acceptUnknown)
                    ?.let { RecSaveReport(path, 0, emptyList(), emptyList(), items.size, it) }
                    ?: saveNow(app, session, items, path, ctx)
                session.saving.value = RecSaveState.Finished(report)
                if (report.abortReason == RecSaver.CANCELLED) throw CancellationException("Abgebrochen")
                val message = listOfNotNull(report.summary + ".", report.abortReason).joinToString(" ")
                JobOutcome(message, failed = report.abortReason != null || report.saved + report.incomplete.size == 0)
            },
            onDone = { info, _ ->
                if (session.saving.value is RecSaveState.Running) {
                    session.saving.value = if (info.state == JobState.CANCELLED) null else
                        RecSaveState.Finished(RecSaveReport(path, 0, emptyList(), emptyList(), items.size, info.message))
                }
                clearMarker(app, session)
            },
        )
    }

    /** Letzte Prüfung direkt vor dem Schreiben: Seit dem Dialog kann sich Ziel oder Platz geändert haben. */
    private fun refusal(app: Context, session: RecSession, items: List<RecEntry>, path: String, acceptUnknown: Boolean): String? {
        val t = checkTarget(app, session, items, path)
        return when {
            t.verdict == RecTargetVerdict.SAME_SOURCE -> RecTexts.SAME_SOURCE
            t.verdict == RecTargetVerdict.UNKNOWN && !acceptUnknown -> RecTexts.UNKNOWN_TARGET
            t.missingBytes > 0 -> RecTexts.noSpace(t)
            else -> null
        }
    }

    private fun saveNow(app: Context, session: RecSession, items: List<RecEntry>, path: String, ctx: JobContext): RecSaveReport {
        val meter = SpeedMeter()
        var last = 0L
        val saver = RecSaver(
            source = session.source,
            openExisting = { openExisting(app, it) },
            copyShell = { file, out, cancelled -> gateway.copyShell(file, out, cancelled) },
            isCancelled = { ctx.isCancelled },
            isSourceLost = { session.source?.isLost == true },
        )
        return saver.save(items, File(path)) { done, total, count ->
            val now = System.nanoTime() / 1_000_000L
            if (now - last >= 200L) {
                last = now
                val eta = meter.eta((total - done).coerceAtLeast(0L), meter.update(done))
                val percent = if (total > 0) (done.toDouble() / total * 100).toInt().coerceIn(0, 100) else 0
                session.saving.value = RecSaveState.Running(percent, count, items.size, eta)
                ctx.report(OpProgress(0L, 0L, "$count von ${items.size}", percent, 100, 0L, eta))
            }
        }
    }

    /** Noch vorhandene Datei zum Lesen öffnen; null, wenn es sie nicht mehr gibt. */
    fun openExisting(context: Context, location: RecLocation): InputStream? = when (location) {
        is RecLocation.ContentUri -> context.contentResolver.openInputStream(Uri.parse(location.uri))
        is RecLocation.FilePath -> FileInputStream(File(location.path))
        is RecLocation.Extents, is RecLocation.ShellPath -> throw IOException("Kein vorhandener Dateiort")
    }

    /** Für Tests: alles verwerfen und auf die Startseite. */
    internal fun reset() {
        leaveTo(RecStage.Start())
        gateway = RecDeviceGateway()
    }
}
