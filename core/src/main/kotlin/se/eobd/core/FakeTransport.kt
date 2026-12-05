package se.eobd.core

import java.util.ArrayDeque

/** Simulerad ECU på K-line med virtuell tid. Ekar allt som skickas. */
class FakeTransport(
    private val mode: ProtocolType = ProtocolType.KWP_FAST,
    var respondToInit: Boolean = true,
    var corruptChecksum: Boolean = false,
    var pendingCount: Int = 0,
    var supported: Set<Int> = setOf(0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x10),
    var dtcs: List<Int> = listOf(0x0133, 0x0405),
) : Transport {
    var now = 0L; private set
    private val rx = ArrayDeque<Int>()
    private val txBuf = mutableListOf<Byte>()
    private val transitions = mutableListOf<Pair<Long, Boolean>>()
    var baud = 0; private set
    var cleared = false; private set
    val written = mutableListOf<Byte>()
    private var pendingLeft = 0

    override fun open() {}
    override fun close() {}
    override fun setBaudRate(baud: Int) {
        this.baud = baud
        if (baud == 10400) transitions.clear()
    }
    override fun setBreak(on: Boolean) {
        transitions += now to on
        if (!on && mode != ProtocolType.KWP_FAST && transitions.firstOrNull { it.second }?.let { now - it.first >= 2000 } == true) slowInitDone()
    }
    override fun delay(ms: Long) { now += ms }
    override fun purge() { rx.clear(); if (txBuf.isNotEmpty() && false) txBuf.clear() }
    override fun readByte(timeoutMs: Int): Int {
        return if (rx.isEmpty()) { now += timeoutMs; -1 } else { now += 1; rx.poll() }
    }

    private fun slowInitDone() {
        val start = transitions.first { it.second }.first
        var addr = 0
        for (i in 0..7) {
            val t = start + 200L * (i + 1) + 100
            val low = transitions.lastOrNull { it.first <= t }?.second ?: false
            if (!low) addr = addr or (1 shl i)
        }
        transitions.clear()
        initDone = true
        if (!respondToInit || addr != 0x33) return
        val kb2 = if (mode == ProtocolType.ISO9141) 0x08 else 0x8F
        rx += listOf(0x55, if (mode == ProtocolType.ISO9141) 0x08 else 0xEF, kb2)
    }

    override fun write(data: ByteArray) {
        for (b in data) {
            if (baud == 360) { transitions += now to true; continue }
            written += b
            rx += b.toInt() and 0xFF // eko
            txBuf += b
            if (mode != ProtocolType.KWP_FAST && !initDone) { txBuf.clear(); continue }
            if (!acked && mode != ProtocolType.KWP_FAST) { acked = true; txBuf.clear(); rx += 0xCC; continue }
            tryHandleFrame()
        }
    }

    private var acked = false
    private var initDone = false

    private fun tryHandleFrame() {
        val f = txBuf.toByteArray()
        val data: ByteArray
        if (mode == ProtocolType.ISO9141) {
            if (f.size < 5 || f.size != 3 + expectedLen(f) + 1 ) return
            data = f.copyOfRange(3, f.size - 1)
        } else {
            val len = f[0].toInt() and 0x3F
            if (f.size < 4 + len) return
            data = f.copyOfRange(3, f.size - 1)
            if (!respondToInit && false) return
        }
        txBuf.clear()
        reply(data)
    }

    private fun expectedLen(f: ByteArray): Int = when (f[3].toInt()) {
        0x01, 0x09 -> 2
        else -> 1
    }

    private fun reply(req: ByteArray) {
        val m = req[0].toInt() and 0xFF
        if (m == 0x81 && !respondToInit) return
        val resp: ByteArray = when {
            m == 0x81 -> Frames.bytes(0xC1, 0xEF, 0x8F)
            m == 0x01 -> {
                val pid = req[1].toInt() and 0xFF
                if (pid % 0x20 == 0) {
                    val base = pid
                    var mask = 0L
                    for (p in supported) if (p in base + 1..base + 32) mask = mask or (1L shl (32 - (p - base)))
                    if (supported.any { it > base + 32 }) mask = mask or 1L
                    Frames.bytes(0x41, pid, (mask shr 24 and 255).toInt(), (mask shr 16 and 255).toInt(), (mask shr 8 and 255).toInt(), (mask and 255).toInt())
                } else if (pid !in supported) Frames.bytes(0x7F, 0x01, 0x12)
                else when (pid) {
                    0x0C -> Frames.bytes(0x41, pid, 0x1A, 0xF8)   // 1726 rpm
                    0x05 -> Frames.bytes(0x41, pid, 0x7B)          // 83 °C
                    0x10 -> Frames.bytes(0x41, pid, 0x03, 0xE8)    // 10 g/s
                    else -> Frames.bytes(0x41, pid, 0x50)
                }
            }
            m == 0x03 || m == 0x07 -> byteArrayOf((m + 0x40).toByte()) + dtcs.flatMap { listOf((it shr 8).toByte(), it.toByte()) }.toByteArray()
            m == 0x04 -> { cleared = true; Frames.bytes(0x44) }
            m == 0x09 -> Frames.bytes(0x49, 0x02, 0x01) + "VF7GJRHYB12345678".toByteArray()
            else -> Frames.bytes(0x7F, m, 0x11)
        }
        if (pendingLeft == 0 && pendingCount > 0 && m != 0x81) { pendingLeft = pendingCount }
        while (pendingLeft > 0) { pendingLeft--; enqueue(Frames.bytes(0x7F, m, 0x78)) }
        enqueue(resp)
    }

    private fun enqueue(data: ByteArray) {
        val f = if (mode == ProtocolType.ISO9141) {
            val h = byteArrayOf(0x48, 0x6B, 0x11) + data; h + Frames.checksum(h).toByte()
        } else {
            val h = byteArrayOf((0x80 or data.size).toByte(), 0xF1.toByte(), 0x11) + data; h + Frames.checksum(h).toByte()
        }
        if (corruptChecksum) f[f.size - 1] = (f.last() + 1).toByte()
        for (b in f) rx += b.toInt() and 0xFF
    }
}
