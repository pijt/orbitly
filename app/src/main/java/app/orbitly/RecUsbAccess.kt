package app.orbitly

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat

/** Geräte finden und öffnen. Alles Protokollwissen steht in [RecUsbBulkOnly] und [RecUsbScsiDevice]. */
internal object RecUsbAccess {
    fun manager(context: Context): UsbManager? = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    fun choice(device: UsbDevice): RecUsbChoice = RecUsbChoice.of(
        (0 until device.interfaceCount).map { i ->
            val intf = device.getInterface(i)
            RecUsbInterfaceInfo(
                index = i,
                id = intf.id,
                cls = intf.interfaceClass,
                subclass = intf.interfaceSubclass,
                protocol = intf.interfaceProtocol,
                hasBulkPair = bulk(intf, UsbConstants.USB_DIR_IN) != null && bulk(intf, UsbConstants.USB_DIR_OUT) != null,
            )
        },
    )

    /** Angeschlossene Speicher in fester Reihenfolge. */
    fun storageDevices(context: Context): List<UsbDevice> = try {
        manager(context)?.deviceList?.values.orEmpty()
            .filter { choice(it) != RecUsbChoice.None }
            .sortedBy { it.deviceName }
    } catch (e: RuntimeException) {
        emptyList()
    }

    private fun bulk(intf: UsbInterface, direction: Int): UsbEndpoint? = (0 until intf.endpointCount)
        .map { intf.getEndpoint(it) }
        .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction }

    /** null, wenn sich das Gerät nicht übernehmen lässt. Danach gehört es bis zum Neueinstecken nicht mehr Android. */
    fun connect(manager: UsbManager, device: UsbDevice, choice: RecUsbChoice.BulkOnly): RecUsbTransport? {
        val intf = device.getInterface(choice.index)
        val input = bulk(intf, UsbConstants.USB_DIR_IN) ?: return null
        val output = bulk(intf, UsbConstants.USB_DIR_OUT) ?: return null
        val connection = manager.openDevice(device) ?: return null
        var ready = false
        try {
            if (!connection.claimInterface(intf, true)) return null
            // Hat Android vorher die neuere Übertragungsart gewählt, hier auf Bulk-Only zurückstellen.
            if (choice.selectVariant && !connection.setInterface(intf)) {
                connection.releaseInterface(intf)
                return null
            }
            ready = true
            return Transport(manager, device.deviceName, connection, intf, input, output)
        } finally {
            if (!ready) connection.close()
        }
    }

    private class Transport(
        private val manager: UsbManager,
        private val deviceName: String,
        private val connection: UsbDeviceConnection,
        private val intf: UsbInterface,
        private val input: UsbEndpoint,
        private val output: UsbEndpoint,
    ) : RecUsbTransport {
        private var closed = false
        override val interfaceId = intf.id
        override val endpointIn = input.address
        override val endpointOut = output.address
        override val isAttached: Boolean
            get() = !closed && runCatching { manager.deviceList.containsKey(deviceName) }.getOrDefault(false)

        override fun bulkOut(data: ByteArray, length: Int, timeoutMs: Int) =
            connection.bulkTransfer(output, data, length, timeoutMs)

        override fun bulkIn(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int) =
            connection.bulkTransfer(input, buffer, offset, length, timeoutMs)

        override fun control(request: RecUsbRequest, buffer: ByteArray?, timeoutMs: Int) = connection.controlTransfer(
            request.type, request.request, request.value, request.index, buffer, request.length, timeoutMs,
        )

        override fun resynchronize() {
            connection.setInterface(intf)
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                connection.releaseInterface(intf)
            } finally {
                connection.close()
            }
        }
    }
}

/** Systemfrage „Zugriff auf USB-Gerät erlauben“. */
object RecUsbPermission {
    private const val WAIT_MS = 120_000L
    private var pendingDevice: String? = null
    private var pendingSince = 0L
    private var denied: String? = null

    internal sealed interface State {
        data object Granted : State
        data object Asked : State
        data object Denied : State
    }

    /**
     * Fragt höchstens einmal gleichzeitig. Eine Ablehnung wird einmal gemeldet; erst der nächste Versuch fragt wieder.
     * So entsteht keine Endlosfrage, wenn die Oberfläche nach der Antwort von selbst neu öffnet.
     */
    @Synchronized
    internal fun ensure(context: Context, manager: UsbManager, device: UsbDevice): State {
        val name = device.deviceName
        if (manager.hasPermission(device)) {
            pendingDevice = null
            denied = null
            return State.Granted
        }
        if (denied == name) {
            denied = null
            return State.Denied
        }
        if (pendingDevice == name && SystemClock.elapsedRealtime() - pendingSince < WAIT_MS) return State.Asked

        val app = context.applicationContext
        val action = "${app.packageName}.REC_USB_PERMISSION"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                runCatching { app.unregisterReceiver(this) }
                answered(name, runCatching { manager.hasPermission(device) }.getOrDefault(false))
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        // Veränderbar, weil das System die Antwort in den Intent schreibt; dafür verlangt Android 14 ein festes Ziel.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        try {
            val answer = PendingIntent.getBroadcast(
                app, 0, Intent(action).setPackage(app.packageName), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
            )
            manager.requestPermission(device, answer)
        } catch (e: RuntimeException) {
            runCatching { app.unregisterReceiver(receiver) }
            throw e
        }
        pendingDevice = name
        pendingSince = SystemClock.elapsedRealtime()
        return State.Asked
    }

    @Synchronized
    private fun answered(name: String, granted: Boolean) {
        if (pendingDevice == name) pendingDevice = null
        denied = if (granted) null else name
    }
}
