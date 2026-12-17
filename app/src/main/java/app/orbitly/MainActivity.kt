package app.orbitly

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private var tick by mutableIntStateOf(0)
    private var jump by mutableStateOf<SettingsJump.Target?>(null)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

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
