package app.orbitly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Prüft eine Verbindung: Wurzel listen. Blockierend, daher nur auf Dispatchers.IO aufrufen. */
private fun testConnection(c: NetConnection, password: String): String =
    NetFileSources.create(c, password).let { src ->
        src.list(src.root).fold(
            onSuccess = { "Verbindung klappt (${it.size} Einträge gefunden)" },
            onFailure = { "Keine Verbindung. ${JobErrorText.network(it)}" },
        )
    }

/** Verwaltung der FTP-/WebDAV-Verbindungen: anlegen, ändern, prüfen, löschen, öffnen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetConnectionsScreen(onOpen: (NetConnection) -> Unit) {
    val context = LocalContext.current
    val store = remember { NetConnectionStore(context) }
    var items by remember { mutableStateOf(store.list().sortedBy { it.name.lowercase() }) }
    var editing by remember { mutableStateOf<NetConnection?>(null) }
    var creating by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<NetConnection?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun reload() { items = store.list().sortedBy { it.name.lowercase() } }

    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Netzwerk-Verbindungen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Button(onClick = { creating = true }) { Text("Neue Verbindung") }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (items.isEmpty()) Text("Noch keine Verbindung gespeichert. Mit „Neue Verbindung“ einen Server (z. B. NAS) hinzufügen.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(items, key = { it.id }) { c ->
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Öffnen") { onOpen(c) }.padding(vertical = 6.dp)) {
                    Text(c.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${c.type.label} · ${c.host}:${c.port}" + if (c.user.isNotEmpty()) " · ${c.user}" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    netPasswordLostMessage(store.passwordState(c.id))?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    FlowRow {
                        TextButton(onClick = {
                            val lost = netPasswordLostMessage(store.passwordState(c.id))
                            if (lost != null) { status = "${c.name}: $lost"; return@TextButton }
                            status = "Prüfe ${c.name} …"
                            scope.launch {
                                val msg = withContext(Dispatchers.IO) {
                                    runCatching { testConnection(c, store.password(c.id) ?: "") }
                                        .getOrElse { "Keine Verbindung. ${JobErrorText.network(it)}" }
                                }
                                status = "${c.name}: $msg"
                            }
                        }) { Text("Prüfen") }
                        TextButton(onClick = { editing = c }) { Text("Ändern") }
                        TextButton(onClick = { confirmDelete = c }) { Text("Löschen") }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        NetConnectionForm(
            initial = editing,
            hasPassword = editing?.let { store.password(it.id) != null } ?: false,
            onTest = { c, pw ->
                // pw null = gespeichertes Passwort der bearbeiteten Verbindung
                withContext(Dispatchers.IO) {
                    runCatching { testConnection(c, pw ?: editing?.let { store.password(it.id) } ?: "") }
                        .getOrElse { "Keine Verbindung. ${JobErrorText.network(it)}" }
                }
            },
            onSave = { c, pw ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { runCatching { store.save(c, pw) } }
                    status = if (saved.isSuccess) null
                    else "${c.name} konnte nicht gespeichert werden. Bitte noch einmal versuchen."
                    reload()
                }
                creating = false; editing = null
            },
            onDismiss = { creating = false; editing = null },
        )
    }

    confirmDelete?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Verbindung löschen?") },
            text = { Text("„${c.name}“ und das gespeicherte Passwort werden aus der App entfernt. Die Dateien auf dem Server bleiben.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        withContext(Dispatchers.IO) { store.delete(c.id) }
                        reload()
                    }
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Abbrechen") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetConnectionForm(
    initial: NetConnection?,
    hasPassword: Boolean,
    onTest: suspend (NetConnection, String?) -> String,
    onSave: (NetConnection, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: NetType.FTP) }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var portText by remember { mutableStateOf((initial?.port ?: NetType.FTP.defaultPort).toString()) }
    var user by remember { mutableStateOf(initial?.user ?: "") }
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun build(): NetConnection? {
        val e = validateNetInput(name, host, portText)
        error = e
        if (e != null) return null
        return NetConnection(
            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
            name = name.trim(), type = type, host = host.trim(),
            port = portText.trim().toInt(), user = user.trim(),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (initial == null) "Neue Verbindung" else "Verbindung ändern") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NetType.entries.forEach { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = {
                                // Standardport mitführen, solange der Port nicht von Hand geändert wurde
                                if (portText == type.defaultPort.toString()) portText = t.defaultPort.toString()
                                type = t
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
                netPlaintextWarning(type)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    host, { host = it }, label = { Text("Server (Host)") }, singleLine = true,
                    supportingText = { Text("Name oder IP-Adresse, ohne http:// und ohne Ordner") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    portText, { portText = it }, label = { Text("Port") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(user, { user = it }, label = { Text(if (type == NetType.FTP) "Benutzer (leer = anonym)" else "Benutzer") }, singleLine = true)
                OutlinedTextField(
                    pw, { pw = it },
                    label = { Text(if (hasPassword) "Passwort (leer = unverändert)" else "Passwort") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                result?.let { Text(it) }
                TextButton(enabled = !testing, onClick = {
                    val c = build() ?: return@TextButton
                    testing = true
                    result = "Prüfe …"
                    scope.launch {
                        result = onTest(c, pw.ifEmpty { null })
                        testing = false
                    }
                }) { Text("Verbindung prüfen") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val c = build() ?: return@TextButton
                onSave(c, pw.ifEmpty { null })
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
