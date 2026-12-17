package app.orbitly

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupIo {
    fun readAll(context: Context): Map<String, Map<String, Any?>> {
        val dir = File(context.applicationInfo.dataDir, "shared_prefs")
        val names = dir.listFiles()?.mapNotNull { BackupLogic.fileToPrefsName(it.name) }.orEmpty()
        return names.associateWith { context.getSharedPreferences(it, Context.MODE_PRIVATE).all }
    }

    fun write(context: Context, data: Map<String, Map<String, Any>>) {
        for ((name, values) in data) {
            val ed = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            for ((k, v) in values) when (v) {
                is String -> ed.putString(k, v)
                is Int -> ed.putInt(k, v)
                is Long -> ed.putLong(k, v)
                is Float -> ed.putFloat(k, v)
                is Boolean -> ed.putBoolean(k, v)
                is Set<*> -> ed.putStringSet(k, v.map { it.toString() }.toSet())
            }
            ed.commit()
        }
        AppSettings.load(context)
        FileSettings.notifyChanged()
    }
}

@Composable
fun BackupPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val json = BackupLogic.toJson(BackupIo.readAll(context), System.currentTimeMillis())
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                "Sicherung gespeichert."
            } catch (e: Exception) {
                "Sichern fehlgeschlagen: ${e.message ?: "unbekannter Fehler"}"
            }
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
                    BackupIo.write(context, BackupLogic.parse(text))
                }
                "Sicherung wiederhergestellt. Bitte starte die App und die Dienste (schwebender Button) neu."
            } catch (e: BackupLogic.InvalidBackup) {
                e.message ?: "Ungültige Sicherung."
            } catch (e: Exception) {
                "Wiederherstellen fehlgeschlagen: ${e.message ?: "unbekannter Fehler"}"
            }
        }
    }

    Text(
        "Sichert alle Einstellungen der App in eine JSON-Datei und stellt sie wieder her. Beim Wiederherstellen werden vorhandene Werte überschrieben. Gespeicherte Passwörter der Netzwerk-Verbindungen sind an dieses Gerät gebunden: Passwörter müssen neu eingegeben werden.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())
                saver.launch(BackupLogic.suggestedName(date))
            },
            modifier = Modifier.weight(1f),
        ) { Text("Sichern") }
        OutlinedButton(
            onClick = { opener.launch(arrayOf("application/json", "*/*")) },
            modifier = Modifier.weight(1f),
        ) { Text("Wiederherstellen") }
    }
    if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodyMedium)
}
