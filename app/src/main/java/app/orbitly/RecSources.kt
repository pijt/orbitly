package app.orbitly

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Quellen für die Wiederherstellung, ausschließlich lesend. [list], [open] und [imageFile] blockieren und gehören
 * nicht auf den Hauptthread. [RecSourceInfo.sizeBytes] 0 bedeutet: Größe erst nach dem Öffnen bekannt.
 */
object RecSources {
    private const val IMAGE_PREFIX = "image:"
    private const val SD_PREFIX = "sdcard:"
    private val memory = RecSourceMemory()
    private val slots = mutableMapOf<String, List<RecUsbSlot.Ready>>()
    private val trials = mutableMapOf<String, Boolean>()

    fun list(context: Context): List<RecSourceInfo> = usbSources(context) + cardSources(context)

    fun open(context: Context, info: RecSourceInfo): RecOpenResult = try {
        when (info.type) {
            RecSourceType.USB_STORAGE -> openUsb(context, info)
            RecSourceType.SD_CARD_ROOT -> openCard(context, info)
            RecSourceType.IMAGE_FILE -> openImage(context, info)
        }
    } catch (e: RecSourceGoneException) {
        RecOpenResult.Failed(e.message ?: RecUsbTexts.UNREADABLE)
    } catch (e: IOException) {
        RecOpenResult.Failed(RecUsbTexts.UNREADABLE)
    } catch (e: RuntimeException) {
        // Zum Beispiel SecurityException, wenn das Gerät während der Frage abgezogen wurde.
        RecOpenResult.Failed(RecUsbTexts.UNREADABLE)
    }

    // ---- USB ----

    private class UsbEntry(val device: android.hardware.usb.UsbDevice, val key: String)

    private fun usbEntries(context: Context): List<UsbEntry> {
        val devices = RecUsbAccess.storageDevices(context)
        val models = devices.map { RecSourceLogic.usbKey(it.vendorId, it.productId) }
        return devices.mapIndexed { i, device ->
            val twin = models.count { it == models[i] } > 1
            if (twin) memory.markAmbiguous(models[i])
            UsbEntry(device, if (twin) "${models[i]}@${device.deviceName}" else models[i])
        }
    }

