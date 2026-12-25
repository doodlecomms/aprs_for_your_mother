package com.michael.aprs.core

import org.junit.Assert.*
import org.junit.Test

class TextTest {
    @Test fun splitCountsBytesAndKeepsThePrefix() {
        assertEquals(listOf("hi"), TextParts.split("hi"))
        assertEquals(1, TextParts.split("x".repeat(67))!!.size)
        assertEquals(1, TextParts.split("x".repeat(55), "@5551234567 ")!!.size)
        for (t in listOf("héllo wörld ".repeat(12), "😀".repeat(60), "x".repeat(200))) for (p in listOf("", "@5551234567 ")) {
            val parts = TextParts.split(t, p)!!
            assertTrue(parts.size > 1)
            assertTrue(parts.all { TextParts.bytes(it) <= 67 && it.startsWith(p) })
            val joined = parts.joinToString("") { TextParts.part(it.removePrefix(p))!!.text }
            assertEquals(t.replace(" ", ""), joined.replace(" ", ""))
        }
        assertNull(TextParts.split("x".repeat(2000)))
    }

    @Test fun countersFromBothStyles() {
        assertEquals(TextParts.Part("hello", 1, 3), TextParts.part("hello (1/3)"))
        assertEquals(TextParts.Part("hello", 2, 3), TextParts.part("(2/3) hello"))
        assertNull(TextParts.part("score was (5/3)")); assertNull(TextParts.part("plain"))
    }

    @Test fun reservedCharacters() = assertEquals("a (b) / -", TextParts.clean("a {b} |\n~"))

    @Test fun utf8OverTheAir() {
        val f = Ax25Frame.decode(Outgoing.message("N0AAA", "N0BBB", "café 😀", "3", true).encode())!!
        assertEquals("café 😀", (Provenance.read(f).data as AprsData.Message).text)
        assertNotNull(f.raw)
    }

    @Test fun phoneNumbers() {
        assertEquals("@5551234567", SmsGateway.peer("(555) 123-4567"))
        assertEquals("@5551234567", SmsGateway.peer("+1 555 123 4567"))
        assertEquals("@447700900123", SmsGateway.peer("+44 7700 900123"))
        assertEquals("@61491570156", SmsGateway.peer("+61 491 570 156"))
        for (bad in listOf("123", "N0AAA", "0551234567", "")) assertNull(SmsGateway.peer(bad))
        assertEquals("(555) 123-4567", SmsGateway.show("@5551234567"))
        assertNull(SmsGateway.parseReply("You are not opted in"))
        assertTrue(SmsGateway.invite("N0AAA").contains("https://aprs.wiki"))
    }

    @Test fun callSigns() {
        for (ok in listOf("N0AAA", "n0aaa-7", "VK2ABC-15", "2E0ABC")) assertTrue(ok, Aprs.isValidCall(ok))
        for (bad in listOf("SMS", "N0AAA-16", "N0AAA-0", "12345", "TOOLONG1", "")) assertFalse(bad, Aprs.isValidCall(bad))
    }

    @Test fun origin() {
        fun r(l: String) = Provenance.read(Ax25Frame.fromTnc2(l)!!).route
        assertEquals(Route.RF, r("N0BBB>APRS,N0DIG*,WIDE2-1::N0AAA    :x"))
        assertEquals(Route.INTERNET, r("N0BBB>APRS,TCPIP*,qAC,T2X::N0AAA    :x"))
        assertEquals(Route.INTERNET, r("N0GAT>APRS:}N0BBB>APRS,TCPXX,N0GAT*::N0AAA    :x"))
        assertEquals(Route.UNKNOWN, r("N0GAT>APRS:}garbage"))
    }

    @Test fun relayKeepsNogateAndSendsOnce() {
        val d = DigiRelay()
        val f = Outgoing.message("N0BBB", "N0CCC", "hi", "1", true)
        val out = d.offer(f, "N0AAA-7", Digipeater.Mode.FILL_IN, 0)!!
        assertEquals(listOf("N0AAA-7*", "WIDE1*", "WIDE2-1", "NOGATE"), out.path)
        assertNull(d.offer(f, "N0AAA-7", Digipeater.Mode.FILL_IN, 10_000))
        assertNotNull(d.offer(f, "N0AAA-7", Digipeater.Mode.FILL_IN, 30_000))
        assertNull("fill-in leaves WIDE2 to others", DigiRelay().offer(out, "N0DDD", Digipeater.Mode.FILL_IN, 0))
        val wide = DigiRelay().offer(out, "N0DDD", Digipeater.Mode.WIDE, 0)!!
        assertEquals(listOf("N0AAA-7*", "WIDE1*", "N0DDD*", "WIDE2*", "NOGATE"), wide.path)
        assertNull("nothing after that", DigiRelay().offer(wide, "N0EEE", Digipeater.Mode.WIDE, 0))
        assertNull(DigiRelay().offer(f, "N0AAA-7", Digipeater.Mode.OFF, 0))
        assertNull("no request, no repeat", DigiRelay().offer(Outgoing.message("N0BBB", "N0CCC", "hi", "1", false), "N0AAA-7", Digipeater.Mode.WIDE, 0))
    }

    @Test fun tuning() {
        val c = BenshiTune.channel(29, 144_390_000, "APRS", null)
        assertTrue(BenshiTune.isPlain(c, 144_390_000)); assertFalse(BenshiTune.isPlain(c, 145_000_000))
        val p = RadioChannel.parse(c)!!
        assertEquals(29, p.id); assertEquals("APRS", p.name); assertTrue(p.wide); assertFalse(p.highPower)
        val high = c.copyOf().also { it[13] = (it[13].toInt() or 0x40).toByte(); it[10] = 5 }
        assertFalse("has a tone", BenshiTune.isPlain(high, 144_390_000))
        assertTrue(RadioChannel.parse(BenshiTune.channel(29, 145_570_000, "S", high))!!.highPower)
        val s = RadioSettings.parse(BenshiTune.onChannel(ByteArray(26) { 0x55 }, 0x9C))!!
        assertEquals(0x9C, s.channelA); assertEquals(0x55, s.channelB); assertEquals(5, s.squelch)
    }
}
