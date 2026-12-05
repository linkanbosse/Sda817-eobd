package se.eobd.core

data class PidInfo(val pid: Int, val name: String, val unit: String, val decode: (ByteArray) -> Double)

object Obd {
    private fun a(d: ByteArray) = d[0].toInt() and 0xFF
    private fun b(d: ByteArray) = d[1].toInt() and 0xFF

    val livePids: Map<Int, PidInfo> = listOf(
        PidInfo(0x04, "Motorlast", "%") { a(it) * 100.0 / 255 },
        PidInfo(0x05, "Kylvätsketemp", "°C") { a(it) - 40.0 },
        PidInfo(0x0B, "Insugstryck", "kPa") { a(it).toDouble() },
        PidInfo(0x0C, "Varvtal", "rpm") { (a(it) * 256 + b(it)) / 4.0 },
        PidInfo(0x0D, "Hastighet", "km/h") { a(it).toDouble() },
        PidInfo(0x0F, "Insugstemp", "°C") { a(it) - 40.0 },
        PidInfo(0x10, "Luftflöde (MAF)", "g/s") { (a(it) * 256 + b(it)) / 100.0 },
    ).associateBy { it.pid }

    /** Antal databyte för PID:ar vi avkodar. */
    fun pidLength(pid: Int): Int = when (pid) { 0x0C, 0x10 -> 2; else -> 1 }

    /** Tolkar 4 bitmaskbyte för PID-stöd, base = 0x00, 0x20, ... */
    fun parseSupported(base: Int, mask: ByteArray): List<Int> {
        val out = mutableListOf<Int>()
        for (i in 0 until 32) {
            val byte = mask[i / 8].toInt() and 0xFF
            if (byte and (0x80 shr (i % 8)) != 0) out += base + i + 1
        }
        return out
    }

    /** Avkodar 2 byte till felkod, t.ex. 0x0133 -> P0133. */
    fun decodeDtc(hi: Int, lo: Int): String {
        val letter = "PCBU"[(hi shr 6) and 3]
        val d1 = (hi shr 4) and 3
        return "%c%d%X%02X".format(letter, d1, hi and 0x0F, lo)
    }

    /** Avkodar svar på läge 03/07 (data efter svarsbyten) till felkoder; 0000 är utfyllnad. */
    fun decodeDtcs(payload: ByteArray): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i + 1 < payload.size) {
            val hi = payload[i].toInt() and 0xFF; val lo = payload[i + 1].toInt() and 0xFF
            if (hi != 0 || lo != 0) out += decodeDtc(hi, lo)
            i += 2
        }
        return out
    }
}