    private fun usbSources(context: Context): List<RecSourceInfo> = usbEntries(context).flatMap { entry ->
        val maker = entry.device.manufacturerName?.trim().orEmpty()
        val product = entry.device.productName?.trim().orEmpty()
        val title = listOf(maker, product).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "USB-Speicher" }
        val blocked = if (RecUsbAccess.choice(entry.device) == RecUsbChoice.UasOnly) RecUsbTexts.UAS_ONLY else null
        val known = synchronized(slots) { slots[entry.device.deviceName] }.orEmpty()
        if (known.size > 1) {
            known.map { slot ->
                RecSourceInfo(
                    RecSourceLogic.slotId(entry.key, slot.lun), "$title, Fach ${slot.lun + 1}",
                    RecSourceType.USB_STORAGE, slot.sizeBytes, blocked,
                )
            }
        } else {
            val size = known.singleOrNull()?.sizeBytes ?: 0L
            listOf(RecSourceInfo(entry.key, title, RecSourceType.USB_STORAGE, size, blocked))
        }
    }

    private fun openUsb(context: Context, info: RecSourceInfo): RecOpenResult {
        val (key, lun) = RecSourceLogic.splitSlot(info.id)
        val entry = usbEntries(context).firstOrNull { it.key == key } ?: return RecOpenResult.Failed(RecUsbTexts.DETACHED)
        val device = entry.device
        val choice = RecUsbAccess.choice(device) as? RecUsbChoice.BulkOnly
            ?: return RecOpenResult.Failed(RecUsbTexts.UAS_ONLY)
        val manager = RecUsbAccess.manager(context) ?: return RecOpenResult.Failed(RecUsbTexts.DETACHED)
        when (RecUsbPermission.ensure(context, manager, device)) {
            RecUsbPermission.State.Asked -> return RecOpenResult.PermissionRequested
            RecUsbPermission.State.Denied -> return RecOpenResult.Failed(RecUsbTexts.PERMISSION_DENIED)
            RecUsbPermission.State.Granted -> Unit
        }
        val transport = RecUsbAccess.connect(manager, device, choice) ?: return RecOpenResult.Failed(RecUsbTexts.CLAIM_FAILED)
        val disk = RecUsbScsiDevice(RecUsbBulkOnly(transport))
        var opened = false
        try {
            val all = disk.slots()
            val ready = all.filterIsInstance<RecUsbSlot.Ready>()
            synchronized(slots) { slots[device.deviceName] = ready }
            if (all.size > 1) memory.markAmbiguous(RecSourceLogic.usbKey(device.vendorId, device.productId))
            val slot = when {
                lun != null -> ready.firstOrNull { it.lun == lun }
                ready.size > 1 -> return RecOpenResult.Failed(RecUsbTexts.SEVERAL_CARDS)
                else -> ready.singleOrNull()
            }
            if (slot == null) {
                val problem = all.filterIsInstance<RecUsbSlot.Unusable>().firstOrNull { lun == null || it.lun == lun }
                return RecOpenResult.Failed(problem?.message ?: RecUsbTexts.NO_CARD)
            }
            val source = RecBufferedSource(info.title, disk.reader(slot))
            memory.remember(info.id, RecImageVolumeIds.of(source))
            opened = true
            return RecOpenResult.Opened(source)
        } finally {
            if (!opened) disk.close()
        }
    }

    // ---- Karte im Gerät ----

    private class Volume(val uuid: String?, val description: String, val kind: RecSourceLogic.VolumeKind)

    /** Wechseldatenträger, die Android kennt; USB-Sticks sind als solche markiert. */
    private fun volumes(context: Context): List<Volume> {
        val storage = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return emptyList()
        val mounts = runCatching { RecRootLogic.parseMounts(File("/proc/self/mounts").readText()) }.getOrDefault(emptyList())
        val usbAttached = RecUsbAccess.storageDevices(context).isNotEmpty()
        return storage.storageVolumes.filter { it.isRemovable && !it.isPrimary }.map { v ->
            val description = v.getDescription(context).orEmpty()
            val major = v.uuid?.let { RecRootLogic.volumeDevice(mounts, it) }?.first
            Volume(v.uuid, description, RecSourceLogic.volumeKind(major, description, usbAttached))
        }
    }

    private fun cardSources(context: Context): List<RecSourceInfo> =
        volumes(context).filter { it.kind != RecSourceLogic.VolumeKind.USB }.mapIndexed { i, v ->
            val size = v.uuid?.let { runCatching { File("/storage/$it").totalSpace }.getOrDefault(0L) } ?: 0L
            RecSourceInfo(
                id = SD_PREFIX + (v.uuid ?: "?$i"),
                title = v.description.ifBlank { "SD-Karte" },
                type = RecSourceType.SD_CARD_ROOT,
                sizeBytes = size,
                blockedReason = cardBlocked(v.uuid),
            )
        }

    /** Fragt weder nach Root noch nach Shizuku; ein erlaubtes Shizuku wird wirklich ausprobiert. */
    private fun cardBlocked(uuid: String?): String? {
        val shizuku = RecShell.hasPermission()
        if (shizuku && tryShizuku(uuid)) return null
        if (RecRootSu.find() != null) return null
        return when {
            shizuku -> RecRootTexts.SHIZUKU_FAILED
            RecShell.available() -> RecRootTexts.SHIZUKU_NOT_ALLOWED
            else -> RecRootTexts.NO_ACCESS
        }
    }

    private fun tryShizuku(uuid: String?): Boolean {
        val key = "${RecRootShizuku.userId()}/$uuid"
        synchronized(trials) { trials[key] }?.let { return it }
        // Der Versuch startet Prozesse; auf dem Hauptthread bleibt das Ergebnis bis zum nächsten Aufruf offen.
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        val ok = RecRootLogic.readableCard(RecRootShizuku, uuid) != null
        synchronized(trials) { trials[key] = ok }
        return ok
    }

    private fun openCard(context: Context, info: RecSourceInfo): RecOpenResult {
        val name = info.id.removePrefix(SD_PREFIX)
        val uuid = name.takeUnless { it.startsWith("?") }
        val present = volumes(context).any { it.kind != RecSourceLogic.VolumeKind.USB && it.uuid == uuid }
        if (!present) return RecOpenResult.Failed(RecUsbTexts.CARD_REMOVED)

        val shizuku = if (RecShell.hasPermission()) RecRootShizuku else null
        return when (val access = RecRootLogic.access(uuid, shizuku, RecRootSu.find())) {
            is RecRootLogic.Access.Open -> openedCard(info, access.runner, access.disk)
            RecRootLogic.Access.ShizukuFailed -> RecOpenResult.Failed(RecRootTexts.SHIZUKU_FAILED)
            RecRootLogic.Access.RootDenied -> RecOpenResult.Failed(RecRootTexts.ROOT_DENIED)
            RecRootLogic.Access.NotReadable -> RecOpenResult.Failed(RecRootTexts.CARD_NOT_READABLE)
            RecRootLogic.Access.NoWay -> RecOpenResult.Failed(
                if (RecShell.available()) RecRootTexts.SHIZUKU_NOT_ALLOWED else RecRootTexts.NO_ACCESS,
            )
        }
    }

    private fun openedCard(info: RecSourceInfo, runner: RecRootRunner, disk: RecRootDisk): RecOpenResult {
        val source = RecBufferedSource(info.title, RecRootReader(runner, disk))
        val found = RecImageVolumeIds.of(source)
        val own = info.id.removePrefix(SD_PREFIX).takeUnless { it.startsWith("?") }
        memory.remember(info.id, found.copy(ids = found.ids + listOfNotNull(own)))
        return RecOpenResult.Opened(source)
    }

    // ---- Abbilddatei ----

    /** null, wenn die Datei gar nicht erreichbar ist; sonst mit [RecSourceInfo.blockedReason], falls ungeeignet. */
    fun imageFile(context: Context, uri: Uri): RecSourceInfo? = try {
        val reader = imageReader(context, uri)
        val size = reader?.use { it.sizeBytes } ?: 0L
        RecSourceInfo(
            id = IMAGE_PREFIX + uri,
            title = displayName(context, uri),
            type = RecSourceType.IMAGE_FILE,
            sizeBytes = size,
            blockedReason = if (reader == null) RecImageTexts.NOT_RANDOM_ACCESS else null,
        )
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    private fun openImage(context: Context, info: RecSourceInfo): RecOpenResult {
        val reader = try {
            imageReader(context, Uri.parse(info.id.removePrefix(IMAGE_PREFIX)))
        } catch (e: IOException) {
            return RecOpenResult.Failed(RecImageTexts.NOT_FOUND)
        } catch (e: SecurityException) {
            return RecOpenResult.Failed(RecImageTexts.NOT_FOUND)
        } ?: return RecOpenResult.Failed(RecImageTexts.NOT_RANDOM_ACCESS)
        return RecOpenResult.Opened(RecBufferedSource(info.title, reader))
    }

    /** null = erreichbar, aber leer oder nicht an beliebiger Stelle lesbar. */
    private fun imageReader(context: Context, uri: Uri): RecImageChannelReader? {
        val file = context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("Nicht erreichbar")
        var reader: RecImageChannelReader? = null
        try {
            val channel = FileInputStream(file.fileDescriptor).channel
            if (RecImageChannelReader.isRandomAccess(channel)) reader = RecImageChannelReader(channel, file)
            return reader
        } finally {
            if (reader == null) file.close()
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        val name = if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
        } else {
            uri.lastPathSegment
        }
        return name?.takeIf { it.isNotBlank() } ?: "Abbilddatei"
    }

    // ---- Zuordnung eines Speicherziels ----

    /**
     * Datenträger, auf dem [path] liegt. Gleich der [RecSourceInfo.id] der Quelle = derselbe Datenträger;
     * [RecSourceLogic.INTERNAL] = interner Speicher; null = nicht sicher bestimmbar.
     */
    fun physicalIdOf(context: Context, path: String): String? {
        if (!path.startsWith("/")) return null
        val real = try {
            File(path).canonicalPath
        } catch (e: IOException) {
            return null
        }
        val uuid = when (val place = RecSourceLogic.place(real)) {
            RecSourceLogic.Place.Internal ->
                // Steckt der gemeinsame Speicher selbst auf einer Karte, ist „intern“ nicht sicher.
                return if (runCatching { Environment.isExternalStorageRemovable() }.getOrDefault(true)) null
                else RecSourceLogic.INTERNAL
            is RecSourceLogic.Place.Removable -> place.uuid
            RecSourceLogic.Place.Unknown -> return null
        }
        val all = volumes(context)
        val kind = all.firstOrNull { it.uuid.equals(uuid, ignoreCase = true) }?.kind
        val usb = usbEntries(context).map { it.key }
        return memory.idFor(uuid, kind, all.count { it.kind != RecSourceLogic.VolumeKind.USB }, usb)
    }
}

