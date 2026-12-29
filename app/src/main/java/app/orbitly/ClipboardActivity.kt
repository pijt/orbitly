package app.orbitly

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Vollbild-Ansicht des Zwischenablage-Verlaufs mit Suche. Schließt sich nach dem Kopieren, damit man gleich einfügen kann. */
class ClipboardActivity : ComponentActivity() {
    /**
     * Vom schwebenden Button gestartet (NEW_TASK) kann darunter noch eine andere Orbitly-Seite liegen: Dann den ganzen Stapel
     * nach hinten legen, damit die App erscheint, in die eingefügt werden soll. Aus den Einstellungen geöffnet geht es dorthin zurück.
     */
    private fun closeAfterCopy() {
        if (intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0) moveTaskToBack(true)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        ClipboardStore.init(this)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(16.dp),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "Zwischenablage-Verlauf",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                            TextButton(onClick = { finish() }) { Text("Schließen") }
                        }
                        ClipboardHistory(showSearch = true, limit = 1000, onCopied = { closeAfterCopy() })
                    }
                }
            }
        }
    }
}
