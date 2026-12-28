package app.orbitly

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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

/** Gelesene, noch nicht übernommene Sicherung; wartet auf die Bestätigung. */
private class BackupPending(val data: Map<String, Map<String, Any>>, val createdAt: Long?)

@Composable
fun BackupPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<BackupPending?>(null) }

    fun show(text: String, isError: Boolean) { message = text; failed = isError }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            show("Sicherung wird gespeichert …", isError = false)
            try {
                withContext(Dispatchers.IO) {
                    val json = BackupLogic.toJson(BackupIo.readAll(context), System.currentTimeMillis())
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                show("Sicherung gespeichert.", isError = false)
            } catch (e: Exception) {
                show("Die Sicherung konnte nicht gespeichert werden. Wähle einen anderen Ordner oder prüfe den freien Speicher.", isError = true)
            }
            busy = false
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            show("Sicherung wird gelesen …", isError = false)
            try {
                val read = withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
                    BackupPending(data = BackupLogic.parse(text), createdAt = BackupPreviewLogic.createdAt(text))
                }
                if (BackupPreviewLogic.areas(read.data).isEmpty()) {
                    show("Diese Sicherung enthält keine Einstellungen. Es wurde nichts geändert.", isError = true)
                } else {
                    show("", isError = false)
                    pending = read
                }
            } catch (e: BackupLogic.InvalidBackup) {
                show(e.message ?: "Das ist keine Sicherung von Orbitly.", isError = true)
            } catch (e: Exception) {
                show("Die Datei konnte nicht gelesen werden. Prüfe, ob sie noch vorhanden ist, und wähle sie noch einmal aus.", isError = true)
            }
            busy = false
        }
    }

    fun restore(p: BackupPending) {
        scope.launch {
            busy = true
            show("Sicherung wird übernommen …", isError = false)
            try {
                withContext(Dispatchers.IO) { BackupIo.write(context, p.data) }
                show("Sicherung wiederhergestellt. Starte dein Gerät einmal neu, damit alle Einstellungen gelten.", isError = false)
            } catch (e: Exception) {
                show("Die Sicherung wurde nicht vollständig übernommen. Versuche es noch einmal.", isError = true)
            }
            busy = false
        }
    }

    pending?.let { p ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Sicherung wiederherstellen?") },
            text = {
                Text(
                    BackupPreviewLogic.question(areas = BackupPreviewLogic.areas(p.data), createdAt = p.createdAt),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = { pending = null; restore(p) }) { Text("Überschreiben") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Abbrechen") } },
        )
    }

    Text("Sichert alle Einstellungen der App in eine Datei. Damit kannst du sie später oder auf einem anderen Gerät wiederherstellen.")
    SettingsHint(
        "Die Datei ist nicht verschlüsselt und enthält auch Verläufe und Ordnernamen. Bewahre sie so auf, dass nur du sie öffnen kannst. " +
            "Passwörter von Netzwerk-Verbindungen gelten nur auf diesem Gerät und müssen nach dem Wiederherstellen neu eingegeben werden.",
    )
    Button(
        onClick = {
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())
            saver.launch(BackupLogic.suggestedName(date))
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text("Sichern") }
    OutlinedButton(
        onClick = { opener.launch(arrayOf("application/json", "*/*")) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text("Wiederherstellen") }
    SettingsHint("Vor dem Überschreiben siehst du, welche Einstellungen betroffen sind, und kannst noch abbrechen.")
    if (message.isNotEmpty()) {
        Text(
            message,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}
