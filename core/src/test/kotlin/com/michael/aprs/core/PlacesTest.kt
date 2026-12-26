package com.michael.aprs.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

class PlacesTest {
    private fun check(info: String, lat: Double, lon: Double, relays: Boolean) {
        val p = StationAt.read(info)!!
        assertEquals(info, lat, p.lat, 0.02); assertEquals(info, lon, p.lon, 0.02); assertEquals(info, relays, p.relays)
    }

    @Test fun `reads where a station is`() {
        check("!4001.51N/10516.51W#fill-in", 40.025, -105.275, true)
        check("=4151.00NI08739.00W&gateway", 41.85, -87.65, true)
        check("@251146z3815.58N/10436.36W-house", 38.260, -104.606, false)
        // Blanked digits.
        check("!4001.  N/10516.  W#", 40.025, -105.275, true)
        // The compressed example from the APRS specification.
        check("=/5L!!<*e7> sTcomment", 49.5, -72.75, false)
        check("Digi text !4001.51N/10516.51W#", 40.025, -105.275, true)
    }

    @Test fun `knows when a position is approximate`() {
        fun approx(s: String) = StationAt.read(s)!!.approximate
        for (s in listOf("!4001.  N/10516.  W#", "!4001.5 N/10516.5 W#", "!40  .  N/105  .  W#", "!4001.  N/10516.  W#PHG7530  fill-in digipeater")) assertEquals(s, true, approx(s))
        for (s in listOf("!4001.51N/10516.51W#", "!4001.51NS10516.51W#a b", "=/5L!!<*e7> sTcomment")) assertEquals(s, false, approx(s))
    }

    @Test fun `ignores what isn't a position`() {
        for (s in listOf("", "!", ":N0AAA    :Hi! there!4001.51N/10516.51W#", ">status", "!9901.51N/10516.51W#", "Hello! nice day", "T#005,199"))
            assertNull(s, StationAt.read(s))
    }

    @Test fun `names a town people know`() {
        val places = GZIPInputStream(File("../app/src/main/assets/places.bin").inputStream()).bufferedReader().useLines { Places(it) }
        assertEquals("Pueblo, CO", places.near(38.260, -104.606))
        assertEquals("Boulder, CO", places.near(40.025, -105.275))
        assertEquals("Chicago, IL", places.near(41.85, -87.65))
        assertNull(places.near(51.5, -0.12))
    }
}
