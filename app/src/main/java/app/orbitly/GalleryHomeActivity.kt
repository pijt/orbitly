package app.orbitly

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Einstiegsansicht der Galerie: Raster der Bilder und Videos aus dem MediaStore (Alben, Alle, Zuletzt).
 * Tippen auf ein Bild öffnet den [ViewerActivity] mit der Bilderliste der sichtbaren Ansicht (Wischen bleibt),
 * Tippen auf ein Video den Player mit den Videos der Ansicht. Nicht exportiert; ein Launcher-Alias kommt von anderer Stelle.
 */
class GalleryHomeActivity : ComponentActivity() {
    /** Zählt hoch, wenn neu geladen werden soll (onResume, nach Löschen). */
    private var reloadTick by mutableIntStateOf(0)

    /** Für die Rückmeldung nach der System-Rückfrage: dort angefragte und vorher schon gelöschte Dateien. */
    private var pendingAsked = 0
    private var pendingDeleted = 0

    private val deleteRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val asked = pendingAsked
        if (asked > 0) {
            val ok = result.resultCode == RESULT_OK
            val text = GalleryLogic.deleteResult(
                deleted = pendingDeleted + if (ok) asked else 0,
                failed = if (ok) 0 else asked,
                cancelled = !ok,
            )
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        }
        pendingAsked = 0
        pendingDeleted = 0
        reloadTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    GalleryRoot(
                        tick = reloadTick,
                        onOpen = { item, visible -> openItem(item = item, visible = visible) },
                        onShare = { items -> share(items) },
                        onDelete = { items -> delete(items) },
                        onClose = { finish() },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Nach Rückkehr aus Betrachter/Player/Einstellungen neu lesen (Löschen, Filter, Rechte).
        reloadTick++
    }

    private fun openItem(item: GalleryItem, visible: List<GalleryItem>) {
        if (item.isImage) {
            val (siblings, _) = GalleryLogic.viewerSiblings(visible = visible, tapped = item)
            val intent = Intent(this, ViewerActivity::class.java)
                .setDataAndType(Uri.parse(item.uri), "image/*")
                .putStringArrayListExtra(ViewerActivity.EXTRA_SIBLINGS, ArrayList(siblings))
            startActivity(intent)
        } else {
            val (list, index) = GalleryLogic.playerList(visible = visible, tapped = item)
            VideoPlayerActivity.start(this, list.map { Uri.parse(it) }, index)
        }
    }

    private fun share(items: List<GalleryItem>) {
        val chooser = GalleryStore.shareIntent(items) ?: return
        runCatching { startActivity(chooser) }
            .onFailure { Toast.makeText(this, "Teilen hat nicht geklappt. Wähle weniger Dateien aus und versuche es noch einmal.", Toast.LENGTH_LONG).show() }
    }

    private fun delete(items: List<GalleryItem>) {
        lifecycleScope.launch {
            val failed = withContext(Dispatchers.IO) { GalleryStore.delete(contentResolver, items) }
            if (failed.isNotEmpty()) {
                // Ab Android 11 fragt das System für Dateien, die die App nicht selbst löschen darf.
                if (Build.VERSION.SDK_INT >= 30) {
                    val sent = runCatching {
                        MediaStore.createDeleteRequest(contentResolver, failed.map { Uri.parse(it.uri) }).intentSender
                    }.getOrNull()
                    if (sent != null) {
                        pendingAsked = failed.size
                        pendingDeleted = items.size - failed.size
                        deleteRequest.launch(IntentSenderRequest.Builder(sent).build())
                        return@launch
                    }
                }
            }
            Toast.makeText(
                this@GalleryHomeActivity,
                GalleryLogic.deleteResult(deleted = items.size - failed.size, failed = failed.size),
                Toast.LENGTH_LONG,
            ).show()
            reloadTick++
        }
    }
}

/** Rechte für Bilder und Videos (Android 13+: READ_MEDIA_IMAGES/VIDEO, davor READ_EXTERNAL_STORAGE). */
object GalleryAccess {
    fun fullPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun requestPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 34) fullPermissions() + "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
        else fullPermissions()

    private fun has(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasFull(context: Context): Boolean =
        (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) ||
            fullPermissions().all { has(context, it) }

    /** Android 14: nur ausgewählte Fotos/Videos freigegeben. */
    fun hasPartial(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 34 && !hasFull(context) && has(context, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")

    fun hasAny(context: Context): Boolean = hasFull(context) || hasPartial(context)
}

@Composable
private fun GalleryRoot(
    tick: Int,
    onOpen: (item: GalleryItem, visible: List<GalleryItem>) -> Unit,
    onShare: (List<GalleryItem>) -> Unit,
    onDelete: (List<GalleryItem>) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { GalleryPrefs(context) }
    val filterStore = remember { MediaFolderFilterStore(context) }
    var state by remember { mutableStateOf(prefs.load()) }
    var config by remember { mutableStateOf(filterStore.load()) }
    var media by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var access by remember { mutableStateOf(GalleryAccess.hasAny(context)) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var permanentlyDenied by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = GalleryAccess.hasAny(context)
        val activity = context as? android.app.Activity
        val rationale = activity != null && GalleryAccess.requestPermissions().any {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }
        permanentlyDenied = MediaLibrary.permanentlyDenied(requested = true, granted = access, showRationale = rationale)
    }

    // Neu laden: bei jedem Zurückkehren (tick), nach neuem Recht und mit aktuellem Ordner-Filter.
    LaunchedEffect(tick, access) {
        access = GalleryAccess.hasAny(context)
        config = filterStore.load()
        if (!access) {
            media = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        media = withContext(Dispatchers.IO) { GalleryStore.query(context.contentResolver) }
        loading = false
    }

    if (!access) {
        GalleryPermissionPrompt(
            permanentlyDenied = permanentlyDenied,
            onRequest = { requested = true; launcher.launch(GalleryAccess.requestPermissions()) },
            onOpenSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                )
            },
            onClose = onClose,
        )
        return
    }

    val shown = remember(media, config) { GalleryLogic.applyFilter(items = media, cfg = config) }
    GalleryScreen(
        media = shown,
        loading = loading,
        startView = state.startView,
        sort = state.sort,
        showHidden = config.showHidden,
        filterActive = GalleryLogic.filterActive(config),
        partialAccess = GalleryAccess.hasPartial(context),
        onSortChange = { sort ->
            prefs.saveSort(sort)
            state = state.copy(sort = sort)
        },
        onStartViewChange = { view ->
            prefs.saveStartView(view)
            state = state.copy(startView = GalleryPrefsCodec.decodeStartView(view.name))
        },
        onShowHiddenChange = { on ->
            // Gemeinsame Einstellung mit der Medienbibliothek (MediaFolderFilterStore).
            val next = config.copy(showHidden = on)
            filterStore.save(next)
            config = next
        },
        onOpen = onOpen,
        onShare = onShare,
        onDelete = onDelete,
        onMoreAccess = { requested = true; launcher.launch(GalleryAccess.requestPermissions()) },
        onClose = onClose,
    )
}
