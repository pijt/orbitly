package app.orbitly

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Hält eine MediaProjection-Sitzung offen und merkt sich immer das neueste Bild des Bildschirms.
 *
 * Ab Android 14 darf eine MediaProjection nur ein einziges VirtualDisplay erzeugen. Deshalb läuft
 * die Aufnahme hier dauerhaft, solange der Dienst aktiv ist, und [grab] liefert das zuletzt
 * gelieferte Bild. So fragt Android die Erlaubnis nur einmal beim Start des Dienstes ab.
 *
 * Für die Bildschirmaufnahme wird dasselbe VirtualDisplay kurz auf die Fläche eines MediaRecorders
 * umgeleitet und danach wieder auf den ImageReader zurückgestellt. Während einer Aufnahme
 * sind deshalb keine Screenshots möglich.
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_STOP = "app.orbitly.action.STOP_CAPTURE"
        const val ACTION_STOP_RECORDING = "app.orbitly.action.STOP_RECORDING"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "capture"
        private const val NOTIFICATION_ID = 2

        /** Fertige Aufnahmen; die Adresse der Datei ist der Tag, so behält jede Aufnahme ihre eigene Meldung. */
        private const val SAVED_NOTIFICATION_ID = 5

        @Volatile
        var instance: CaptureService? = null
            private set

        /** Falsch, wenn Benachrichtigungen von Orbitly oder die der Aufnahme ausgeschaltet sind. */
        fun notificationsVisible(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!manager.areNotificationsEnabled()) return false
            val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return true
            return channel.importance != NotificationManager.IMPORTANCE_NONE
        }

        /** Meldung zu einer fertigen Aufnahme: Antippen oder „Ansehen“ öffnet sie, „Teilen“ gibt sie weiter. */
        private fun notifySaved(context: Context, uri: Uri) {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            // Eigene Nummer je Datei, sonst zeigte „Teilen“ einer älteren Meldung auf die neueste Aufnahme.
            val code = uri.hashCode()
            val view = PendingIntent.getActivity(context, code, ScreenshotStore.viewVideoIntent(context, uri), flags)
            val share = PendingIntent.getActivity(context, code, ScreenshotStore.shareVideoIntent(uri), flags)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Aufnahme gespeichert")
                .setContentText("Liegt in Filme/Orbitly")
                .setContentIntent(view)
                .setAutoCancel(true)
                .addAction(0, "Ansehen", view)
                .addAction(0, "Teilen", share)
                .build()
            runCatching {
                context.getSystemService(NotificationManager::class.java)
                    .notify(uri.toString(), SAVED_NOTIFICATION_ID, notification)
            }
        }
    }

    private val lock = Any()
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var held: Image? = null
    private var closing = false

    /** Ankunft des neuesten Bildes ([SystemClock.uptimeMillis]). */
    @Volatile
    var lastFrameAt = 0L
        private set

    private var width = 0
    private var height = 0
    private var dpi = 0

    private var recorder: MediaRecorder? = null
    private var recordingUri: Uri? = null
    private var recordingPfd: ParcelFileDescriptor? = null
    private var recordingRegion: RecordingLogic.Region? = null
    private var recordingWidth = 0
    private var recordingHeight = 0

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler

    val screenWidth: Int get() = width
    val screenHeight: Int get() = height
    val isRecording: Boolean get() = recorder != null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // Das System hat die Aufnahme beendet (zum Beispiel über die Statusleiste).
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        RecordingSettings.load(this)
        thread = HandlerThread("orbitly-capture").also { it.start() }
        handler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_RECORDING) {
            stopRecording()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null || resultCode == 0) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            createChannel()
            // Muss vor getMediaProjection laufen, sonst wirft Android 14 eine SecurityException.
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
            start(resultCode, data)
        } catch (e: Exception) {
            toast("Der Screenshot-Dienst konnte nicht starten. Bitte nochmal versuchen und die Bildschirmaufnahme erlauben.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(resultCode: Int, data: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val p = manager.getMediaProjection(resultCode, data)
        p.registerCallback(projectionCallback, handler)
        projection = p

        measureScreen()
        val r = newReader()
        reader = r
        virtualDisplay = p.createVirtualDisplay(
            "orbitly",
            width,
            height,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface,
            null,
            handler,
        )

        instance = this
        OverlayBus.capturing = true
    }

    private fun measureScreen() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            width = b.width()
            height = b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(m)
            width = m.widthPixels
            height = m.heightPixels
        }
        dpi = resources.displayMetrics.densityDpi
    }

    private fun newReader(): ImageReader {
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ source ->
            val image = try {
                source.acquireLatestImage()
            } catch (e: Exception) {
                null
            }
            if (image != null) {
                synchronized(lock) {
                    held?.close()
                    held = image
                    lastFrameAt = SystemClock.uptimeMillis()
                }
            }
        }, handler)
        return r
    }

    /** Bei Drehung: Größe der Aufnahme anpassen. Während einer Videoaufnahme bleibt die Größe fest. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { rebuildForNewSize() }
    }

    private fun rebuildForNewSize() {
        val display = virtualDisplay ?: return
        if (recorder != null) return
        val oldW = width
        val oldH = height
        measureScreen()
        if (oldW == width && oldH == height) return
        try {
            val newReader = newReader()
            display.resize(width, height, dpi)
            display.surface = newReader.surface
            synchronized(lock) {
                held?.close()
                held = null
            }
            reader?.close()
            reader = newReader
        } catch (e: Exception) {
            stopSelf()
        }
    }

    /**
     * Liefert das neueste Bild des Bildschirms oder null, wenn noch keines angekommen ist.
     * Aufrufer blenden vorher ihre eigenen Fenster aus und warten kurz, damit das Bild sie nicht enthält.
     */
    fun grab(): Bitmap? = synchronized(lock) {
        val image = held ?: return null
        try {
            copyOf(image)
        } catch (e: RuntimeException) {
            // Bild schon geschlossen oder Puffer kürzer als erwartet (gerätespezifisch): wie „noch kein Bild“.
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun copyOf(image: Image): Bitmap {
        val plane = image.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * image.width
        val padded = Bitmap.createBitmap(
            image.width + rowPadding / plane.pixelStride,
            image.height,
            Bitmap.Config.ARGB_8888,
        )
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        if (rowPadding == 0) return padded
        val result = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (result !== padded) padded.recycle()
        return result
    }

    // --- Bildschirmaufnahme ---

    /**
     * Startet die Videoaufnahme. Gibt false zurück, wenn etwas schiefging.
     *
     * [region]: nur diesen Bereich behalten. Aufgenommen wird der ganze Bildschirm, nach dem Stoppen
     * schneidet [RecordingCropper] den Bereich heraus.
     * [withAudio]: Ton vom Mikrofon. Fehlt die Erlaubnis oder lässt Android den Mikrofon-Dienst nicht zu,
     * läuft die Aufnahme ohne Ton weiter und der Nutzer bekommt einen Hinweis.
     * Ton des Systems (Spiele, Medien) wird nicht aufgenommen.
     */
    fun startRecording(
        region: RecordingLogic.Region? = null,
        withAudio: Boolean = RecordingSettings.micAudio,
    ): Boolean {
        if (recorder != null) return true
        if (virtualDisplay == null) return false
        if (BurstScreenshot.isRunning) return false

        val granted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val plan = RecordingLogic.audioPlan(withAudio, granted)
        if (plan == RecordingLogic.AudioPlan.MIC_DENIED) {
            toast("Kein Ton: Mikrofon-Erlaubnis fehlt")
        }
        val wantMic = plan == RecordingLogic.AudioPlan.MIC && promoteToMicrophone()
        if (plan == RecordingLogic.AudioPlan.MIC && !wantMic) {
            toast("Kein Ton: Android erlaubt den Mikrofon-Dienst hier nicht")
        }
        if (beginRecording(wantMic)) {
            recordingRegion = region
            return true
        }
        if (wantMic) {
            // Zweiter Versuch ohne Ton.
            demoteFromMicrophone()
            if (beginRecording(false)) {
                recordingRegion = region
                toast("Aufnahme läuft ohne Ton (Mikrofon ging nicht)")
                return true
            }
        }
        return false
    }

    /** Nimmt den Typ „Mikrofon“ zum Vordergrunddienst dazu. Braucht den Manifest-Typ microphone. */
    private fun promoteToMicrophone(): Boolean {
        if (Build.VERSION.SDK_INT < 30) return true
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun demoteFromMicrophone() {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        }
    }

    private fun beginRecording(audio: Boolean): Boolean {
        val display = virtualDisplay ?: return false
        val target = ScreenshotStore.createVideo(this) ?: return false
        val uri = target.first
        val pfd = target.second

        var r: MediaRecorder? = null
        return try {
            val created = if (Build.VERSION.SDK_INT >= 31) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            r = created
            if (audio) created.setAudioSource(MediaRecorder.AudioSource.MIC)
            created.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            created.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            created.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (audio) {
                created.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                created.setAudioEncodingBitRate(128_000)
                created.setAudioSamplingRate(44_100)
            }
            created.setVideoSize(width and 1.inv(), height and 1.inv())
            created.setVideoFrameRate(30)
            created.setVideoEncodingBitRate(8_000_000)
            created.setOutputFile(pfd.fileDescriptor)
            created.prepare()
            display.surface = created.surface
            created.start()

            recorder = created
            recordingUri = uri
            recordingPfd = pfd
            recordingWidth = width and 1.inv()
            recordingHeight = height and 1.inv()
            // Während der Aufnahme kommen keine Einzelbilder; das alte Bild wäre ein falscher Screenshot.
            synchronized(lock) {
                held?.close()
                held = null
            }
            OverlayBus.recording = true
            refreshNotification()
            true
        } catch (e: Exception) {
            runCatching { display.surface = reader?.surface }
            runCatching { r?.release() }
            ScreenshotStore.discardVideo(this, uri, pfd)
            false
        }
    }

    fun stopRecording() {
        val r = recorder ?: return
        recorder = null
        // Erst die Fläche zurückstellen, dann den Recorder beenden.
        runCatching { virtualDisplay?.surface = reader?.surface }
        val stopped = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        val uri = recordingUri
        if (uri != null) {
            // Ohne sauberes Ende ist die Datei nicht abspielbar: nicht in der Galerie liegen lassen.
            if (stopped) ScreenshotStore.finishVideo(this, uri, recordingPfd)
            else ScreenshotStore.discardVideo(this, uri, recordingPfd)
        }
        val region = recordingRegion
        val w = recordingWidth
        val h = recordingHeight
        recordingUri = null
        recordingPfd = null
        recordingRegion = null

        OverlayBus.recording = false
        OverlayService.instance?.setHiddenForRecording(false)
        // Endet gerade der ganze Dienst, darf keine „läuft“-Meldung mehr entstehen; sie bliebe stehen.
        if (!closing) {
            demoteFromMicrophone()
            refreshNotification()
        }
        // Wurde während der Aufnahme gedreht, stimmt die Bildgröße für Screenshots sonst nicht mehr.
        handler.post { rebuildForNewSize() }

        val app = applicationContext
        if (stopped && uri != null && region != null && !RecordingLogic.isFullScreen(region, w, h)) {
            toast("Aufnahme gespeichert, Bereich wird zugeschnitten")
            RecordingCropper.crop(app, uri, region, w, h) { cropped ->
                // Nach dem Zuschneiden gibt es die Vollbild-Datei nicht mehr, sonst nur noch sie.
                notifySaved(app, cropped ?: uri)
                Toast.makeText(
                    app,
                    if (cropped != null) RecordingLogic.savedText("Bereich", notificationsVisible(app))
                    else "Zuschneiden fehlgeschlagen, die Vollbild-Aufnahme bleibt erhalten",
                    Toast.LENGTH_LONG,
                ).show()
            }
            return
        }
        if (stopped && uri != null) notifySaved(app, uri)
        toast(if (stopped) RecordingLogic.savedText("Aufnahme", notificationsVisible(app)) else "Aufnahme war zu kurz und wurde nicht gespeichert")
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        closing = true
        stopRecording()
        instance = null
        OverlayBus.capturing = false
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        synchronized(lock) {
            held?.close()
            held = null
        }
        runCatching { reader?.close() }
        reader = null
        projection?.let {
            runCatching { it.unregisterCallback(projectionCallback) }
            runCatching { it.stop() }
        }
        projection = null
        thread.quitSafely()
        super.onDestroy()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bildschirmaufnahme",
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun refreshNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val recording = recorder != null
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (recording) "Bildschirmaufnahme läuft" else "Screenshot-Dienst läuft")
            .setContentText(
                if (recording) "Zum Beenden unten tippen" else "Bildschirm wird für Screenshots bereitgehalten",
            )
            .setContentIntent(open)
            .setOngoing(true)
        if (recording) {
            val stopRec = PendingIntent.getService(
                this,
                4,
                Intent(this, CaptureService::class.java).setAction(ACTION_STOP_RECORDING),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, "Aufnahme stoppen", stopRec)
        }
        builder.addAction(0, "Dienst beenden", stop)
        return builder.build()
    }
}
