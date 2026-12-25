package com.michael.aprs.core

/**
 * Message bodies of the radio's own protocol, from benlink's bit layouts. Fields are packed MSB-first with
 * no padding, multi-byte values big-endian. Replies start with a status byte (0 = success).
 */
object Bits {
    fun get(b: ByteArray, offset: Int, width: Int): Long {
        var v = 0L
        for (i in 0 until width) {
            val bit = offset + i
            val byte = b[bit / 8].toInt() and 0xFF
            v = (v shl 1) or ((byte shr (7 - bit % 8)) and 1).toLong()
        }
        return v
    }

    fun set(b: ByteArray, offset: Int, width: Int, value: Long) {
        for (i in 0 until width) {
            val bit = offset + i
            val on = (value shr (width - 1 - i)) and 1L == 1L
            val mask = 1 shl (7 - bit % 8)
            b[bit / 8] = (if (on) (b[bit / 8].toInt() or mask) else (b[bit / 8].toInt() and mask.inv())).toByte()
        }
    }

    fun signed(v: Long, width: Int) = if (v >= 1L shl (width - 1)) v - (1L shl width) else v
}

data class DevInfo(
    val vendorId: Int, val productId: Int, val hwVer: Int, val softVer: Int,
    val channelCount: Int, val regionCount: Int, val supportsDmr: Boolean, val supportsSmartBeacon: Boolean,
) {
    companion object {
        /** Body after the status byte (10 bytes). */
        fun parse(d: ByteArray): DevInfo? {
            if (d.size < 10) return null
            return DevInfo(
                Bits.get(d, 0, 8).toInt(), Bits.get(d, 8, 16).toInt(), Bits.get(d, 24, 8).toInt(), Bits.get(d, 32, 16).toInt(),
                channelCount = Bits.get(d, 64, 8).toInt(), regionCount = Bits.get(d, 54, 6).toInt(),
                supportsDmr = Bits.get(d, 63, 1) == 1L, supportsSmartBeacon = Bits.get(d, 77, 1) == 1L,
            )
        }
    }
}

/** The radio's general settings (22 bytes). Kept as raw bytes so a write changes only the fields we touch. */
/**
 * The radio's settings fields in order, as benlink names them (bit offset and width, most significant bit first),
 * for showing which settings changed. 176 bits = [RadioSettings.SIZE] bytes.
 */
object SettingsFields {
    data class Field(val name: String, val offset: Int, val width: Int)

    val ALL: List<Field> = run {
        val widths = listOf(
            "channel_a_lower" to 4, "channel_b_lower" to 4, "scan" to 1, "aghfp_call_mode" to 1, "double_channel" to 2,
            "squelch_level" to 4, "tail_elim" to 1, "auto_relay_en" to 1, "auto_power_on" to 1, "keep_aghfp_link" to 1,
            "mic_gain" to 3, "tx_hold_time" to 4, "tx_time_limit" to 5, "local_speaker" to 2, "bt_mic_gain" to 3,
            "adaptive_response" to 1, "dis_tone" to 1, "power_saving_mode" to 1, "auto_power_off" to 3, "auto_share_loc_ch" to 5,
            "hm_speaker" to 2, "positioning_system" to 4, "time_offset" to 6, "use_freq_range_2" to 1, "ptt_lock" to 1,
            "leading_sync_bit_en" to 1, "pairing_at_power_on" to 1, "screen_timeout" to 5, "kiss_upload_tx_msg" to 1, "kiss_en" to 1,
            "imperial_unit" to 1, "channel_a_upper" to 4, "channel_b_upper" to 4, "wx_mode" to 2, "noaa_ch" to 4,
            "vfo1_tx_power_x" to 2, "vfo2_tx_power_x" to 2, "dis_digital_mute" to 1, "signaling_ecc_en" to 1, "ch_data_lock" to 1,
            "auto_share_loc_ch_upper" to 3, "kiss_tx_delay" to 8, "kiss_tx_tail" to 8, "vox_en" to 1, "vox_level" to 3,
            "dis_bt_mic" to 1, "vox_delay" to 3, "ns_en" to 1, "alarm_volume" to 4, "use_custom_location" to 1,
            "gpwpl_upload_en" to 1, "vfo1_mod_freq_x" to 1, "custom_location_lat" to 24, "custom_location_lon" to 24,
        )
        var at = 0
        widths.map { (n, w) -> Field(n, at, w).also { at += w } }
    }

