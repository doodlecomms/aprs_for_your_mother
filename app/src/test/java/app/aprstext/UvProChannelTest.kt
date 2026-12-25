package app.aprstext

import app.aprstext.radio.UvProChannel
import com.michael.aprs.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UvProChannelTest {
    /** A radio that, like the real one, only shows and saves channels of the group it is on. */
    private class Radio(var group: Int = 0, val stuck: Boolean = false) {
        val memory = Array(6) { g -> Array(30) { c -> if (g == 0) BenshiTune.channel(c, 462_612_500, "GMRS", null) else ByteArray(25).also { it[0] = c.toByte() } } }
        var settings = ByteArray(26)
        var writes = 0
        val port = UvProChannel { cmd, body, _ ->
            when (cmd) {
                Benshi.GET_HT_STATUS -> byteArrayOf(0) + ByteArray(4).also { Bits.set(it, 0, 1, 1); Bits.set(it, 20, 6, group.toLong()) }
                Benshi.READ_SETTINGS -> byteArrayOf(0) + settings
                Benshi.WRITE_SETTINGS -> { settings = body; null }
                Benshi.READ_RF_CH -> byteArrayOf(0) + memory[group][body[0].toInt()]
                BenshiTune.WRITE_RF_CH -> { writes++; memory[group][body[0].toInt()] = body; byteArrayOf(0, body[0]) }
                BenshiTune.SET_REGION -> { if (!stuck) group = body[0].toInt(); null }
                else -> null
            }
        }
        fun all() = memory.map { g -> g.map { it.toList() } }
        suspend fun use(replace: Boolean = false, hz: Long = 144_390_000) = port.use(5, 29, hz, "APRS", replace) { BenshiTune.isPlain(it, 144_390_000) }
    }

    @Test fun `an empty group 6 channel 30 is filled and nothing else changes`() = runBlocking {
        val r = Radio(); val before = r.all()
        assertNull(r.use())
        assertEquals(5, r.group); assertEquals(29, RadioSettings.parse(r.settings)!!.channelA)
        val c = RadioChannel.parse(r.memory[5][29])!!
        assertEquals("APRS", c.name); assertEquals(144_390_000L, c.rxHz); assertEquals(144_390_000L, c.txHz)
        val after = r.all()
        for (g in 0..5) for (i in 0..29) if (g != 5 || i != 29) assertEquals(before[g][i], after[g][i])
        assertNull(r.use()); assertEquals("saved once", 1, r.writes)
        assertNull("ours may change frequency", r.use(hz = 145_510_000)); assertEquals(2, r.writes)
    }

    @Test fun `a channel in use is kept until the user says replace`() = runBlocking {
        val r = Radio(group = 2)
        r.memory[5][29] = BenshiTune.channel(29, 146_520_000, "Calling", null)
        assertEquals("Calling", r.use()!!.name)
        assertEquals(0, r.writes); assertEquals("back where it was", 2, r.group); assertEquals(0, RadioSettings.parse(r.settings)!!.channelA)
        assertNull(r.use(replace = true)); assertEquals("APRS", RadioChannel.parse(r.memory[5][29])!!.name)
    }

    @Test fun `nothing is written if the radio stays on another group`() = runBlocking {
        val r = Radio(stuck = true); val before = r.all()
        try { r.use(replace = true); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("group 6")) }
        assertEquals(0, r.writes); assertEquals(before, r.all())
    }
}
