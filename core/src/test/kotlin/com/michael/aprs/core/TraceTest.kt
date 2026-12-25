package com.michael.aprs.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TraceTest {
    private fun heard(line: String) = Provenance.read(Ax25Frame.decode(Ax25Frame.fromTnc2(line)!!.encode())!!)
    private fun digis(line: String) = Trace.repeaters(Ax25Frame.fromTnc2(line)!!)

    @Test fun `names each repeater once, in order`() {
        assertEquals(emptyList<String>(), digis("N0AAA-15>APZTXT,WIDE1-1,WIDE2-1,NOGATE:x"))
        assertEquals(listOf("N0DIG"), digis("N0AAA-15>APZTXT,N0DIG*,WIDE2-1,NOGATE:x"))
        assertEquals(listOf("N0DIG"), digis("N0AAA-15>APZTXT,N0DIG*,WIDE1*,WIDE2-1:x"))
        assertEquals(listOf("N0DIG", "N0HIL-2"), digis("N0AAA-15>APZTXT,N0DIG*,WIDE1*,N0HIL-2*,WIDE2*,NOGATE:x"))
        // The text form may star only the last one used.
        assertEquals(listOf("N0DIG", "N0HIL-2"), digis("N0AAA-15>APZTXT,N0DIG,N0HIL-2*,WIDE2-1:x"))
    }

    @Test fun `a repeater that leaves no call is still counted`() {
        assertEquals(listOf(Trace.UNNAMED), digis("N0AAA>APZTXT,WIDE1*,WIDE2-1:x"))
        assertEquals(listOf(Trace.UNNAMED, "N0HIL"), digis("N0AAA>APZTXT,WIDE1*,N0HIL*,WIDE2*:x"))
    }

    @Test fun `radio routes`() {
        assertEquals("You → N0DIG", Trace.ours(heard("N0ME-15>APZTXT,N0DIG*,WIDE2-1::SMS      :@5550001111 Hi{1")))
        assertEquals("N0AAA-15 → You", Trace.toUs(heard("N0AAA-15>APZTXT,WIDE1-1,WIDE2-1,NOGATE::N0ME-15  :ack1")))
        assertEquals("N0AAA-15 → N0DIG → N0HIL → You", Trace.toUs(heard("N0AAA-15>APZTXT,N0DIG*,N0HIL*,WIDE2*,NOGATE::N0ME-15  :ack1")))
    }

    @Test fun `the internet is always named`() {
        assertEquals("SMS gateway → internet → N0GAT → N0DIG → You", Trace.toUs(heard("N0GAT>APRS,N0DIG*,WIDE1*:}SMS>APRS,TCPIP,N0GAT*::N0ME-15  :ack1")))
        assertEquals("N0BBB → internet → You", Trace.toUs(heard("N0BBB>APRS,TCPIP*::N0ME-15  :ack1")))
        // Relayed by a gateway that doesn't say how it got it.
        assertEquals("N0BBB → not known → N0GAT → You", Trace.toUs(heard("N0GAT>APRS,WIDE1-1:}N0BBB>APRS,N0GAT*::N0ME-15  :ack1")))
    }

    @Test fun `a third repeat only when asked for`() {
        assertEquals(listOf("WIDE1-1", "WIDE2-1", "NOGATE"), Outgoing.path("N0AAA", true))
        assertEquals(listOf("WIDE1-1", "WIDE2-2", "NOGATE"), Outgoing.path("N0AAA", true, far = true))
        assertEquals(listOf("WIDE1-1", "WIDE2-2"), Outgoing.path("SMS", true, far = true))
        assertEquals(listOf("NOGATE"), Outgoing.path("N0AAA", false, far = true))
    }
}