    data class Change(val field: String, val offset: Int, val width: Int, val before: Long, val after: Long)

    /** Fields whose value differs between two settings reads (bits past the known fields are reported as "unknown"). */
    fun diff(a: ByteArray, b: ByteArray): List<Change> {
        val out = mutableListOf<Change>()
        for (f in ALL) {
            if ((f.offset + f.width + 7) / 8 > minOf(a.size, b.size)) break
            val x = Bits.get(a, f.offset, f.width); val y = Bits.get(b, f.offset, f.width)
            if (x != y) out += Change(f.name, f.offset, f.width, x, y)
        }
        val known = (ALL.last().offset + ALL.last().width) / 8
        for (i in known until minOf(a.size, b.size)) if (a[i] != b[i])
            out += Change("unknown byte $i", i * 8, 8, a[i].toLong() and 0xFF, b[i].toLong() and 0xFF)
        return out
    }
}

/** What differs between two reads of the same block: settings by field name, anything else by byte and bit. */
object BlockDiff {
    fun describe(block: String, a: ByteArray?, b: ByteArray?): List<String> {
        if (a == null && b == null) return emptyList()
        if (a == null || b == null) return listOf("$block: " + (if (a == null) "no answer → answered" else "answered → no answer"))
        if (block == "settings") return SettingsFields.diff(a, b).map { "settings ${it.field} (bits ${it.offset}–${it.offset + it.width - 1}): ${it.before} → ${it.after}" }
        val out = mutableListOf<String>()
        if (a.size != b.size) out += "$block: length ${a.size} → ${b.size}"
        for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) {
            fun bin(x: Byte) = (x.toInt() and 0xFF).toString(2).padStart(8, '0')
            out += "$block byte $i: ${bin(a[i])} → ${bin(b[i])}"
        }
        return out
    }
}

class RadioSettings(val raw: ByteArray) {
    private fun f(off: Int, w: Int) = Bits.get(raw, off, w).toInt()

    val channelA get() = (f(72, 4) shl 4) or f(0, 4)
    val channelB get() = (f(76, 4) shl 4) or f(4, 4)
    val squelch get() = f(12, 4)
    val kissEnabled get() = f(70, 1) == 1
    val kissTxDelay get() = f(96, 8)
    val kissTxTail get() = f(104, 8)
    /** 0–7. */
    val micGain get() = f(20, 3)
    val noiseSuppression get() = f(120, 1) == 1
    val vox get() = f(112, 1) == 1

    /**
     * Which satellite systems the radio's GPS uses: 0 = GPS off. The UV-PRO uses 7 when on (found by comparing
     * settings with its GPS on and off; benlink names the field positioning_system but doesn't say what it means).
     */
    val positioningSystem get() = f(50, 4)
    val gpsOn get() = positioningSystem != 0

    fun withPositioningSystem(v: Int): RadioSettings {
        val r = raw.copyOf()
        Bits.set(r, 50, 4, (v and 0xF).toLong())
        return RadioSettings(r)
    }

    /** Channel the radio sends APRS/location data on; null means "the current channel". */
    val dataChannel: Int? get() = ((f(93, 3) shl 5) or f(43, 5)).let { if (it == 0) null else it - 1 }

    fun withDataChannel(ch: Int?): RadioSettings {
        val r = raw.copyOf()
        val v = if (ch == null) 0 else ch + 1
        Bits.set(r, 43, 5, (v and 0x1F).toLong())
        Bits.set(r, 93, 3, (v shr 5).toLong())
        return RadioSettings(r)
    }

    companion object {
        /** benlink's layout is 22 bytes; the UV-PRO sends 26. All of it is kept, so a write sends back what was read. */
        const val SIZE = 22
        fun parse(d: ByteArray) = if (d.size >= SIZE) RadioSettings(d.copyOf()) else null
    }
}

