package app.orbitly

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Rückmeldung am unteren Rand; [undo] = mit „Rückgängig“. Bewusst keine data class: gleiche Texte sind neue Meldungen. */
class GalleryNote(val text: String, val undo: Boolean)

/** Stand von Löschen und Rückgängig in Galerie und Bildbetrachter; überlebt Drehen und Hell/Dunkel-Wechsel. */
class GalleryTrashModel : ViewModel() {
    /** Laufende Anfrage an das System, solange dessen Rückfrage offen ist. */
    var run: GalleryTrashRun? = null

    var note by mutableStateOf<GalleryNote?>(null)

    /** Uris, die „Rückgängig“ zurückholt. */
    var undoUris by mutableStateOf<List<String>>(emptyList())

    /** Gesetzt, wenn die Datei im Papierkorb des Dateimanagers liegt; leer = System-Papierkorb. */
    var undoFiles: List<UndoEntry> = emptyList()

    /** Betrachter: gelöschte Bilder, die nicht mehr gezeigt werden. */
    var gone by mutableStateOf<Set<String>>(emptySet())

    /** Betrachter: dieses Bild nach dem Wiederherstellen wieder zeigen. */
    var jumpTo by mutableStateOf<String?>(null)

    /** Übernimmt das Ergebnis einer beendeten Anfrage an den System-Papierkorb. */
    fun finished(run: GalleryTrashRun) {
        if (run.done.isNotEmpty() || !run.trash) {
            undoUris = GalleryTrashLogic.undoAfter(run = run, before = undoUris)
            undoFiles = emptyList()
        }
        if (run.trash) {
            gone = gone + run.done
        } else {
            gone = gone - run.done.toSet()
            jumpTo = run.done.firstOrNull()
        }
        val undo = if (run.trash) run.done.isNotEmpty() else undoUris.isNotEmpty()
        note = GalleryNote(text = GalleryTrashLogic.resultText(run), undo = undo)
    }
}

/**
 * Legt Medien in den System-Papierkorb oder holt sie zurück (ab Android 11). Das System fragt dabei selbst nach.
 * Als Feld der Activity anlegen, damit die Antwort auch nach einem Neuaufbau ankommt.
 */
class GalleryTrashHost(private val activity: ComponentActivity, private val onDone: (GalleryTrashRun) -> Unit = {}) {
    val model: GalleryTrashModel by lazy { ViewModelProvider(activity)[GalleryTrashModel::class.java] }

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        answered(ok = result.resultCode == Activity.RESULT_OK)
    }

    /** false = es läuft schon eine Anfrage oder es gibt nichts zu tun. */
    fun start(uris: List<String>, trash: Boolean): Boolean {
        if (uris.isEmpty() || model.run != null) return false
        model.run = GalleryTrashLogic.begin(uris = uris, trash = trash)
        askNext()
        return true
    }

    private fun askNext() {
        val run = model.run ?: return
        val part = run.open.firstOrNull()
        if (part == null) {
            settle(run)
            return
        }
        val sent = if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                val request = MediaStore.createTrashRequest(activity.contentResolver, part.map { Uri.parse(it) }, run.trash)
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }.isSuccess
        } else {
            false
        }
        // Kein Ausweichen auf endgültiges Löschen: Dann bleibt alles, wie es ist.
        if (!sent) settle(GalleryTrashLogic.stopped(run = run, cancelled = false))
    }

    private fun answered(ok: Boolean) {
        val run = model.run ?: return
        if (!ok) {
            settle(GalleryTrashLogic.stopped(run = run, cancelled = true))
            return
        }
        activity.lifecycleScope.launch {
            var checked = false
            try {
                val wrong = withContext(Dispatchers.IO) {
                    GalleryStore.wrongTrashState(resolver = activity.contentResolver, uris = run.open.first(), trash = run.trash)
                }
                model.run = GalleryTrashLogic.confirmed(run = run, wrong = wrong)
                checked = true
            } finally {
                // Seite währenddessen neu aufgebaut: nicht für immer als „läuft“ gelten.
                if (!checked) model.run = null
            }
            askNext()
        }
    }

    private fun settle(run: GalleryTrashRun) {
        model.run = null
        model.finished(run)
        onDone(run)
    }
}

/** Zeigt [note] als Meldung am unteren Rand, bei Bedarf mit „Rückgängig“. */
@Composable
fun GalleryNoteHost(note: GalleryNote?, onUndo: () -> Unit, onGone: (GalleryNote) -> Unit, modifier: Modifier = Modifier) {
    val snack = remember { SnackbarHostState() }
    val undo by rememberUpdatedState(onUndo)
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(note) {
        if (note == null) return@LaunchedEffect
        val result = snack.showSnackbar(
            message = note.text,
            actionLabel = if (note.undo) "Rückgängig" else null,
            duration = SnackbarDuration.Long,
        )
        gone(note)
        if (result == SnackbarResult.ActionPerformed) undo()
    }
    SnackbarHost(hostState = snack, modifier = modifier)
}
