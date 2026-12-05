package se.eobd.core

import kotlin.test.*

class ProtocolTest {
    @Test fun checksumAndFrames() {
        assertContentEquals(Frames.bytes(0xC1, 0x33, 0xF1, 0x81, 0x66), Frames.startComm)
        assertEquals(0x66, Frames.checksum(Frames.startComm, 4))
        assertContentEquals(Frames.bytes(0xC2, 0x33, 0xF1, 0x01, 0x0C, 0xF3), Frames.kwp(Frames.bytes(0x01, 0x0C)))
        assertContentEquals(Frames.bytes(0x68, 0x6A, 0xF1, 0x01, 0x00, 0xC4), Frames.iso9141(Frames.bytes(0x01, 0x00)))
    }

    @Test fun dtcDecoding() {
        assertEquals("P0133", Obd.decodeDtc(0x01, 0x33))
        assertEquals("C0405", Obd.decodeDtc(0x44, 0x05))
        assertEquals("U1234", Obd.decodeDtc(0xD2, 0x34))
        assertEquals("B0001", Obd.decodeDtc(0x80, 0x01))
        assertEquals(listOf("P0133", "P0405"), Obd.decodeDtcs(Frames.bytes(0x01, 0x33, 0x04, 0x05, 0, 0)))
    }

    @Test fun pidSupportParsing() {
        assertEquals(listOf(1, 3, 32), Obd.parseSupported(0, Frames.bytes(0xA0, 0, 0, 0x01)))
    }

    @Test fun pidDecoding() {
        assertEquals(1726.0, Obd.livePids[0x0C]!!.decode(Frames.bytes(0x1A, 0xF8)))
        assertEquals(83.0, Obd.livePids[0x05]!!.decode(Frames.bytes(0x7B)))
    }

    private fun proto(t: Transport) = KLineProtocol(t)

    @Test fun fastInitAndReadPids() {
        val p = proto(FakeTransport())
        assertEquals(ProtocolType.KWP_FAST, p.connect(ProtocolType.AUTO))
        assertEquals(0xEF to 0x8F, p.keyBytes)
        assertEquals(listOf(0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x10), p.readSupportedPids())
        assertEquals(1726.0, p.readPid(Obd.livePids[0x0C]!!))
    }

    @Test fun fastInitVia360Baud() {
        val p = proto(FakeTransport()); p.lowPulseVia360Baud = true
        assertEquals(ProtocolType.KWP_FAST, p.connect(ProtocolType.KWP_FAST))
    }

    @Test fun slowInitKwp() {
        val p = proto(FakeTransport(ProtocolType.KWP_SLOW))
        assertEquals(ProtocolType.KWP_SLOW, p.connect(ProtocolType.AUTO))
        assertEquals(listOf("P0133", "P0405"), p.readDtcs(0x03))
    }

    @Test fun slowInitIso9141() {
        val p = proto(FakeTransport(ProtocolType.ISO9141))
        assertEquals(ProtocolType.ISO9141, p.connect(ProtocolType.AUTO))
        assertEquals(1726.0, p.readPid(Obd.livePids[0x0C]!!))
        assertEquals("VF7GJRHYB12345678", p.readVin())
    }

    @Test fun badChecksumRejected() {
        val t = FakeTransport(); val p = proto(t); p.connect(ProtocolType.KWP_FAST)
        t.corruptChecksum = true
        assertFailsWith<ObdException> { p.readPid(Obd.livePids[0x0C]!!) }
    }

    @Test fun negativeResponseAndPending() {
        val t = FakeTransport(); val p = proto(t); p.connect(ProtocolType.KWP_FAST)
        val e = assertFailsWith<ObdException> { p.readPid(Obd.livePids[0x0B]!!) }
        assertTrue(e.message!!.contains("7F"))
        t.pendingCount = 2
        assertEquals(1726.0, p.readPid(Obd.livePids[0x0C]!!))
    }

    @Test fun clearDtcs() {
        val t = FakeTransport(); val p = proto(t); p.connect(ProtocolType.KWP_FAST)
        p.clearDtcs(); assertTrue(t.cleared)
    }

    @Test fun noEcuGivesError() {
        val p = proto(FakeTransport(respondToInit = false))
        assertFailsWith<ObdException> { p.connect(ProtocolType.AUTO) }
    }
}
