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
}
