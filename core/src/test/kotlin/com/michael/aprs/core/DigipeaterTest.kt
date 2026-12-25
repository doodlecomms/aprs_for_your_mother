package com.michael.aprs.core

import com.michael.aprs.core.Digipeater.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DigipeaterTest {
    private fun f(line: String) = Ax25Frame.fromTnc2(line)!!
    private fun relay(line: String, mode: Mode = Mode.WIDE) = Digipeater.relay(f(line), "N0DIG-1", mode)?.toTnc2()

    @Test fun fillInTakesWide1() {
        assertEquals("K1ABC>APRS,N0DIG-1*,WIDE1*,WIDE2-1:>hi", relay("K1ABC>APRS,WIDE1-1,WIDE2-1:>hi", Mode.FILL_IN))
        assertNull(relay("K1ABC>APRS,WIDE2-2:>hi", Mode.FILL_IN))
        // WIDE1-1 already used by someone else: the next hop is WIDE2-1, not for a fill-in.
        assertNull(relay("K1ABC>APRS,K4XYZ*,WIDE1*,WIDE2-1:>hi", Mode.FILL_IN))
    }

    @Test fun wideTakesWide2() {
        assertEquals("K1ABC>APRS,K4XYZ*,WIDE1*,N0DIG-1*,WIDE2*:>hi", relay("K1ABC>APRS,K4XYZ*,WIDE1*,WIDE2-1:>hi"))
        assertEquals("K1ABC>APRS,N0DIG-1*,WIDE2-1:>hi", relay("K1ABC>APRS,WIDE2-2:>hi"))
        assertNull(relay("K1ABC>APRS,WIDE3-3:>hi"))
        assertNull(relay("K1ABC>APRS,WIDE1-3:>hi"))
    }

    @Test fun neverLoopsOrRelaysOwn() {
        assertNull(relay("N0DIG-1>APRS,WIDE1-1:>me"))
        assertNull(relay("K1ABC>APRS,N0DIG-1*,WIDE2-1:>again"))
        assertNull(relay("K1ABC>APRS:>direct, no path"))
        assertNull(relay("K1ABC>APRS,WIDE2*:>used up"))
        assertNull(relay("K1ABC>APRS,WIDE1-1:>hi", Mode.OFF))
        assertNull(relay("K1ABC>APRS,RFONLY,WIDE1-1:>hi"))
    }

    @Test fun byNameAndFullPath() {
        assertEquals("K1ABC>APRS,N0DIG-1*,WIDE2-1:>hi", relay("K1ABC>APRS,N0DIG-1,WIDE2-1:>hi", Mode.FILL_IN))
        // Eight entries already: no room for our call, the hop is still counted down.
        assertEquals("K1ABC>APRS,A*,B*,C*,D*,E*,F*,G*,WIDE2*:>x", relay("K1ABC>APRS,A*,B*,C*,D*,E*,F*,G*,WIDE2-1:>x"))
    }

    @Test fun survivesEncoding() {
        val out = Digipeater.relay(f("K1ABC>APRS,WIDE1-1,WIDE2-1:>hi"), "N0DIG-1", Mode.WIDE)!!
        assertEquals(out.toTnc2().replace("N0DIG-1*,WIDE1*", "N0DIG-1*,WIDE1*"), Ax25Frame.decode(out.encode())!!.toTnc2())
    }
}
