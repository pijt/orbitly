package app.orbitly

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Zustand der laufenden Dateioperation (immer höchstens eine), unabhängig von Android.
 * Oberflächen lesen [progress]/[running] (Compose-Zustand); der Dienst zeigt sie in der Benachrichtigung.
 */
object FileOpTracker {
    var progress by mutableStateOf<OpProgress?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var running by mutableStateOf(false)
        private set

    /** Beim Start war der Privat-Modus an: Die Benachrichtigung nennt dann bis zum Ende keine Namen. */
    @Volatile
    var discreet = false
        private set

    /** Ergebnis der letzten Operation; null bei Abbruch oder solange noch keine lief. */
    var lastResult by mutableStateOf<OpResult?>(null)
        private set

    /** Wird bei jeder Änderung von [progress]/[running] aufgerufen (beliebiger Thread). */
    @Volatile
    var listener: (() -> Unit)? = null

    private var job: Job? = null

    /**
     * Startet [work] in [scope]. Gibt false zurück, wenn schon eine Operation läuft.
     * [onDone] bekommt das Ergebnis (null = abgebrochen; Ausnahme -> Ergebnis mit Fehlertext) und läuft in
     * [callbackContext] (Standard: Kontext von [scope]). Abbruch: [cancel]; die Operation räumt selbst auf.
     */
    @Synchronized
    fun start(
        scope: CoroutineScope,
        title: String,
        work: suspend ((OpProgress) -> Unit) -> OpResult,
        callbackContext: CoroutineContext = EmptyCoroutineContext,
        onDone: (OpResult?) -> Unit = {},
    ): Boolean {
        if (running) return false
        running = true
        discreet = PrivateMode.active
        this.title = title
        progress = null
        lastResult = null
        listener?.invoke()
        job = scope.launch {
            var result: OpResult? = null
            try {
                result = work { p -> progress = p; listener?.invoke() }
            } catch (e: CancellationException) {
                result = null
            } catch (e: Exception) {
                result = OpResult(0, 0, listOf(JobErrorText.describe(e)), emptyList())
            }
            withContext(NonCancellable) {
                finish(result)
                withContext(callbackContext) { onDone(result) }
            }
        }
        return true
    }

    @Synchronized
    private fun finish(result: OpResult?) {
        lastResult = result
        progress = null
        running = false
        job = null
        listener?.invoke()
    }

    /** Bricht die laufende Operation ab (falls eine läuft). */
    @Synchronized
    fun cancel() {
        job?.cancel()
    }
}

/**
 * Vordergrunddienst (Typ dataSync), damit lange Kopier-/Verschiebe-/Löschvorgänge nicht beendet werden,
 * wenn die App in den Hintergrund geht. Benachrichtigung mit Fortschritt und „Abbrechen“.
 * Aufruf: [launch]; der Zustand steht in [FileOpTracker].
 */
class FileOpService : Service() {
    private var lastNotify = 0L
    private val myListener: () -> Unit = { refresh() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ch = NotificationChannel(CHANNEL_ID, "Dateioperationen", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        FileOpTracker.listener = myListener
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            FileOpTracker.cancel()
            return START_NOT_STICKY
        }
        // Nach startForegroundService muss sofort startForeground folgen, auch wenn schon alles fertig ist.
        startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (!FileOpTracker.running) endService()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (FileOpTracker.listener === myListener) FileOpTracker.listener = null
        super.onDestroy()
    }

    private fun endService() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun refresh() {
        if (!FileOpTracker.running) { endService(); return }
        val now = System.currentTimeMillis()
        if (now - lastNotify < NOTIFY_INTERVAL_MS) return
        lastNotify = now
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val cancel = PendingIntent.getService(
            this, 5,
            Intent(this, FileOpService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val p = FileOpTracker.progress
        val text = if (p == null) "Wird vorbereitet …" else JobNotice.progress(p, FileOpTracker.discreet || PrivateMode.active)
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(FileOpTracker.title.ifEmpty { "Dateioperation" })
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Abbrechen", cancel)
        if (p == null || (p.totalBytes <= 0L && p.totalItems <= 0)) b.setProgress(0, 0, true)
        else b.setProgress(1000, (p.fraction * 1000).toInt(), false)
        return b.build()
    }

    companion object {
        const val ACTION_CANCEL = "app.orbitly.FILE_OP_CANCEL"
        private const val CHANNEL_ID = "file_ops"
        private const val NOTIFICATION_ID = 4712
        private const val NOTIFY_INTERVAL_MS = 500L
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Startet [work] als Hintergrund-Operation mit Benachrichtigung. false, wenn schon eine läuft.
         * [onDone] läuft auf dem Hauptthread (null = abgebrochen). Kann der Dienst nicht starten
         * (Hintergrundbeschränkung), läuft die Operation trotzdem, nur ohne Benachrichtigung.
         */
        fun launch(
            context: Context,
            title: String,
            work: suspend ((OpProgress) -> Unit) -> OpResult,
            onDone: (OpResult?) -> Unit = {},
        ): Boolean {
            val ok = FileOpTracker.start(scope, title, work, Dispatchers.Main, onDone)
            if (ok) {
                runCatching {
                    ContextCompat.startForegroundService(
                        context.applicationContext,
                        Intent(context.applicationContext, FileOpService::class.java),
                    )
                }
            }
            return ok
        }
    }
}
