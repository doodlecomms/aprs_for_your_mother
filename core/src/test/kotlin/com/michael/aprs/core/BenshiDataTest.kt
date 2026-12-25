package com.michael.aprs.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Builds bodies bit by bit from benlink's layouts, then checks our parsers read them back. */
class BenshiDataTest {
    private class W(size: Int) {
        val b = ByteArray(size); var off = 0
        fun put(width: Int, v: Long) { Bits.set(b, off, width, v); off += width }
        fun bytes(s: String, n: Int) { val x = s.toByteArray().copyOf(n); for (c in x) put(8, (c.toInt() and 0xFF).toLong()) }
    }

    @Test fun bitsRoundTrip() {
        val b = ByteArray(4)
        Bits.set(b, 3, 13, 0x1ABC); assertEquals(0x1ABCL, Bits.get(b, 3, 13))
        assertEquals(-1L, Bits.signed(0xFFFFFF, 24))
    }

    @Test fun devInfo() {
        val w = W(10)
        w.put(8, 1); w.put(16, 0x1234); w.put(8, 2); w.put(16, 137)
        w.put(6, 0); w.put(6, 3); w.put(1, 0); w.put(1, 0); w.put(1, 1); w.put(1, 0)   // flags, regions=3, vfo
        w.put(8, 256 - 1); w.put(4, 2); w.put(1, 0); w.put(1, 1); w.put(2, 0)
        val d = DevInfo.parse(w.b)!!
        assertEquals(0x1234, d.productId); assertEquals(137, d.softVer); assertEquals(255, d.channelCount)
        assertEquals(3, d.regionCount); assertTrue(d.supportsSmartBeacon); assertFalse(d.supportsDmr)
    }

    @Test fun settingsFieldsAndDataChannelWrite() {
        val w = W(22)
        w.put(4, 5); w.put(4, 6)                 // channel a/b lower
        w.put(1, 0); w.put(1, 0); w.put(2, 0); w.put(4, 3)   // scan, aghfp, double, squelch 3
        w.put(4, 0); w.put(3, 0); w.put(4, 0); w.put(5, 0); w.put(2, 0); w.put(3, 0); w.put(3, 0); w.put(3, 0)
        w.put(5, 20)                             // auto_share_loc_ch lower 5 bits (raw 20 -> channel 19)
        w.put(2, 0); w.put(4, 0); w.put(6, 0); w.put(4, 0); w.put(5, 0)
        w.put(1, 0); w.put(1, 1); w.put(1, 0)    // kiss_upload, kiss_en, imperial
        w.put(4, 1); w.put(4, 0)                 // channel a upper -> a = 0x15 = 21
        w.put(2, 0); w.put(4, 0); w.put(2, 0); w.put(2, 0); w.put(3, 0)
        w.put(3, 0)                              // auto_share_loc_ch upper
        w.put(8, 30); w.put(8, 5)                // kiss tx delay / tail
        assertEquals(96 + 16, w.off)
        val s = RadioSettings.parse(w.b)!!
        assertEquals(21, s.channelA); assertEquals(6, s.channelB); assertEquals(3, s.squelch)
        assertTrue(s.kissEnabled); assertEquals(30, s.kissTxDelay); assertEquals(5, s.kissTxTail)
        assertEquals(0, s.micGain); assertFalse(s.noiseSuppression)
        assertEquals(19, s.dataChannel)
        val s2 = s.withDataChannel(40)
        assertEquals(40, s2.dataChannel)
        assertNull(s.withDataChannel(null).dataChannel)
        // Nothing else changed.
        assertEquals(s.squelch, s2.squelch); assertEquals(s.kissTxDelay, s2.kissTxDelay); assertEquals(s.channelA, s2.channelA)
        val diff = (0 until 176).count { Bits.get(s.raw, it, 1) != Bits.get(s2.raw, it, 1) }
        assertTrue(diff in 1..8)
    }

    @Test fun channel() {
        val w = W(25)
        w.put(8, 7); w.put(2, 0); w.put(30, 144_390_000); w.put(2, 0); w.put(30, 144_390_000)
        w.put(16, 0); w.put(16, 0)
        w.put(1, 0); w.put(1, 1); w.put(1, 0); w.put(1, 1)  // scan, max power, talkaround, wide
        w.put(3, 0); w.put(1, 1)                            // pre_de_emph, sign, med power, tx_disable
        w.put(4, 0); w.put(4, 0)
        w.bytes("APRS", 10)
        val c = RadioChannel.parse(w.b)!!
        assertEquals(7, c.id); assertEquals(144_390_000L, c.rxHz); assertTrue(c.isAprs); assertTrue(c.txDisabled)
        assertEquals("APRS", c.name); assertTrue(c.wide); assertTrue(c.highPower)
        assertEquals("high", c.powerLabel)
    }

    @Test fun statusAndPosition() {
        val w = W(4)
        w.put(1, 1); w.put(1, 0); w.put(1, 1); w.put(1, 1); w.put(2, 0); w.put(1, 0); w.put(1, 0)
        w.put(4, 3); w.put(1, 1); w.put(3, 0)
        w.put(4, 15); w.put(6, 0); w.put(4, 2); w.put(2, 0)
        val st = RadioStatus.parse(w.b)!!
        assertTrue(st.powerOn); assertTrue(st.squelchOpen); assertTrue(st.gpsLocked); assertEquals(0x23, st.channel); assertEquals(100, st.rssi)

        val p = W(18)
        p.put(24, Math.round(30.5705 * 30000)); p.put(24, (Math.round(-88.1302 * 30000) + (1L shl 24)))
        p.put(16, 25); p.put(16, 0xFFFF); p.put(16, 90); p.put(32, 1_764_500_000); p.put(16, 4)
        val pos = RadioPosition.parse(p.b)!!
        assertEquals(30.5705, pos.lat, 1e-4); assertEquals(-88.1302, pos.lon, 1e-4)
        assertEquals(25, pos.altitudeM); assertNull(pos.speedKmh); assertEquals(90, pos.heading); assertEquals(4, pos.accuracyM)
    }

    @Test fun bss() {
        val w = W(50)
        w.put(8, 0); w.put(3, 0); w.put(1, 1); w.put(1, 0); w.put(1, 1)   // share location, packet format APRS
        w.put(2, 0); w.put(4, 7); w.put(4, 0); w.put(8, 6)                // ssid 7, interval 60 s
        w.put(32, 0); w.bytes("", 12); w.bytes("", 18); w.bytes("/[", 2); w.bytes("N4MAH", 6)
        val b = BssInfo.parse(w.b)!!
        assertTrue(b.aprsFormat); assertEquals("N4MAH", b.callsign); assertEquals(7, b.ssid); assertTrue(b.shareLocation); assertEquals(60, b.intervalS)
    }
}
