package app.aprstext.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PresetTest {
    private val na = Config.DEFAULTS.single()
    private val eu = Preset("APRS Europe", 144_800_000, true)
    private val own = Preset("Simplex", 145_510_000, false)

    @Test fun `the European preset is dropped and the choice kept`() {
        assertEquals(144_390_000L, na.hz)
        assertEquals(listOf(na, own) to 1, Config.clean(listOf(na, eu, own), 2))
        assertEquals(listOf(na, own) to 0, Config.clean(listOf(na, eu, own), 0))
        assertEquals("was on Europe", listOf(na, own) to 0, Config.clean(listOf(na, eu, own), 1))
        assertEquals("only Europe left", listOf(na) to 0, Config.clean(listOf(eu), 0))
    }

    @Test fun `simplex choices go direct, in the 2 meter band, and fit the radio's channel name`() {
        assertEquals(5, Config.SIMPLEX.map { it.hz }.distinct().size)
        for (p in Config.SIMPLEX) {
            assertEquals(p.name, p.radioName)
            assertEquals(false, p.network)
            assertEquals(true, p.hz in 144_900_000L..145_100_000L)
        }
        assertEquals("Simplex 5 · 145.090", Config.SIMPLEX.last().title)
    }

    @Test fun `only 144_390 with digipeaters is the APRS network`() {
        assertEquals(true, Config.DEFAULTS.first().aprs)
        assertEquals("APRS", Config.DEFAULTS.first().radioName)
        val mine = Config.SIMPLEX.last().copy(network = true)
        assertEquals(false, mine.aprs)
        assertEquals("Simplex 5", mine.radioName)
    }
}
