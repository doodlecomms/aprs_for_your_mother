package com.michael.aprs.core

import org.junit.Assert.*
import org.junit.Test

/** The 41 packets of the RF or Internet audit, with the label each should get. */
class ProvenanceTest {
    private val O = "N0BBB-9>APRS"
    private val M = "::N0AAA-15 :Hello{12"
    private val cases = listOf(
        Triple("A1 direct RF", "$O,WIDE1-1,WIDE2-1$M", Route.RF),
        Triple("A2 digipeated RF", "$O,N0DIG*,WIDE1*,WIDE2-1$M", Route.RF),
        Triple("A3 words in text", "$O,WIDE1-1::N0AAA-15 :use TCPIP* or qAC, TCPXX{12", Route.RF),
        Triple("A4 } in text", "$O,WIDE1-1::N0AAA-15 :}N0CCC>APRS,TCPIP*:hi{12", Route.RF),
        Triple("B1 mandated gate format", "N0GAT-10>APRS,WIDE1-1:}$O,TCPIP,N0GAT-10*$M", Route.INTERNET),
        Triple("B2 TCPXX", "N0GAT-10>APRS:}$O,TCPXX,N0GAT-10*$M", Route.INTERNET),
        Triple("B3 no evidence", "N0GAT-10>APRS,WIDE1-1:}$O,N0GAT-10*$M", Route.UNKNOWN),
        Triple("B4 RF hops only", "N0GAT-10>APRS:}$O,N0DIG*,WIDE1*$M", Route.UNKNOWN),
        Triple("C1 inner qAR", "N0GAT-10>APRS:}$O,N0DIG*,WIDE1*,qAR,N0IGT-10$M", Route.INTERNET),
        Triple("C2 inner qAO", "N0GAT-10>APRS:}$O,WIDE1*,qAO,N0IGT-10$M", Route.INTERNET),
        Triple("C3 inner qAr", "N0GAT-10>APRS:}$O,WIDE1*,qAr,N0IGT-10$M", Route.INTERNET),
        Triple("C4 inner qAo", "N0GAT-10>APRS:}$O,WIDE1*,qAo,N0IGT-10$M", Route.INTERNET),
        Triple("C5 inner qAC", "N0GAT-10>APRS:}$O,TCPIP*,qAC,T2TEST$M", Route.INTERNET),
        Triple("C6 inner qAS", "N0GAT-10>APRS:}$O,qAS,N0SRV$M", Route.INTERNET),
        Triple("C7 inner qAU", "N0GAT-10>APRS:}$O,TCPIP*,qAU,T2TEST$M", Route.INTERNET),
        Triple("C8 inner qAX", "N0GAT-10>APRS:}$O,TCPXX*,qAX,T2TEST$M", Route.INTERNET),
        Triple("C9 inner qAI", "N0GAT-10>APRS:}$O,WIDE1*,qAI,N0IGT-10,T2TEST$M", Route.INTERNET),
        Triple("C10 I construct", "N0GAT-10>APRS:}$O,WIDE1*,N0IGT-10,I$M", Route.INTERNET),
        Triple("C11 qAC without TCPIP", "N0GAT-10>APRS:}$O,WIDE1*,qAC,T2TEST$M", Route.INTERNET),
        Triple("C12 unknown qAQ", "N0GAT-10>APRS:}$O,WIDE1*,qAQ,T2TEST$M", Route.INTERNET),
        Triple("D1 outer TCPIP unused", "$O,TCPIP$M", Route.UNKNOWN),
        Triple("D2 outer TCPIP*", "$O,TCPIP*$M", Route.INTERNET),
        Triple("D3 outer qAR", "$O,WIDE1*,qAR,N0IGT-10$M", Route.INTERNET),
        Triple("D4 lookalike TCPIP-1", "$O,TCPIP-1$M", Route.RF),
        Triple("D5 outer TCPIP, inner clean", "N0GAT-10>APRS,TCPIP*:}$O,N0GAT-10*$M", Route.INTERNET),
        Triple("D6 dest TCPIP", "N0BBB-9>TCPIP,WIDE1-1$M", Route.RF),
        Triple("E1 nested, inner TCPIP", "N0AGT>APRS:}N0BGT>APRS,N0AGT*:}$O,TCPIP,N0BGT*$M", Route.INTERNET),
        Triple("E2 nested, middle TCPIP", "N0AGT>APRS:}N0BGT>APRS,TCPIP,N0AGT*:}$O,N0BGT*$M", Route.INTERNET),
        Triple("E3 five deep", "N0AGT>APRS:}N0BGT>APRS:}N0CGT>APRS:}N0DGT>APRS:}$O,TCPIP,N0DGT*$M", Route.UNKNOWN),
        Triple("F1 garbage", "N0GAT-10>APRS:}garbage", Route.UNKNOWN),
        Triple("F2 empty", "N0GAT-10>APRS:}", Route.UNKNOWN),
        Triple("F3 sentence", "N0GAT-10>APRS:}see this > that,TCPIP: ok", Route.UNKNOWN),
        Triple("F4 no source", "N0GAT-10>APRS:}>APRS,TCPIP*$M", Route.UNKNOWN),
        Triple("F5 junk source, message", "N0GAT-10>APRS:}hi there>APRS$M", Route.UNKNOWN),
        Triple("F6 cut off in header", "N0GAT-10>APRS:}N0BBB-9>APRS,TCPIP,N0GA", Route.UNKNOWN),
        Triple("F7 empty hops", "N0GAT-10>APRS:}$O,,,TCPIP*,$M", Route.UNKNOWN),
        Triple("F8 no dest", "N0GAT-10>APRS:}N0BBB-9>,TCPIP*$M", Route.UNKNOWN),
        Triple("F9 marker as source", "N0GAT-10>APRS:}TCPIP>APRS$M", Route.UNKNOWN),
        Triple("F10 leading space", "N0GAT-10>APRS:} $O,TCPIP,N0GAT-10*$M", Route.UNKNOWN),
        Triple("F11 huge", "N0GAT-10>APRS:}" + "}".repeat(400), Route.UNKNOWN),
        Triple("G1 SMS straight RF", "SMS>APRS$M", Route.RF),
    )
    private fun read(l: String) = Provenance.read(Ax25Frame.fromTnc2(l)!!)

