package se.eobd.app

import android.app.Application
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.*
import se.eobd.core.*
import java.util.concurrent.Executors

class ObdViewModel(app: Application) : AndroidViewModel(app) {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "obd-io") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val usb = app.getSystemService(UsbManager::class.java)
    private var transport: UsbTransport? = null
    private var proto: KLineProtocol? = null
    private val rawLog = RawLog()
    private var liveJob: Job? = null
    private val csv = StringBuilder()

    var status by mutableStateOf("Ej ansluten")
    var usbInfo by mutableStateOf("Ingen USB-enhet")
    var protocolChoice by mutableStateOf(ProtocolType.AUTO)
    var dtr by mutableStateOf(false)
    var rts by mutableStateOf(false)
    var slowPulse by mutableStateOf(false)
    var supported by mutableStateOf<List<Int>>(emptyList())
    var live by mutableStateOf<Map<String, String>>(emptyMap())
    var dtcs by mutableStateOf<List<String>>(emptyList())
    var pendingDtcs by mutableStateOf<List<String>>(emptyList())
    var vin by mutableStateOf("")
    var logText by mutableStateOf("")
    var logging by mutableStateOf(false)

    fun refreshDevice(): UsbDevice? {
        val d = usb.deviceList.values.firstOrNull { it.vendorId == 0x0403 } ?: usb.deviceList.values.firstOrNull()
        usbInfo = d?.let { "%s  VID %04X / PID %04X".format(it.productName ?: "USB", it.vendorId, it.productId) } ?: "Ingen USB-enhet"
        return d
    }

    fun onDetached() { disconnect(); status = "USB urkopplad"; refreshDevice() }

    /** Anslutningstest: USB hittad -> öppna -> init (eko kontrolleras i varje ram). */
    fun connect(device: UsbDevice) {
        scope.launch {
            try {
                status = "Öppnar USB…"
                disconnectInternal()
                val t = UsbTransport(usb, device, dtr, rts); t.open(); transport = t
                val p = KLineProtocol(t, rawLog); p.lowPulseVia360Baud = slowPulse; proto = p
                status = "USB ok (${t.idText}). Initierar…"
                val used = p.connect(protocolChoice)
                status = "Ansluten: $used, keybytes ${p.keyBytes?.let { "%02X %02X".format(it.first, it.second) }}"
                supported = p.readSupportedPids()
            } catch (e: Exception) {
                status = "Fel: ${e.message}. Exportera råloggen och skicka den."
                disconnectInternal()
            } finally { logText = rawLog.export() }
        }
    }

    fun disconnect() { liveJob?.cancel(); scope.launch { disconnectInternal() } }
    private fun disconnectInternal() { proto = null; transport?.close(); transport = null }

    fun startLive() {
        val p = proto ?: return
        liveJob?.cancel()
        csv.setLength(0); csv.append("tid_ms;").append(Obd.livePids.values.joinToString(";") { it.name }).append('\n')
        liveJob = scope.launch {
            val pids = Obd.livePids.values.filter { it.pid in supported }
            var fails = 0
            while (isActive) {
                try {
                    val values = pids.associate { it.name to it.let { i -> p.readPid(i) } }
                    live = values.mapValues { (n, v) -> "%.1f %s".format(v, pids.first { it.name == n }.unit) }
                    if (logging) csv.append(System.currentTimeMillis()).append(';')
                        .append(Obd.livePids.values.joinToString(";") { values[it.name]?.toString() ?: "" }).append('\n')
                    fails = 0
                } catch (e: ObdException) {
                    status = "Läsfel: ${e.message}"
                    if (++fails >= 3) { reconnect(); fails = 0 }
                }
                logText = rawLog.export()
            }
        }
    }
    fun stopLive() { liveJob?.cancel() }
    fun csvText(): String = csv.toString()

    private fun reconnect() {
        val p = proto ?: return
        try { p.connect(p.active ?: protocolChoice); status = "Återansluten" } catch (e: ObdException) { status = "Omanslutning misslyckades: ${e.message}" }
    }

    fun readDtcs() { run { dtcs = it.readDtcs(0x03); pendingDtcs = it.readDtcs(0x07) } }
    /** Anropas först efter bekräftelsedialog i UI. */
    fun clearDtcs() { run { it.clearDtcs(); dtcs = emptyList(); pendingDtcs = emptyList() } }
    fun readVin() { run { vin = it.readVin() ?: "VIN stöds inte" } }

    private fun run(block: (KLineProtocol) -> Unit) {
        val p = proto ?: run { status = "Inte ansluten"; return }
        liveJob?.cancel()
        scope.launch {
            try { block(p) } catch (e: ObdException) { status = "Fel: ${e.message}" } finally { logText = rawLog.export() }
        }
    }

    override fun onCleared() { liveJob?.cancel(); scope.launch { disconnectInternal() }; super.onCleared() }
}