/** One memory channel (25 bytes). Frequencies in Hz; sub-audio 0 = none, below 6700 = DCS, else CTCSS ×100. */
data class RadioChannel(
    val id: Int, val txHz: Long, val rxHz: Long, val txDisabled: Boolean, val name: String,
    val wide: Boolean, val highPower: Boolean,
    val mediumPower: Boolean = false, val emphasisBypass: Boolean = false,
) {
    val powerLabel get() = if (highPower) "high" else if (mediumPower) "medium" else "low"
    val rxMhz get() = rxHz / 1_000_000.0
    val isAprs get() = rxHz in 144_385_000L..144_395_000L || rxHz in 144_795_000L..144_805_000L || rxHz in 145_170_000L..145_180_000L
    val label get() = (name.ifBlank { "Channel ${id + 1}" }) + " · %.4f MHz".format(java.util.Locale.US, rxMhz)

    companion object {
        const val SIZE = 25
        fun parse(d: ByteArray): RadioChannel? {
            if (d.size < SIZE) return null
            val name = String(d.copyOfRange(15, 25), Charsets.UTF_8).trimEnd('\u0000', ' ')
            return RadioChannel(
                Bits.get(d, 0, 8).toInt(), Bits.get(d, 10, 30), Bits.get(d, 42, 30),
                txDisabled = Bits.get(d, 111, 1) == 1L, name = name,
                wide = Bits.get(d, 107, 1) == 1L, highPower = Bits.get(d, 105, 1) == 1L,
                mediumPower = Bits.get(d, 110, 1) == 1L, emphasisBypass = Bits.get(d, 108, 1) == 1L,
            )
        }
    }
}

data class RadioStatus(
    val powerOn: Boolean, val inTx: Boolean, val squelchOpen: Boolean, val inRx: Boolean,
    val scanning: Boolean, val gpsLocked: Boolean, val channel: Int, val rssi: Int?,
    /** Channel group the radio is on, from 0; null on old firmware, which doesn't say. */
    val group: Int? = null,
) {
    companion object {
        /** 2-byte (old firmware) or 4-byte form. */
        fun parse(d: ByteArray): RadioStatus? {
            if (d.size < 2) return null
            val ext = d.size >= 4
            val lower = Bits.get(d, 8, 4).toInt()
            val upper = if (ext) Bits.get(d, 26, 4).toInt() else 0
            return RadioStatus(
                Bits.get(d, 0, 1) == 1L, Bits.get(d, 1, 1) == 1L, Bits.get(d, 2, 1) == 1L, Bits.get(d, 3, 1) == 1L,
                scanning = Bits.get(d, 6, 1) == 1L, gpsLocked = Bits.get(d, 12, 1) == 1L,
                channel = (upper shl 4) or lower,
                rssi = if (ext) (Bits.get(d, 16, 4) * 100 / 15).toInt() else null,
                group = if (ext) Bits.get(d, 20, 6).toInt() else null,
            )
        }
    }
}

data class RadioPosition(
    val lat: Double, val lon: Double, val altitudeM: Int?, val speedKmh: Int?, val heading: Int?, val time: Long?, val accuracyM: Int?,
) {
    companion object {
        /** 6, 16 or 18 bytes depending on firmware. Degrees are signed 24-bit / 30000. */
        fun parse(d: ByteArray): RadioPosition? {
            if (d.size < 6) return null
            val lat = Bits.signed(Bits.get(d, 0, 24), 24) / 30000.0
            val lon = Bits.signed(Bits.get(d, 24, 24), 24) / 30000.0
            if (lat == 0.0 && lon == 0.0) return null
            if (d.size < 16) return RadioPosition(lat, lon, null, null, null, null, null)
            val alt = Bits.signed(Bits.get(d, 48, 16), 16).toInt().takeIf { it != -32768 }
            val spd = Bits.get(d, 64, 16).toInt().takeIf { it != 0xFFFF }
            val hdg = Bits.get(d, 80, 16).toInt().takeIf { it != 0xFFFF }
            val time = Bits.get(d, 96, 32)
            val acc = if (d.size >= 18) Bits.get(d, 128, 16).toInt() else null
            return RadioPosition(lat, lon, alt, spd, hdg, time, acc)
        }
    }
}

/** The radio's own beacon settings (50 or 52 bytes): we only read the packet format and its APRS identity. */
data class BssInfo(val aprsFormat: Boolean, val callsign: String, val ssid: Int, val shareLocation: Boolean, val intervalS: Int) {
    companion object {
        fun parse(d: ByteArray): BssInfo? {
            if (d.size < 50) return null
            return BssInfo(
                aprsFormat = Bits.get(d, 13, 1) == 1L,
                callsign = String(d.copyOfRange(40, 46), Charsets.UTF_8).trimEnd('\u0000', ' '),
                ssid = Bits.get(d, 16, 4).toInt(),
                shareLocation = Bits.get(d, 11, 1) == 1L,
                intervalS = Bits.get(d, 24, 8).toInt() * 10,
            )
        }
    }
}