    @Test fun labels() { for ((name, line, route) in cases) assertEquals(name, route, read(line).route) }

    @Test fun impossibleSendersOpenNoChatAndGetNoAck() {
        for (from in listOf("hi there", " N0BBB-9", "N0BBB-9 ", "N0BBB_9", "N0BBB-", "-", "N0BBBBBBBB", "N\u00d8BBB", "N0BBB*")) {
            for (gate in listOf("N0GAT-10>APRS:}", "N0GAT-10>APRS:}N0GTB>APRS,TCPIP,N0GAT-10*:}")) {
                val s = MemStore()
                val r = Messenger(s, { "N0AAA-15" }, { 0 }).receive(read("$gate$from>APRS,TCPIP$M"), 0)
                assertNull(from, r.ack); assertNull(from, r.fresh); assertTrue(from, s.all.isEmpty())
            }
        }
    }

    @Test fun realSendersStillGetThrough() {
        // The last three have damaged headers but a real sender, so the text still counts.
        for (l in listOf("N0BBB-9>APRS,TCPIP,N0GAT-10*", "n0bbb>APRS", "SMS>APRS,TCPIP*", "N0BBB-D>APRS", "N0BBB-15>APRS,WIDE1*,N0IGT-10,I",
            "N0BBB-9>APRS,,,TCPIP*,", "N0BBB-9>,TCPIP*", "N0BBB-9>AP RS")) {
            val s = MemStore()
            val r = Messenger(s, { "N0AAA-15" }, { 0 }).receive(read("N0GAT-10>APRS:}$l$M"), 0)
            assertEquals(l, "12", r.ack!!.rawId); assertEquals(l, l.substringBefore('>').uppercase(), r.fresh!!.peer)
        }
    }

    @Test fun randomPacketsNeverCrash() {
        val r = java.util.Random(1)
        val bits = listOf("}", ">", ":", ",", "*", "TCPIP", "qAR", "I", "N0BBB", " ", "{", "-15", "\u0000", "\u00ff")
        repeat(100_000) {
            val s = "}" + buildString { repeat(r.nextInt(14)) { append(bits[r.nextInt(bits.size)]) } }
            Trace.toUs(Provenance.read(Ax25Frame("N0GAT", "APRS", emptyList(), s.toByteArray(Charsets.ISO_8859_1))))
            val b = ByteArray(r.nextInt(120)); r.nextBytes(b)
            Ax25Frame.decode(b)?.let { Trace.toUs(Provenance.read(it)) }
        }
    }
}
