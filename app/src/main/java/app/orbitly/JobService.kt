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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Einstieg für alle Stellen, die Hintergrundaufgaben starten: reiht die Aufgabe in [JobRunner.shared] ein und
 * startet den Vordergrunddienst [JobService] (Benachrichtigung mit Fortschritt und Abbrechen).
 * Kann der Dienst nicht starten (Hintergrundbeschränkung), läuft die Aufgabe trotzdem, nur ohne Benachrichtigung.
 */
object Jobs {
    fun submit(
        context: Context,
        kind: JobKind,
        title: String,
        work: JobWork,
        onDone: (JobInfo, JobOutcome?) -> Unit = { _, _ -> },
    ): Long {
        val id = JobRunner.shared.submit(kind, title, work, onDone)
        runCatching {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, JobService::class.java),
            )
        }
        return id
    }

    fun cancel(id: Long) = JobRunner.shared.cancel(id)

    fun cancelAll() = JobRunner.shared.cancelAll()
}

/**
 * Texte der Benachrichtigungen. [discreet] = ohne Datei-, Ordner- und Seitennamen (Privat-Modus), auch nicht aus
 * Fehlermeldungen. Reine Logik; die Anzeige in der App nutzt weiter [JobText].
 */
internal object JobNotice {
    fun title(j: JobInfo, discreet: Boolean): String = if (discreet) j.kind.label else JobText.title(j)

    fun body(j: JobInfo, discreet: Boolean): String {
        if (!discreet) return JobText.body(j)
        return when (j.state) {
            JobState.RUNNING -> progress(j.progress, true).ifEmpty { "Läuft …" }
            JobState.FAILED -> "Näheres steht in der App."
            JobState.QUEUED, JobState.DONE, JobState.CANCELLED -> JobText.body(j.copy(message = ""))
        }
    }

    /** Aktueller Name, Tempo und Restzeit; bei [discreet] ohne den Namen. */
    fun progress(p: OpProgress?, discreet: Boolean): String =
        if (p == null) "" else listOf(if (discreet) "" else p.current, p.detailLabel).filter { it.isNotEmpty() }.joinToString(" · ")
}

/**
 * Vordergrunddienst (Typ dataSync) für alle Aufgaben aus [JobRunner.shared].
 * Eine laufende Aufgabe: eine Benachrichtigung mit Fortschritt und „Abbrechen“.
 * Mehrere: eine Sammel-Benachrichtigung („Alle abbrechen“) plus je Aufgabe eine eigene mit Fortschritt und „Abbrechen“.
 * Fertig oder fehlgeschlagen: eine abschließende Benachrichtigung mit dem Ergebnis (abgebrochene verschwinden).
 * Der Dienst beendet sich, wenn nichts mehr läuft.
 */
