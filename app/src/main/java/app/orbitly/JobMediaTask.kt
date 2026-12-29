package app.orbitly

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Alles, was der Editor für eine Umwandlung festlegt (Zeiten in ms, [rotation] im Uhrzeigersinn, [targetHeight] 0 = Original). */
data class MediaExportSpec(
    val source: Uri,
    val sourceName: String,
    val sourceHasVideo: Boolean,
    val durationMs: Long,
    val audioOnly: Boolean,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val targetHeight: Int,
    val hevc: Boolean,
    val rotation: Int,
    val mute: Boolean,
    val videoKbps: Int,
)

/** Ergebnis einer Umwandlung (Payload von [MediaJobs.export]). */
data class MediaExportResult(val uri: Uri, val size: Long, val mime: String)

/** Reine Namens- und Textlogik, ohne Transformer. */
object MediaJobLogic {
    /** Es bleibt ein Ausschnitt übrig (Anfang > 0 oder Ende mehr als 0,5 s vor dem Ende). */
    fun isTrimmed(s: MediaExportSpec): Boolean = s.trimStartMs > 0L || s.trimEndMs < s.durationMs - 500L

    fun isVideo(s: MediaExportSpec): Boolean = !s.audioOnly

    fun extension(s: MediaExportSpec): String = if (isVideo(s)) "mp4" else "m4a"

    fun mime(s: MediaExportSpec): String = if (isVideo(s)) "video/mp4" else "audio/mp4"

    /** Dateiname im Ziel, wie ihn der Editor immer vergeben hat. */
    fun outName(s: MediaExportSpec): String {
        val base = s.sourceName.substringBeforeLast('.')
        return base + when {
            isVideo(s) -> "_komprimiert.mp4"
            s.sourceHasVideo -> "_audio.m4a"
            else -> "_gekuerzt.m4a"
        }
    }

    /** Titel der Aufgabe für Benachrichtigung und Liste. */
    fun title(s: MediaExportSpec): String {
        val what = when {
            isVideo(s) -> "Komprimieren" + if (isTrimmed(s)) " und Schneiden" else ""
            s.sourceHasVideo -> "Audio extrahieren" + if (isTrimmed(s)) " und Schneiden" else ""
            else -> "Audio schneiden"
        }
        return "$what: ${s.sourceName}"
    }
}

/** Ein Eintrag der Warteschlange. [state] null = wartet noch, sonst Endzustand (DONE/FAILED/CANCELLED) oder RUNNING. */
data class QueueItem(val name: String, val state: JobState? = null, val message: String = "", val result: MediaExportResult? = null)

/** Stand einer Warteschlange; [current] = Index der laufenden Datei, -1 = nichts läuft mehr. */
data class MediaQueueState(val items: List<QueueItem>, val current: Int, val jobId: Long) {
    val finished: Boolean get() = current < 0
}

/** Reine Texte/Zählung der Warteschlange. */
object MediaQueueLogic {
    fun count(s: MediaQueueState, state: JobState): Int = s.items.count { it.state == state }

    fun summary(s: MediaQueueState): String {
        val total = s.items.size
        val done = count(s, JobState.DONE)
        val failed = count(s, JobState.FAILED)
        val cancelled = count(s, JobState.CANCELLED)
        if (!s.finished) return "Datei ${s.current + 1} von $total"
        return buildString {
            append("$done von $total fertig")
            if (failed > 0) append(", $failed fehlgeschlagen")
            if (cancelled > 0) append(", $cancelled abgebrochen")
        }
    }

    /** Gesamtanteil 0..1: fertige Dateien plus Anteil der laufenden. */
    fun fraction(s: MediaQueueState, currentFraction: Float): Float {
        if (s.items.isEmpty()) return 0f
        if (s.finished) return 1f
        return ((s.current + currentFraction.coerceIn(0f, 1f)) / s.items.size).coerceIn(0f, 1f)
    }
}

/**
 * Mehrere Dateien nacheinander: immer nur eine Aufgabe in der Job-Schicht, die nächste startet,
 * wenn die vorige endet. Läuft auch weiter, wenn die Seite geschlossen wird. Bei Abbruch bleibt der Rest ungestartet.
 */
class MediaQueue internal constructor(private val appContext: Context, private val specs: List<MediaExportSpec>) {
    private val _state = MutableStateFlow(
        MediaQueueState(specs.map { QueueItem(it.sourceName) }, if (specs.isEmpty()) -1 else 0, 0L),
    )
    val state: StateFlow<MediaQueueState> = _state
    @Volatile private var cancelRequested = false

    internal fun start() { if (specs.isNotEmpty()) startAt(0) }

    private fun update(index: Int, item: QueueItem, current: Int, jobId: Long) {
        val list = _state.value.items.toMutableList()
        list[index] = item
        _state.value = MediaQueueState(list, current, jobId)
    }

    private fun startAt(i: Int) {
        val spec = specs[i]
        val id = MediaJobs.submit(appContext, spec) { info, out ->
            val r = out?.payload as? MediaExportResult
            val item = when {
                info.state == JobState.CANCELLED -> QueueItem(spec.sourceName, JobState.CANCELLED, "Abgebrochen")
                out == null -> QueueItem(spec.sourceName, JobState.FAILED, info.message)
                out.failed || r == null -> QueueItem(spec.sourceName, JobState.FAILED, out.message)
                else -> QueueItem(spec.sourceName, JobState.DONE, out.message, r)
            }
            val next = i + 1
            if (item.state == JobState.CANCELLED || cancelRequested) {
                update(i, item, -1, 0L)
                cancelRest(next)
            } else if (next < specs.size) {
                update(i, item, next, 0L)
                startAt(next)
            } else {
                update(i, item, -1, 0L)
            }
        }
        _state.value = _state.value.let { s ->
            val list = s.items.toMutableList()
            list[i] = QueueItem(spec.sourceName, JobState.RUNNING)
            MediaQueueState(list, i, id)
        }
    }

