package com.michael.aprs.core

/**
 * Setting a UV-Pro's frequency: writing one memory channel and moving the radio to it. From FieldMail's
 * BtechControl (MIT, see hamlib/LICENSE-FieldMail), which did this on a real UV-Pro over Bluetooth Classic.
 */
object BenshiTune {
    const val WRITE_RF_CH = 14
    /** Body: the channel group, from 0. The radio never answers it. */
    const val SET_REGION = 60

    /** True if channel [c], as read from the radio, already is plain FM on [hz] with no tones and may transmit. */
    fun isPlain(c: ByteArray, hz: Long): Boolean {
        val ch = RadioChannel.parse(c) ?: return false
        return ch.rxHz == hz && ch.txHz == hz && !ch.txDisabled && (9..12).all { c[it].toInt() == 0 } &&
            Bits.get(c, 8, 2) == 0L && Bits.get(c, 40, 2) == 0L
    }

    /** Channel [id] as plain wide FM on [hz]. A channel already in use keeps its transmit power; an empty one gets low. */
    fun channel(id: Int, hz: Long, name: String, existing: ByteArray?): ByteArray {
        require(hz in 1..0x3FFF_FFFF)
        val used = existing != null && existing.size >= RadioChannel.SIZE && (RadioChannel.parse(existing)?.rxHz ?: 0L) != 0L
        val c = if (used) existing!!.copyOf(RadioChannel.SIZE) else ByteArray(RadioChannel.SIZE)
        c[0] = id.toByte()
        for (at in intArrayOf(1, 5)) {
            c[at] = ((hz shr 24) and 0x3F).toByte()
            c[at + 1] = (hz shr 16).toByte()
            c[at + 2] = (hz shr 8).toByte()
            c[at + 3] = hz.toByte()
        }
        for (i in 9..12) c[i] = 0
        // Clear scan, talk-around, de-emphasis bypass, sign and transmit-off; set wide.
        val flags = if (used) c[13].toInt() and 0x80.inv() and 0x20.inv() and 0x08.inv() and 0x04.inv() and 0x01.inv() else 0
        c[13] = (flags or 0x10).toByte()
        c[14] = (c[14].toInt() and 0x10.inv()).toByte()
        val n = name.toByteArray(Charsets.UTF_8)
        for (i in 0 until 10) c[15 + i] = if (i < n.size) n[i] else 0
        return c
    }

    /** The radio's settings with channel A on [channel], single watch, scan off; everything else as it was. */
    fun onChannel(settings: ByteArray, channel: Int): ByteArray {
        require(settings.size >= RadioSettings.SIZE)
        val s = settings.copyOf()
        s[0] = (((channel and 0x0F) shl 4) or (s[0].toInt() and 0x0F)).toByte()
        s[1] = (s[1].toInt() and 0x4F).toByte()
        s[9] = ((channel and 0xF0) or (s[9].toInt() and 0x0F)).toByte()
        return s
    }
}