class JobService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private val reported = HashSet<Long>()
    private val shownIndividually = HashSet<Long>()
    private var lastRender = 0L
    private var lastSignature: List<Pair<Long, JobState>> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_RUN, "Hintergrundaufgaben", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Aufgaben – Ergebnis", NotificationManager.IMPORTANCE_LOW))
        // Was schon vor dem Start des Dienstes beendet war, wird nicht noch einmal gemeldet.
        JobRunner.shared.jobs.value.filter { it.state.finished }.forEach { reported += it.id }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getLongExtra(EXTRA_JOB_ID, NO_ID)
            if (id == NO_ID) JobRunner.shared.cancelAll() else JobRunner.shared.cancel(id)
            return START_NOT_STICKY
        }
        // Nach startForegroundService muss sofort startForeground folgen, auch wenn schon alles fertig ist.
        val active = JobRunner.shared.jobs.value.filter { !it.state.finished }
        startForeground(FOREGROUND_ID, foregroundNotification(active), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (watcher == null) {
            watcher = scope.launch { JobRunner.shared.jobs.collect { render(it) } }
        }
        return START_NOT_STICKY
    }

    /** Hält den Prozessor bei dunklem Bildschirm wach, solange Aufgaben laufen (z. B. stundenlange Suche auf einem Stick). */
    private val awake by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "orbitly:aufgaben")
            .apply { setReferenceCounted(false) }
    }

    override fun onDestroy() {
        runCatching { if (awake.isHeld) awake.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun render(list: List<JobInfo>) {
        val nm = getSystemService(NotificationManager::class.java)
        val active = list.filter { !it.state.finished }
        // Ergebnis-Benachrichtigungen sofort, Fortschritt gedrosselt
        for (j in list) {
            if (j.state.finished && reported.add(j.id)) {
                nm.cancel(jobNotificationId(j.id))
                if (j.state != JobState.CANCELLED) nm.notify(resultNotificationId(j.id), resultNotification(j))
            }
        }
        val signature = list.map { it.id to it.state }
        val now = System.currentTimeMillis()
        if (signature == lastSignature && now - lastRender < NOTIFY_INTERVAL_MS) return
        lastSignature = signature
        lastRender = now

        // Mit Obergrenze: Sie verlängert sich bei jeder Aktualisierung und läuft ab, wenn nichts mehr vorangeht.
        runCatching { if (active.isEmpty()) { if (awake.isHeld) awake.release() } else awake.acquire(WAKE_LIMIT_MS) }

        if (active.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        nm.notify(FOREGROUND_ID, foregroundNotification(active))
        val wanted = if (active.size > 1) active.map { it.id }.toSet() else emptySet()
        for (id in shownIndividually - wanted) nm.cancel(jobNotificationId(id))
        shownIndividually.retainAll(wanted)
        for (j in active) if (j.id in wanted) {
            shownIndividually += j.id
            nm.notify(jobNotificationId(j.id), jobNotification(j))
        }
    }

    private fun foregroundNotification(active: List<JobInfo>): Notification =
        if (active.size == 1) jobNotification(active[0]) else summaryNotification(active)

    private fun cancelIntent(requestCode: Int, id: Long): PendingIntent = PendingIntent.getService(
        this, requestCode,
        Intent(this, JobService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Im Privat-Modus eingereiht oder Privat-Modus gerade an. */
    private fun discreet(j: JobInfo): Boolean = PrivateMode.active || JobRunner.shared.isDiscreet(j.id)

    private fun jobNotification(j: JobInfo): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL_RUN)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(JobNotice.title(j, discreet(j)))
            .setContentText(JobNotice.body(j, discreet(j)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP)
            .addAction(0, "Abbrechen", cancelIntent(jobNotificationId(j.id), j.id))
        val pct = JobText.percent(j)
        if (pct == null) b.setProgress(0, 0, true) else b.setProgress(100, pct, false)
        return b.build()
    }

    private fun summaryNotification(active: List<JobInfo>): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL_RUN)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(JobText.summaryTitle(active))
            .setContentText(active.joinToString(", ") { JobNotice.title(it, discreet(it)) })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .addAction(0, "Alle abbrechen", cancelIntent(SUMMARY_REQUEST, NO_ID))
        val pct = JobText.summaryPercent(active)
        if (pct == null) b.setProgress(0, 0, true) else b.setProgress(100, pct, false)
        return b.build()
    }

    private fun resultNotification(j: JobInfo): Notification =
        NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(JobNotice.title(j, discreet(j)) + " – " + j.state.label)
            .setContentText(JobNotice.body(j, discreet(j)))
            .setStyle(NotificationCompat.BigTextStyle().bigText(JobNotice.body(j, discreet(j))))
            .setAutoCancel(true)
            .build()

    companion object {
        const val ACTION_CANCEL = "app.orbitly.JOB_CANCEL"
        const val EXTRA_JOB_ID = "job_id"
        private const val NO_ID = -1L
        private const val CHANNEL_RUN = "jobs_run"
        private const val CHANNEL_DONE = "jobs_done"
        private const val GROUP = "app.orbitly.JOBS"
        private const val FOREGROUND_ID = 4720
        private const val SUMMARY_REQUEST = 4719
        private const val NOTIFY_INTERVAL_MS = 500L
        private const val WAKE_LIMIT_MS = 10 * 60_000L

        /** Benachrichtigungs-Nummern je Aufgabe; Bereiche überlappen sich nicht mit dem Dienst (4720). */
        internal fun jobNotificationId(id: Long): Int = 10_000 + (id % 20_000).toInt()
        internal fun resultNotificationId(id: Long): Int = 30_000 + (id % 20_000).toInt()
    }
}
