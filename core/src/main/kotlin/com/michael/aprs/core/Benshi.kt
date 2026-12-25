package com.michael.aprs.core

/**
 * The radio's own control protocol (BTECH UV-PRO, Vero VR-N76 and relatives), as reverse-engineered by
 * benlink and HTCommander. Over Bluetooth Classic each message is wrapped in a GAIA frame:
 * `FF 01 <flags> <body length> <group:2> <reply bit + command:2> <body>`.
 */
object Benshi {
    const val GROUP_BASIC = 2
    const val GET_DEV_INFO = 4
    const val READ_STATUS = 5
    const val REGISTER_NOTIFICATION = 6
    const val EVENT_NOTIFICATION = 9
    const val READ_SETTINGS = 10
    const val WRITE_SETTINGS = 11
    const val READ_RF_CH = 13
    const val GET_HT_STATUS = 20
    const val HT_SEND_DATA = 31
    const val READ_BSS_SETTINGS = 33
    const val GET_POSITION = 76
    /** Undocumented blocks (benlink names them but defines no layout); read-only use, for finding settings. */
    const val READ_ADVANCED_SETTINGS = 29
    const val READ_ADVANCED_SETTINGS2 = 63

    const val EVENT_HT_STATUS_CHANGED = 1
    const val EVENT_DATA_RXD = 2
    const val EVENT_HT_CH_CHANGED = 5
    const val EVENT_HT_SETTINGS_CHANGED = 6

    /** GET_DEV_INFO and READ_BSS_SETTINGS take a fixed one-byte body (benlink: 3 and 2). */
    val DEV_INFO_BODY = byteArrayOf(3)
    val BSS_BODY = byteArrayOf(2)
    /** READ_STATUS asking for battery level in percent (PowerStatusType 4, 16 bits). */
    val BATTERY_PERCENT_BODY = byteArrayOf(0, 4)

    /** Largest packet piece per HT_SEND_DATA (benlink sends up to 50 bytes in one fragment). */
    const val FRAGMENT_SIZE = 50

    data class Msg(val group: Int, val command: Int, val isReply: Boolean, val body: ByteArray)

    fun frame(command: Int, body: ByteArray = ByteArray(0), group: Int = GROUP_BASIC): ByteArray {
        val out = ByteArray(8 + body.size)
        out[0] = 0xFF.toByte(); out[1] = 0x01; out[2] = 0x00; out[3] = body.size.toByte()
        out[4] = (group shr 8).toByte(); out[5] = group.toByte()
        out[6] = ((command shr 8) and 0x7F).toByte(); out[7] = command.toByte()
        body.copyInto(out, 8)
        return out
    }

    /** Wraps a bare message (as BLE carries it) in a GAIA frame, as the serial port carries it. */
    fun wrap(msg: ByteArray): ByteArray =
        byteArrayOf(0xFF.toByte(), 0x01, 0x00, (msg.size - 4).coerceAtLeast(0).toByte()) + msg

    /**
     * Splits an AX.25 frame into HT_SEND_DATA bodies: a header byte (0x80 last piece, 0x40 channel given, piece
     * number), up to [FRAGMENT_SIZE] bytes, then the channel to send on. Newer firmware (the UV-PRO's 150) refuses
     * pieces without a channel (status 6); HTCommander always sends one.
     */
    fun dataFragments(ax25: ByteArray, channel: Int?): List<ByteArray> {
        val chunks = ax25.toList().chunked(FRAGMENT_SIZE)
        return chunks.mapIndexed { i, c ->
            val head = (if (i == chunks.lastIndex) 0x80 else 0) or (if (channel != null) 0x40 else 0) or (i and 0x3F)
            byteArrayOf(head.toByte()) + c.toByteArray() + (if (channel != null) byteArrayOf(channel.toByte()) else ByteArray(0))
        }
    }

    /** benlink's reply status names. */
    fun statusName(s: Int) = listOf("SUCCESS", "NOT_SUPPORTED", "NOT_AUTHENTICATED", "INSUFFICIENT_RESOURCES",
        "AUTHENTICATING", "INVALID_PARAMETER", "INCORRECT_STATE", "IN_PROGRESS").getOrElse(s) { "status $s" }

    /** Pulls GAIA messages out of a byte stream; bytes that aren't GAIA are skipped. */
    class Decoder {
        private var buf = ByteArray(0)

        fun feed(data: ByteArray, len: Int = data.size): List<Msg> {
            buf += data.copyOf(len)
            val out = mutableListOf<Msg>()
            while (true) {
                val start = (0 until buf.size - 1).firstOrNull { buf[it] == 0xFF.toByte() && buf[it + 1] == 0x01.toByte() }
                if (start == null) { buf = if (buf.isNotEmpty() && buf.last() == 0xFF.toByte()) byteArrayOf(-1) else ByteArray(0); break }
                if (start > 0) buf = buf.copyOfRange(start, buf.size)
                if (buf.size < 4) break
                val checksum = buf[2].toInt() and 1
                val total = 4 + 4 + (buf[3].toInt() and 0xFF) + checksum
                if (buf.size < total) break
                val m = buf.copyOfRange(4, total - checksum)
                buf = buf.copyOfRange(total, buf.size)
                val cmdWord = ((m[2].toInt() and 0xFF) shl 8) or (m[3].toInt() and 0xFF)
                out += Msg(((m[0].toInt() and 0xFF) shl 8) or (m[1].toInt() and 0xFF), cmdWord and 0x7FFF, cmdWord and 0x8000 != 0, m.copyOfRange(4, m.size))
            }
            return out
        }
    }

    /** Joins DATA_RXD fragments back into whole AX.25 frames. */
    class Reassembler {
        private val parts = java.io.ByteArrayOutputStream()

        /** [body] is the EVENT_NOTIFICATION body: event type, fragment header, data, optional channel. */
        fun feed(body: ByteArray): ByteArray? {
            if (body.size < 2 || body[0].toInt() != EVENT_DATA_RXD) return null
            val head = body[1].toInt() and 0xFF
            val final = head and 0x80 != 0
            val withChannel = head and 0x40 != 0
            val fragId = head and 0x3F
            val end = if (withChannel) body.size - 1 else body.size
            if (fragId == 0) parts.reset()
            parts.write(body, 2, end - 2)
            if (!final) return null
            return parts.toByteArray().also { parts.reset() }
        }
    }
}
