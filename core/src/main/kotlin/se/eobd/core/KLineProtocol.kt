package se.eobd.core

enum class ProtocolType { AUTO, KWP_FAST, KWP_SLOW, ISO9141 }

class ObdException(msg: String) : Exception(msg)

/** Svar från ECU: data efter header (första byten = svarsmode eller 0x7F). */
class KLineProtocol(private val t: Transport, val log: RawLog = RawLog()) {
    var active: ProtocolType? = null; private set
    var keyBytes: Pair<Int, Int>? = null; private set
    var lowPulseVia360Baud = false
    private val frameType get() = if (active == ProtocolType.ISO9141) ProtocolType.ISO9141 else ProtocolType.KWP_FAST

    companion object {
        const val BAUD = 10400
        const val P1_MAX = 20L     // ms mellan ECU-bytes
        const val P2_MAX = 50L     // normal svarstid (tills första byte)
        const val P3_MIN = 55L     // mellan svar och nästa förfrågan
        const val P4_MIN = 5L      // mellan tester-bytes
        const val W1_MAX = 300
        const val W2_MAX = 20
        const val W4_MS = 40L
        const val NEGATIVE_PENDING_TIMEOUT = 5000L
    }

    fun connect(type: ProtocolType): ProtocolType {
        val order = if (type == ProtocolType.AUTO)
            listOf(ProtocolType.KWP_FAST, ProtocolType.KWP_SLOW, ProtocolType.ISO9141) else listOf(type)
        var last = "okänt fel"
        for (p in order) {
            try {
                when (p) {
                    ProtocolType.KWP_FAST -> fastInit()
                    ProtocolType.KWP_SLOW, ProtocolType.ISO9141 -> slowInit(p)
                    else -> {}
                }
                return active!!
            } catch (e: ObdException) { active = null; last = "${p}: ${e.message}"; log.add(Direction.INFO, "Init misslyckades: $last") }
        }
        throw ObdException(last)
    }

    fun fastInit() {
        log.add(Direction.INFO, "Fast init")
        t.setBaudRate(BAUD); t.purge()
        t.delay(300) // bussen idle (W5/Tidle)
        if (lowPulseVia360Baud) {
            t.setBaudRate(360); t.write(byteArrayOf(0x00)); t.delay(25) // ~25 ms låg
            t.setBaudRate(BAUD)
            t.readByte(30); t.purge()
        } else {
            t.setBreak(true); t.delay(25); t.setBreak(false); t.delay(25)
        }
        active = ProtocolType.KWP_FAST
        try {
            val resp = request(Frames.startComm, raw = true)
            if (resp.isEmpty() || (resp[0].toInt() and 0xFF) != 0xC1) throw ObdException("Oväntat StartCommunication-svar")
            if (resp.size >= 3) keyBytes = (resp[1].toInt() and 0xFF) to (resp[2].toInt() and 0xFF)
        } catch (e: ObdException) { active = null; throw e }
    }

    /** 5-baud-init mot 0x33. kb2 avgör om ISO 9141-2 (0x08) eller KWP (0x8F m.fl.). */
    fun slowInit(type: ProtocolType) {
        log.add(Direction.INFO, "Slow init 5 baud")
        t.setBaudRate(BAUD); t.purge(); t.delay(300)
        val addr = Frames.ECU_ADDR
        val bits = listOf(0) + (0..7).map { (addr shr it) and 1 } + listOf(1)
        for (bit in bits) { t.setBreak(bit == 0); t.delay(200) }
        t.setBreak(false)
        val sync = t.readByte(W1_MAX + 100)
        if (sync != 0x55) throw ObdException("Ingen 0x55 synkbyte (fick $sync)")
        val kb1 = t.readByte(W2_MAX + 30); val kb2 = t.readByte(W2_MAX + 30)
        if (kb1 < 0 || kb2 < 0) throw ObdException("Keybytes saknas")
        log.add(Direction.RX, byteArrayOf(0x55, kb1.toByte(), kb2.toByte()))
        keyBytes = kb1 to kb2
        val isIso = kb2 == 0x08
        if ((type == ProtocolType.ISO9141) != isIso) log.add(Direction.INFO, "Keybytes %02X %02X avgör protokoll (valt: $type)".format(kb1, kb2))
        t.delay(W4_MS)
        val inv = (kb2.inv() and 0xFF)
        t.write(byteArrayOf(inv.toByte())); log.add(Direction.TX, byteArrayOf(inv.toByte()))
        t.readByte(20) // eko
        val ack = t.readByte(W4_MS.toInt() + 100)
        if (ack != (addr.inv() and 0xFF)) throw ObdException("Ingen ~adress-bekräftelse (fick $ack)")
        log.add(Direction.RX, byteArrayOf(ack.toByte()))
        // kb2 0x08 = ISO 9141-2 (68 6A F1-ramar); annars KWP slow init med KWP-ramar.
        active = if (isIso) ProtocolType.ISO9141 else ProtocolType.KWP_SLOW
        t.delay(P3_MIN)
    }

