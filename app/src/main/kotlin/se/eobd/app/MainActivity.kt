package se.eobd.app

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import se.eobd.core.Obd
import se.eobd.core.ProtocolType

class MainActivity : ComponentActivity() {
    private val vm: ObdViewModel by viewModels()
    private val ACTION = "se.eobd.app.USB_PERMISSION"

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> vm.onDetached()
                ACTION -> {
                    val dev = vm.refreshDevice()
                    if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && dev != null) vm.connect(dev)
                    else vm.status = "USB-behörighet nekad"
                }
            }
        }
    }

    private fun connectWithPermission() {
        val dev: UsbDevice = vm.refreshDevice() ?: run { vm.status = "Ingen USB-enhet hittad"; return }
        val um = getSystemService(UsbManager::class.java)
        if (um.hasPermission(dev)) { vm.connect(dev); return }
        val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION).setPackage(packageName), PendingIntent.FLAG_MUTABLE)
        um.requestPermission(dev, pi)
    }

    private fun share(title: String, text: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), title))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val f = IntentFilter(ACTION).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(receiver, f)
        vm.refreshDevice()
        setContent { MaterialTheme { Screen() } }
    }

    override fun onDestroy() { unregisterReceiver(receiver); super.onDestroy() }

    @Composable
    private fun Screen() {
        var confirmClear by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("EOBD – K-line", style = MaterialTheme.typography.titleLarge)
            Text("USB: ${vm.usbInfo}"); Text("Status: ${vm.status}")
            Row { ProtocolType.values().forEach { p ->
                FilterChip(selected = vm.protocolChoice == p, onClick = { vm.protocolChoice = p }, label = { Text(p.name.replace('_', ' ')) }, modifier = Modifier.padding(end = 4.dp)) } }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row { Checkbox(vm.dtr, { vm.dtr = it }); Text("DTR") }
                Row { Checkbox(vm.rts, { vm.rts = it }); Text("RTS") }
                Row { Checkbox(vm.slowPulse, { vm.slowPulse = it }); Text("Puls via 360 baud") }
            }
            Button(onClick = { connectWithPermission() }) { Text("1. Anslutningstest") }
            Text("2. Stödda PID: " + vm.supported.joinToString(" ") { "%02X".format(it) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.startLive() }) { Text("3. Livedata") }
                OutlinedButton(onClick = { vm.stopLive() }) { Text("Stopp") }
            }
            vm.live.forEach { (k, v) -> Text("$k: $v") }
            Row { Checkbox(vm.logging, { vm.logging = it }); Text("CSV-logga livedata") }
            OutlinedButton(onClick = { share("CSV", vm.csvText()) }) { Text("7. Exportera CSV") }
            Button(onClick = { vm.readDtcs() }) { Text("4. Läs felkoder (03/07)") }
            Text("Lagrade: ${vm.dtcs.joinToString()}"); Text("Pågående: ${vm.pendingDtcs.joinToString()}")
            OutlinedButton(onClick = { confirmClear = true }) { Text("Radera felkoder (04)") }
            Button(onClick = { vm.readVin() }) { Text("5. Läs VIN") }
            Text(vm.vin)
            OutlinedButton(onClick = { share("Rålogg", vm.logText) }) { Text("6. Exportera rålogg") }
            Text(vm.logText.lines().takeLast(30).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
        }
        if (confirmClear) AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Radera felkoder?") },
            text = { Text("Detta raderar lagrade felkoder och frysdata i motorstyrdonet.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.clearDtcs() }) { Text("Radera") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Avbryt") } })
    }
}