/** Reine Entscheidungen, ohne Android prüfbar. */
object RecSourceLogic {
    const val INTERNAL = "internal"

    enum class VolumeKind { SD, USB, UNKNOWN }

    sealed interface Place {
        data object Internal : Place
        data class Removable(val uuid: String) : Place
        data object Unknown : Place
    }

    fun usbKey(vendor: Int, product: Int): String = String.format(java.util.Locale.ROOT, "usb:%04x:%04x", vendor, product)

    fun slotId(key: String, lun: Int) = "$key#$lun"

    fun splitSlot(id: String): Pair<String, Int?> =
        if ('#' in id) id.substringBeforeLast('#') to id.substringAfterLast('#').toIntOrNull() else id to null

    /** Gerätenummer vor Beschreibung: Ein Stick mit eigenem Namen heißt bei Android nur noch so. */
    fun volumeKind(major: Int?, description: String, usbAttached: Boolean): VolumeKind = when {
        major == 179 -> VolumeKind.SD
        major == 8 || major in 65..71 || major in 128..135 -> VolumeKind.USB
        !usbAttached -> VolumeKind.SD
        Regex("\\b(usb|otg)\\b", RegexOption.IGNORE_CASE).containsMatchIn(description) ||
            description.startsWith("USB", ignoreCase = true) -> VolumeKind.USB
        else -> VolumeKind.UNKNOWN
    }

