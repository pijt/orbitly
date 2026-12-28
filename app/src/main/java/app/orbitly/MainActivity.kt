package app.orbitly

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {

    private var tick by mutableIntStateOf(0)
    private var jump by mutableStateOf<SettingsJump.Target?>(null)

    /** Abgelehnt: Android zeigt die Abfrage dann oft nicht mehr, deshalb führt der Knopf in die Systemeinstellungen. */
    private var notificationsDenied by mutableStateOf(false)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsDenied = !granted
            tick++
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        BrowserSettings.load(this)
        AdBlocker.load(this)
        if (savedInstanceState == null) jump = SettingsJump.parse(intent)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    SettingsScreen(
                        refresh = tick,
                        jump = jump,
                        notificationsDenied = notificationsDenied,
                        onRequestNotifications = {
                            if (Build.VERSION.SDK_INT >= 33) {
                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SettingsJump.parse(intent)?.let { jump = it }
    }

    override fun onResume() {
        super.onResume()
        tick++ // Berechtigungen neu prüfen, wenn man aus den Systemeinstellungen zurückkommt
    }
}
