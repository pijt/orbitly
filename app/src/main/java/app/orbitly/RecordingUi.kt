package app.orbitly

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * Bedienfeld für Serien-Screenshots und den Ton der Aufnahme.
 * Die Aufnahme eines Bereichs startet im Zuschnitt-Fenster („Bereich aufnehmen“).
 */
@Composable
fun RecordingSettingsPanel() {
    val context = LocalContext.current
    remember { RecordingSettings.load(context) }
    var count by remember { mutableStateOf(RecordingSettings.burstCount.toString()) }
    var seconds by remember { mutableStateOf((RecordingSettings.burstIntervalMs / 1000.0).toString()) }
    var mic by remember { mutableStateOf(RecordingSettings.micAudio) }

    fun save() {
        val c = count.toIntOrNull() ?: RecordingLogic.DEFAULT_COUNT
        val ms = ((seconds.replace(',', '.').toDoubleOrNull() ?: 2.0) * 1000).toLong()
        RecordingSettings.update(context, c, ms, mic)
        count = RecordingSettings.burstCount.toString()
        seconds = (RecordingSettings.burstIntervalMs / 1000.0).toString()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Serie von Screenshots", style = MaterialTheme.typography.titleSmall)
        // Untereinander statt nebeneinander: Beschriftungen bleiben auch bei großer Schrift lesbar.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = count,
                onValueChange = { count = it.filter(Char::isDigit).take(3) },
                label = { Text("Anzahl (${RecordingLogic.MIN_COUNT} bis ${RecordingLogic.MAX_COUNT})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = seconds,
                onValueChange = { seconds = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5) },
                label = { Text("Abstand in Sekunden") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(
            onClick = {
                save()
                val ok = BurstScreenshot.start(context, RecordingSettings.burstCount, RecordingSettings.burstIntervalMs)
                if (!ok) {
                    val text = when {
                        CaptureService.instance == null -> "Erst den Screenshot-Dienst starten"
                        CaptureService.instance?.isRecording == true -> "Während der Aufnahme sind keine Screenshots möglich"
                        else -> "Es läuft schon eine Serie"
                    }
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                }
            },
            enabled = OverlayBus.capturing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Serie starten")
        }
        if (!OverlayBus.capturing) {
            Text(
                "Dafür zuerst den Screenshot-Dienst starten.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OutlinedButton(
            onClick = { BurstScreenshot.cancel() },
            enabled = BurstScreenshot.isRunning,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Serie abbrechen")
        }

        Text("Ton der Aufnahme", style = MaterialTheme.typography.titleSmall)
        SwitchRow(
            "Mikrofon mit aufnehmen",
            mic,
            "Nur Mikrofon. Der Ton des Geräts (Medien, Spiele) wird nicht aufgenommen.",
        ) { on ->
            mic = on
            save()
            val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (on && !granted) {
                context.startActivity(
                    Intent(context, CaptureRequestActivity::class.java)
                        .putExtra(CaptureRequestActivity.EXTRA_ASK_MIC, true),
                )
            }
        }
    }
}
