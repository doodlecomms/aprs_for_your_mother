package com.michael.aprs.core

/** KISS framing: `C0 <port/cmd> <data with C0/DB escaped> C0`. */
object Kiss {
    private const val FEND = 0xC0
    private const val FESC = 0xDB
    private const val TFEND = 0xDC
    private const val TFESC = 0xDD

    fun encode(data: ByteArray, port: Int = 0): ByteArray {
        val out = java.io.ByteArrayOutputStream(data.size + 8)
        out.write(FEND)
        out.write((port shl 4) and 0xF0)
        for (b in data) {
            when (val v = b.toInt() and 0xFF) {
                FEND -> { out.write(FESC); out.write(TFEND) }
                FESC -> { out.write(FESC); out.write(TFESC) }
                else -> out.write(v)
            }
        }
        out.write(FEND)
        return out.toByteArray()
    }

    /** Feeds bytes from a stream and returns whole frames (command byte included) as they complete. */
    class Decoder {
        private val buf = java.io.ByteArrayOutputStream()
        private var inFrame = false
        private var esc = false

        fun feed(data: ByteArray, len: Int = data.size): List<ByteArray> {
            val frames = mutableListOf<ByteArray>()
            for (i in 0 until len) {
                val v = data[i].toInt() and 0xFF
                when {
                    v == FEND -> {
                        if (inFrame && buf.size() > 0) frames += buf.toByteArray()
                        buf.reset(); inFrame = true; esc = false
                    }
                    !inFrame -> Unit
                    esc -> {
                        buf.write(if (v == TFEND) FEND else if (v == TFESC) FESC else v); esc = false
                    }
                    v == FESC -> esc = true
                    else -> buf.write(v)
                }
                if (buf.size() > 2048) { buf.reset(); inFrame = false }
            }
            return frames
        }
    }
}