    /** Skickar en OBD-förfrågan (mode + parametrar) och returnerar svarsdata (börjar med svarsmode). */
    fun requestObd(data: ByteArray): ByteArray {
        val frame = if (frameType == ProtocolType.ISO9141) Frames.iso9141(data) else Frames.kwp(data)
        return request(frame, raw = false)
    }

    private fun request(frame: ByteArray, raw: Boolean): ByteArray {
        t.purge()
        // Skicka byte för byte med P4 och läs/filtrera eko
        for (b in frame) {
            t.write(byteArrayOf(b)); log.add(Direction.TX, byteArrayOf(b))
            val echo = t.readByte(50)
            if (echo != (b.toInt() and 0xFF)) throw ObdException("Eko saknas eller fel (skickade %02X, fick %d)".format(b, echo))
            t.delay(P4_MIN)
        }
        var deadline = P2_MAX + 250
        while (true) {
            val resp = readFrame(deadline)
            val data = if (raw || frameType != ProtocolType.ISO9141) Frames.kwpData(resp) else Frames.iso9141Data(resp)
            if (data == null) throw ObdException("Ogiltig checksumma eller ram: ${resp.toHex()}")
            if (data.size >= 3 && (data[0].toInt() and 0xFF) == 0x7F) {
                val nrc = data[2].toInt() and 0xFF
                if (nrc == 0x78) { deadline = NEGATIVE_PENDING_TIMEOUT; log.add(Direction.INFO, "78: vänta"); continue }
                throw ObdException("Negativt svar 7F %02X %02X".format(data[1], nrc))
            }
            return data
        }
    }

    private fun readFrame(firstTimeout: Long): ByteArray {
        val out = mutableListOf<Byte>()
        val first = t.readByte(firstTimeout.toInt())
        if (first < 0) throw ObdException("Timeout: inget svar")
        out += first.toByte()
        var expected = -1
        while (expected < 0 || out.size < expected) {
            val b = t.readByte(P1_MAX.toInt() + 30)
            if (b < 0) break
            out += b.toByte()
            if (expected < 0 && out.size >= 2 && frameType == ProtocolType.KWP_FAST) {
                val fmt = out[0].toInt() and 0xFF
                val len = fmt and 0x3F
                val hdr = if (fmt and 0xC0 != 0) 3 else 1
                if (len != 0) expected = hdr + len + 1
            }
        }
        val arr = out.toByteArray(); log.add(Direction.RX, arr)
        return arr
    }

    /** TesterPresent (KWP: 3E; OBD-läge utan data stöds ej generellt, så skicka 01 00). */
    fun keepAlive() { requestObd(byteArrayOf(0x01, 0x00)) }

    fun readSupportedPids(): List<Int> {
        val all = mutableListOf<Int>()
        var base = 0
        while (true) {
            val r = requestObd(byteArrayOf(0x01, base.toByte()))
            if (r.size < 6 || r[0].toInt() != 0x41) throw ObdException("Ogiltigt PID-svar ${r.toHex()}")
            val sup = Obd.parseSupported(base, r.copyOfRange(2, 6))
            all += sup
            if (!sup.contains(base + 0x20)) break
            base += 0x20
        }
        return all
    }

    fun readPid(info: PidInfo): Double {
        val r = requestObd(byteArrayOf(0x01, info.pid.toByte()))
        if (r.size < 2 + Obd.pidLength(info.pid) || r[0].toInt() != 0x41) throw ObdException("Ogiltigt svar ${r.toHex()}")
        return info.decode(r.copyOfRange(2, r.size))
    }

    fun readDtcs(mode: Int): List<String> {
        require(mode == 0x03 || mode == 0x07)
        val r = requestObd(byteArrayOf(mode.toByte()))
        if (r.isEmpty() || (r[0].toInt() and 0xFF) != mode + 0x40) throw ObdException("Ogiltigt felkodssvar ${r.toHex()}")
        // KWP/9141: [resp, antal?, dtc...] — vi bortser från ev. antal-byte om längden är udda
        val payload = r.copyOfRange(1, r.size)
        return Obd.decodeDtcs(if (payload.size % 2 == 1) payload.copyOfRange(1, payload.size) else payload)
    }

    /** Anropa bara efter att användaren bekräftat. */
    fun clearDtcs() {
        val r = requestObd(byteArrayOf(0x04))
        if (r.isEmpty() || r[0].toInt() != 0x44) throw ObdException("Radering misslyckades ${r.toHex()}")
    }

    fun readVin(): String? = try {
        val r = requestObd(byteArrayOf(0x09, 0x02))
        String(r.copyOfRange(3.coerceAtMost(r.size), r.size).filter { it in 0x20..0x7E }.toByteArray(), Charsets.US_ASCII)
    } catch (e: ObdException) { null }
}
