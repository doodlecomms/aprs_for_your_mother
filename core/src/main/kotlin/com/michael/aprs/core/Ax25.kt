package com.michael.aprs.core

/** One AX.25 UI frame, as APRS uses it: source, destination, digipeater path and the info field. */
data class Ax25Frame(
    val source: String,
    val dest: String,
    /** Digipeaters, e.g. "WIDE1-1" or "N0DIG*" once that digipeater has repeated the packet. */
    val path: List<String>,
    val info: ByteArray,
) {
    /** The bytes as they came off the radio, for the packet log. Null for frames built here. */
    var raw: ByteArray? = null

    val infoText: String get() = String(info, Charsets.ISO_8859_1)

    /** The usual text form: `SRC>DEST,PATH:info`, which is also the APRS-IS line format. */
    fun toTnc2(): String = buildString {
        append(source).append('>').append(dest)
        path.forEach { append(',').append(it) }
        append(':').append(infoText)
    }

    override fun equals(other: Any?) = other is Ax25Frame && toTnc2() == other.toTnc2()
    override fun hashCode() = toTnc2().hashCode()

    companion object {
        fun decode(b: ByteArray): Ax25Frame? {
            val addrs = mutableListOf<String>()
            var i = 0
            while (true) {
                if (i + 7 > b.size) return null
                val (call, hbit, last) = decodeAddr(b, i)
                addrs += if (hbit && addrs.size >= 2) "$call*" else call
                i += 7
                if (last) break
                if (addrs.size > 10) return null
            }
            if (addrs.size < 2 || i + 2 > b.size) return null
            // Only UI frames (control 0x03, PID 0xF0) carry APRS.
            if ((b[i].toInt() and 0xEF) != 0x03) return null
            return Ax25Frame(addrs[1], addrs[0], addrs.drop(2), b.copyOfRange(i + 2, b.size)).also { it.raw = b.copyOf() }
        }

        private fun decodeAddr(b: ByteArray, at: Int): Triple<String, Boolean, Boolean> {
            val call = buildString {
                for (k in 0 until 6) append(((b[at + k].toInt() and 0xFF) shr 1).toChar())
            }.trim()
            val s = b[at + 6].toInt() and 0xFF
            val ssid = (s shr 1) and 0x0F
            return Triple(if (ssid != 0) "$call-$ssid" else call, s and 0x80 != 0, s and 0x01 != 0)
        }

        /** Parses `SRC>DEST,PATH:info`; returns null if it isn't one. */
        fun fromTnc2(line: String): Ax25Frame? {
            val colon = line.indexOf(':')
            val gt = line.indexOf('>')
            if (gt <= 0 || colon < gt) return null
            val head = line.substring(gt + 1, colon).split(',')
            return Ax25Frame(
                line.substring(0, gt), head[0], head.drop(1),
                line.substring(colon + 1).toByteArray(Charsets.ISO_8859_1),
            )
        }
    }

    fun encode(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val all = listOf(dest, source) + path
        all.forEachIndexed { idx, a -> out.write(encodeAddr(a, idx, idx == all.lastIndex)) }
        out.write(0x03)
        out.write(0xF0)
        out.write(info)
        return out.toByteArray()
    }

    private fun encodeAddr(a: String, idx: Int, last: Boolean): ByteArray {
        val repeated = a.endsWith("*")
        val clean = a.trimEnd('*').uppercase()
        val call = clean.substringBefore('-')
        val ssid = clean.substringAfter('-', "0").toIntOrNull() ?: 0
        require(call.length in 1..6 && ssid in 0..15) { "Bad callsign: $a" }
        val r = ByteArray(7)
        for (k in 0 until 6) r[k] = ((call.getOrElse(k) { ' ' }.code) shl 1).toByte()
        var s = 0x60 or (ssid shl 1)
        // Destination gets the command bit; a repeated digipeater gets the has-been-repeated bit.
        if (idx == 0 || (idx >= 2 && repeated)) s = s or 0x80
        if (last) s = s or 0x01
        r[6] = s.toByte()
        return r
    }
}