    /** [canonicalPath] ohne Verknüpfungen und `..`. */
    fun place(canonicalPath: String): Place {
        if (canonicalPath.split('/').any { it == ".." }) return Place.Unknown
        if (INTERNAL_PATH.containsMatchIn(canonicalPath)) return Place.Internal
        val uuid = REMOVABLE_PATH.find(canonicalPath)?.groupValues?.get(1) ?: return Place.Unknown
        return if (uuid == "emulated" || uuid == "self") Place.Unknown else Place.Removable(uuid)
    }

    private val INTERNAL_PATH =
        Regex("^/(data|sdcard|storage/emulated|storage/self/primary|mnt/user/[0-9]+/(emulated|primary))(/|$)")
    private val REMOVABLE_PATH =
        Regex("^/(?:storage|mnt/media_rw|mnt/user/[0-9]+|mnt/runtime/[a-z]+|mnt/pass_through/[0-9]+)/([0-9A-Za-z-]+)(?:/|$)")
}

/**
 * Merkt sich, welche Dateisysteme auf den geöffneten Quellen lagen. Nötig, weil dieselbe Karte nach der Suche
 * anders angeschlossen sein kann, etwa erst im USB-Leser und dann im Gerät. Im Zweifel ist die Antwort null.
 */
class RecSourceMemory {
    private val sourcesByVolume = mutableMapOf<String, MutableSet<String>>()
    private val ambiguous = mutableSetOf<String>()
    private var unidentified = false

    @Synchronized
    fun remember(sourceId: String, volumes: RecImageVolumeIds) {
        volumes.ids.forEach { sourcesByVolume.getOrPut(it.uppercase()) { mutableSetOf() } += sourceId }
        if (!volumes.complete) unidentified = true
    }

    /** Modell mehrfach angeschlossen oder mit mehreren Fächern: Der Modellname sagt nichts über den Datenträger. */
    @Synchronized
    fun markAmbiguous(usbKey: String) {
        ambiguous += usbKey
    }

    @Synchronized
    fun idFor(uuid: String, kind: RecSourceLogic.VolumeKind?, cardCount: Int, usbKeys: List<String>): String? {
        sourcesByVolume[uuid.uppercase()]?.let { return it.singleOrNull() }
        if (unidentified) return null
        return when (kind) {
            RecSourceLogic.VolumeKind.SD -> if (cardCount == 1) "sdcard:$uuid" else null
            RecSourceLogic.VolumeKind.USB -> usbKeys.singleOrNull()?.takeIf { it !in ambiguous }
            else -> null
        }
    }
}

/** Texte für die Oberfläche. */
object RecImageTexts {
    const val NOT_RANDOM_ACCESS =
        "Diese Datei ist leer oder lässt sich nur am Stück lesen, zum Beispiel aus einem Online-Speicher. " +
            "Kopiere sie zuerst auf das Gerät und wähle sie dort aus."
    const val NOT_FOUND = "Die Abbilddatei ist nicht mehr erreichbar. Wähle sie erneut aus."
}
