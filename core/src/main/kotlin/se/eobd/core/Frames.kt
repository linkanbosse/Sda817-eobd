package se.eobd.core

object Frames {
    const val TESTER = 0xF1
    const val ECU_ADDR = 0x33

    fun checksum(b: ByteArray, len: Int = b.size): Int {
        var s = 0
        for (i in 0 until len) s += b[i].toInt() and 0xFF
        return s and 0xFF
    }

    fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** KWP2000-ram med adressbytes (fmt = 0xC0|längd, funktionell adressering). */
    fun kwp(data: ByteArray): ByteArray {
        require(data.size in 1..63)
        val f = ByteArray(3 + data.size + 1)
        f[0] = (0xC0 or data.size).toByte(); f[1] = ECU_ADDR.toByte(); f[2] = TESTER.toByte()
        data.copyInto(f, 3)
        f[f.size - 1] = checksum(f, f.size - 1).toByte()
        return f
    }

    /** ISO 9141-2-ram: 68 6A F1 data cks. */
    fun iso9141(data: ByteArray): ByteArray {
        val f = ByteArray(3 + data.size + 1)
        f[0] = 0x68; f[1] = 0x6A; f[2] = TESTER.toByte()
        data.copyInto(f, 3)
        f[f.size - 1] = checksum(f, f.size - 1).toByte()
        return f
    }

    /** StartCommunication: C1 33 F1 81 66. */
    val startComm: ByteArray = bytes(0xC1, 0x33, 0xF1, 0x81, 0x66)

    /** Plockar ut datadelen ur en KWP-ram (efter header, före checksumma), eller null om ogiltig. */
    fun kwpData(f: ByteArray): ByteArray? {
        if (f.size < 5) return null
        if (checksum(f, f.size - 1) != (f.last().toInt() and 0xFF)) return null
        val hdr = if ((f[0].toInt() and 0x80) != 0) 3 else 1
        return f.copyOfRange(hdr, f.size - 1)
    }

    fun iso9141Data(f: ByteArray): ByteArray? {
        if (f.size < 5) return null
        if (checksum(f, f.size - 1) != (f.last().toInt() and 0xFF)) return null
        return f.copyOfRange(3, f.size - 1)
    }
}