    private fun cancelRest(from: Int) {
        val s = _state.value
        val list = s.items.toMutableList()
        for (k in from until list.size) list[k] = QueueItem(list[k].name, JobState.CANCELLED, "Nicht gestartet")
        _state.value = MediaQueueState(list, -1, 0L)
    }

    /** Bricht die laufende Datei ab; die übrigen starten nicht mehr. */
    fun cancel() {
        cancelRequested = true
        val id = _state.value.jobId
        if (id != 0L) JobRunner.shared.cancel(id)
    }
}

/**
 * Medien bearbeiten als Hintergrundaufgabe (Art [JobKind.MEDIA]): Komprimieren, Schneiden, Audio extrahieren.
 * Media3 braucht einen Looper-Thread: Start und Fortschrittsabfrage laufen im Hauptthread, die Aufgabe selbst wartet.
 * Die fertige Datei kommt nach Filme/Orbitly bzw. Musik/Orbitly ([saveToMediaStore]).
 */
object MediaJobs {
    private val activeExports: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Dateinamen der Zwischendateien laufender Umwandlungen; [EditorLogic.cleanCache] löscht sie nicht. */
    fun activeFiles(): Set<String> = activeExports.toSet()

    fun submit(
        context: Context,
        spec: MediaExportSpec,
        onDone: (JobInfo, JobOutcome?) -> Unit = { _, _ -> },
    ): Long = Jobs.submit(context, JobKind.MEDIA, MediaJobLogic.title(spec), export(context.applicationContext, spec), onDone)

    /** Zuletzt gestartete Warteschlange (damit die Seite nach Drehen/Neustart wieder andocken kann). */
    val lastQueue: MutableStateFlow<MediaQueue?> = MutableStateFlow(null)

    /** Startet mehrere Umwandlungen nacheinander. */
    fun submitQueue(context: Context, specs: List<MediaExportSpec>): MediaQueue {
        val q = MediaQueue(context.applicationContext, specs)
        lastQueue.value = q
        q.start()
        return q
    }

    fun export(appContext: Context, spec: MediaExportSpec): JobWork = { ctx ->
        val outFile = File(appContext.cacheDir, "${EditorLogic.EXPORT_PREFIX}${System.nanoTime()}.${MediaJobLogic.extension(spec)}")
        activeExports += outFile.name
        try {
            ctx.percent(0, spec.sourceName)
            runTransformer(appContext, spec, outFile, ctx)
            ctx.percent(100, "Wird gespeichert …")
            val size = outFile.length()
            val saved = withContext(Dispatchers.IO) {
                saveToMediaStore(appContext, outFile, MediaJobLogic.outName(spec), MediaJobLogic.mime(spec), MediaJobLogic.isVideo(spec))
            }
            if (saved == null) JobOutcome.failed("Die fertige Datei konnte nicht gespeichert werden. Bitte freien Speicherplatz prüfen.")
            else JobOutcome(
                "Gespeichert: ${MediaJobLogic.outName(spec)} (${ProgressFormat.bytes(size)})",
                payload = MediaExportResult(saved, size, MediaJobLogic.mime(spec)),
            )
        } catch (e: ExportException) {
            JobOutcome.failed(JobErrorText.media(e.errorCode))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JobOutcome.failed(JobErrorText.conversion(e))
        } finally {
            outFile.delete()
            activeExports -= outFile.name
        }
    }

    private suspend fun runTransformer(context: Context, spec: MediaExportSpec, outFile: File, ctx: JobContext) {
        val video = MediaJobLogic.isVideo(spec)
        val itemBuilder = MediaItem.Builder().setUri(spec.source)
        if (MediaJobLogic.isTrimmed(spec)) {
            itemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(spec.trimStartMs)
                    .setEndPositionMs(spec.trimEndMs)
                    .build(),
            )
        }
        val edited = EditedMediaItem.Builder(itemBuilder.build()).apply {
            if (!video) setRemoveVideo(true)
            if (video && spec.mute) setRemoveAudio(true)
            if (video && (spec.targetHeight > 0 || spec.rotation != 0)) {
                val videoEffects = mutableListOf<androidx.media3.common.Effect>()
                if (spec.rotation != 0) {
                    videoEffects.add(
                        ScaleAndRotateTransformation.Builder()
                            .setRotationDegrees(EditorLogic.media3Degrees(spec.rotation))
                            .build(),
                    )
                }
                if (spec.targetHeight > 0) videoEffects.add(Presentation.createForHeight(spec.targetHeight))
                setEffects(Effects(listOf(), videoEffects))
            }
        }.build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(spec.videoKbps * 1000).build())
            .build()

        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val builder = Transformer.Builder(context)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                if (video) builder.setVideoMimeType(if (spec.hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                val transformer = builder.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                }).build()

                val handler = Handler(Looper.getMainLooper())
                val holder = ProgressHolder()
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        transformer.getProgress(holder)
                        ctx.percent(holder.progress, spec.sourceName)
                        handler.postDelayed(this, POLL_MS)
                    }
                }
                cont.invokeOnCancellation {
                    handler.post {
                        handler.removeCallbacks(poll)
                        transformer.cancel()
                    }
                }
                transformer.start(edited, outFile.absolutePath)
                handler.postDelayed(poll, POLL_MS)
            }
        }
    }

    private const val POLL_MS = 300L
}
