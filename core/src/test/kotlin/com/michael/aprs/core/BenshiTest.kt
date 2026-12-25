package com.michael.aprs.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenshiTest {
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    @Test fun getDevInfoFrame() {
        assertArrayEquals(hex("FF 01 00 00 00 02 00 04"), Benshi.frame(Benshi.GET_DEV_INFO))
        assertArrayEquals(hex("FF 01 00 01 00 02 00 06 01"), Benshi.frame(Benshi.REGISTER_NOTIFICATION, byteArrayOf(1)))
    }

    @Test fun decoderHandlesNoiseSplitsAndReplies() {
        val reply = hex("FF 01 00 02 00 02 80 04 00 2A")
        val d = Benshi.Decoder()
        val first = d.feed(hex("C0 00 11") + reply.copyOfRange(0, 5))
        assertTrue(first.isEmpty())
        val msgs = d.feed(reply.copyOfRange(5, reply.size))
        assertEquals(1, msgs.size)
        assertEquals(Benshi.GET_DEV_INFO, msgs[0].command)
        assertTrue(msgs[0].isReply)
        assertArrayEquals(hex("00 2A"), msgs[0].body)
    }

    @Test fun sendAndReassembleRoundTrip() {
        val ax25 = Ax25Frame.fromTnc2("N0CALL>APZ001,WIDE1-1,WIDE2-1:" + "x".repeat(90))!!.encode()
        val bodies = Benshi.dataFragments(ax25, channel = 0)
        // Header: piece number, 0x40 (channel given), 0x80 on the last; the channel is the last byte.
        assertEquals(listOf(0x40, 0x41, 0xC2), bodies.map { it[0].toInt() and 0xFF })
        assertEquals(0, bodies.last().last().toInt())
        assertEquals(0x80, Benshi.dataFragments(byteArrayOf(1, 2), channel = null).single()[0].toInt() and 0xFF)
        val frames = bodies.map { Benshi.frame(Benshi.HT_SEND_DATA, it) }
        assertEquals(3, frames.size)
        val r = Benshi.Reassembler()
        var out: ByteArray? = null
        val d = Benshi.Decoder()
        for (f in frames) {
            val m = d.feed(f).single()
            assertEquals(Benshi.HT_SEND_DATA, m.command)
            // The radio reports received packets as DATA_RXD events with the same fragment layout.
            out = r.feed(byteArrayOf(Benshi.EVENT_DATA_RXD.toByte()) + m.body)
            if (f !== frames.last()) assertNull(out)
        }
        assertArrayEquals(ax25, out)
    }

    @Test fun reassemblerDropsChannelByte() {
        val r = Benshi.Reassembler()
        val got = r.feed(hex("02 C0 AA BB 05"))
        assertArrayEquals(hex("AA BB"), got)
    }
}
