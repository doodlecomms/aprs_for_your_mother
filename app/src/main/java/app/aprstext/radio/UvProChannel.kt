package app.aprstext.radio

import com.michael.aprs.core.Benshi
import com.michael.aprs.core.BenshiTune
import com.michael.aprs.core.RadioChannel
import com.michael.aprs.core.RadioSettings
import com.michael.aprs.core.RadioStatus
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Keeps this app's memory channel on a UV-Pro. The radio only shows and saves the channels of the group it is on, so
 * nothing is written before the radio itself says it is on the right group. Groups and channels count from 0 here.
 * [request] returns the radio's whole reply (status byte first), or null if none came within the given milliseconds.
 */
class UvProChannel(private val request: suspend (Int, ByteArray, Long) -> ByteArray?) {
    private suspend fun ask(command: Int, body: ByteArray = ByteArray(0)) =
        request(command, body, 3000)?.takeIf { it.isNotEmpty() && it[0].toInt() == 0 }?.let { it.copyOfRange(1, it.size) }

    suspend fun status() = ask(Benshi.GET_HT_STATUS)?.let(RadioStatus::parse)
    suspend fun settings() = ask(Benshi.READ_SETTINGS)?.let(RadioSettings::parse)

    /** Channel [id] of the group the radio is on, as the radio stores it. */
    suspend fun read(id: Int) = ask(Benshi.READ_RF_CH, byteArrayOf(id.toByte()))?.takeIf { it.size >= RadioChannel.SIZE && it[0] == id.toByte() }

    private suspend fun switchTo(group: Int): Boolean {
        if (status()?.group == group) return true
        request(BenshiTune.SET_REGION, byteArrayOf(group.toByte()), 300)   // never answered
        repeat(15) {
            delay(200)
            if (status()?.group == group) return true
        }
        return false
    }

    /**
     * Puts the radio on channel [id] of [group] as plain FM on [hz], saving it there first if needed. Returns null when
     * done. If that channel holds something that isn't [ours], it is left alone unless [replace], the radio goes back to
     * the group it was on, and what's in the channel is returned.
     */
    suspend fun use(group: Int, id: Int, hz: Long, name: String, replace: Boolean, ours: (ByteArray) -> Boolean): RadioChannel? {
        val from = status()?.group ?: throw IOException("The radio doesn't say which channel group it's on. Set it to the frequency yourself")
        val where = "group ${group + 1}, channel ${id + 1}"
        var done = false
        try {
            if (!switchTo(group)) throw IOException("The radio didn't switch to group ${group + 1}")
            // It may say it has switched before its channels have, so wait until two looks agree.
            var now = read(id)
            var same = false
            for (i in 1..5) {
                delay(250)
                val again = read(id)
                same = now != null && again != null && now.contentEquals(again)
                now = again
                if (same) break
            }
            if (!same) throw IOException("The radio didn't show what's in $where")
            val old = now!!
            if (!BenshiTune.isPlain(old, hz)) {
                val held = RadioChannel.parse(old)!!
                if ((held.rxHz != 0L || held.txHz != 0L) && !replace && !ours(old)) return held
                if (status()?.group != group) throw IOException("The radio's channel group changed. Try again")
                ask(BenshiTune.WRITE_RF_CH, BenshiTune.channel(id, hz, name, old)) ?: throw IOException("The radio refused to save $where")
                if (read(id)?.let { BenshiTune.isPlain(it, hz) } != true) throw IOException("The radio didn't save $where")
            }
            val s = settings() ?: throw IOException("The radio didn't give its settings")
            request(Benshi.WRITE_SETTINGS, BenshiTune.onChannel(s.raw, id), 1000)   // not always answered, so look
            repeat(5) {
                delay(300)
                if (settings()?.channelA == id) { done = true; return null }
            }
            throw IOException("The radio didn't move to $where")
        } finally {
            if (!done) switchTo(from)
        }
    }
}
