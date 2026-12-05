package se.eobd.app

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import se.eobd.core.Transport

/** Galletto 1260 (FTDI FT232) via usb-serial-for-android. Alla anrop ska ske från en och samma I/O-tråd. */
class UsbTransport(
    private val manager: UsbManager,
    private val device: UsbDevice,
    var dtr: Boolean = false,
    var rts: Boolean = false,
) : Transport {
    private var conn: UsbDeviceConnection? = null
    private var port: UsbSerialPort? = null
    private val buf = ByteArray(256)
    private val queue = java.util.ArrayDeque<Int>()
    val idText get() = "VID %04X / PID %04X".format(device.vendorId, device.productId)

    override fun open() {
        val c = manager.openDevice(device) ?: throw java.io.IOException("Kunde inte öppna USB-enheten (behörighet?)")
        conn = c
        val p = FtdiSerialDriver(device).ports[0]
        p.open(c)
        p.setParameters(10400, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        try { p.dtr = dtr; p.rts = rts } catch (_: Exception) {}
        try { (p as com.hoho.android.usbserial.driver.FtdiSerialDriver.FtdiSerialPort).latencyTimer = 1 } catch (_: Throwable) {}
        port = p
    }

    override fun setBaudRate(baud: Int) {
        port!!.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
    }
    override fun setBreak(on: Boolean) { port!!.setBreak(on) }
    override fun write(data: ByteArray) { port!!.write(data, 200) }
    override fun readByte(timeoutMs: Int): Int {
        if (queue.isEmpty()) {
            val n = port!!.read(buf, timeoutMs.coerceAtLeast(1))
            for (i in 0 until n) queue.add(buf[i].toInt() and 0xFF)
        }
        return if (queue.isEmpty()) -1 else queue.poll()
    }
    override fun purge() {
        try { port?.purgeHwBuffers(true, true) } catch (_: Exception) {}
        queue.clear()
        while (true) { val n = try { port!!.read(buf, 5) } catch (_: Exception) { 0 }; if (n <= 0) break }
    }
    override fun delay(ms: Long) { Thread.sleep(ms) }
    override fun close() {
        try { port?.close() } catch (_: Exception) {}
        conn?.close(); port = null; conn = null
    }
}
