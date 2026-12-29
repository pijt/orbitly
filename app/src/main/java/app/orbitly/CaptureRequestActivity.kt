package app.orbitly

import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Unsichtbare Activity, die Android nach der Erlaubnis für die Bildschirmaufnahme fragt
 * und danach den CaptureService startet. Wird aus der App und aus dem schwebenden Button heraus geöffnet.
 */
class CaptureRequestActivity : ComponentActivity() {

    companion object {
        /** Mit diesem Extra fragt die Activity nur nach der Mikrofon-Erlaubnis (für Ton in der Aufnahme). */
        const val EXTRA_ASK_MIC = "ask_mic"

        /** Kennung der vorgemerkten Aktion, die nach dem Erlauben von selbst weiterläuft ([ScreenPickResume]). */
        const val EXTRA_RESUME_ID = "resume_id"
    }

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        finish()
    }

    private val launcher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, CaptureService::class.java)
                .putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                .putExtra(CaptureService.EXTRA_DATA, data)
            ContextCompat.startForegroundService(this, intent)
            ScreenPickResume.granted(this, resumeId())
        } else {
            val dropped = ScreenPickResume.denied(resumeId())
            Toast.makeText(
                this,
                (if (dropped) "Nicht erlaubt, die gewünschte Aktion wurde verworfen. " else "") +
                    "Ohne diese Erlaubnis sind keine Screenshots und Bildschirmaufnahmen möglich.",
                Toast.LENGTH_LONG,
            ).show()
        }
        finish()
    }

    private fun resumeId(): Long = intent.getLongExtra(EXTRA_RESUME_ID, 0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_ASK_MIC, false)) {
            if (savedInstanceState == null) micLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        if (CaptureService.instance != null) {
            ScreenPickResume.granted(this, resumeId())
            finish()
            return
        }
        if (savedInstanceState == null) {
            val manager = getSystemService(MediaProjectionManager::class.java)
            // Ab Android 14 ließe sich sonst „eine einzelne App“ wählen; dann passen Ausschnitte nicht zum Bildschirm.
            val request = if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
            launcher.launch(request)
        }
    }
}
