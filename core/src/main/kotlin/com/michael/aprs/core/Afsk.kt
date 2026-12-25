package com.michael.aprs.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bell 202 AFSK at 1200 baud, the modem behind 2 m APRS: HDLC framing (flags, bit stuffing, CRC-16/X.25),
 * NRZI (a 0 bit flips the tone), 1200 Hz mark and 2200 Hz space.
 */
object Hdlc {
    fun crc(data: ByteArray, len: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until len) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0x8408 else crc ushr 1 }
        }
        return crc xor 0xFFFF
    }

    /** The bits to send for one frame: [flags] lead-in flags, the stuffed frame with its CRC, then closing flags. */
    fun bits(frame: ByteArray, leadFlags: Int, tailFlags: Int = 3): BooleanArray {
        val out = ArrayList<Boolean>(frame.size * 10 + (leadFlags + tailFlags) * 8)
        fun flag() { for (k in 0 until 8) out += (0x7E shr k) and 1 == 1 }
        repeat(leadFlags) { flag() }
        val c = crc(frame)
        val body = frame + byteArrayOf((c and 0xFF).toByte(), (c ushr 8).toByte())
        var ones = 0
        for (b in body) for (k in 0 until 8) {
            val bit = (b.toInt() ushr k) and 1 == 1
            out += bit
            if (bit) { ones++; if (ones == 5) { out += false; ones = 0 } } else ones = 0
        }
        repeat(tailFlags) { flag() }
        return out.toBooleanArray()
    }

    /** Collects bits into frames; [onFrame] gets each frame whose CRC checks (CRC removed). */
    class Decoder(private val onFrame: (ByteArray) -> Unit) {
        private val buf = java.io.ByteArrayOutputStream()
        private var cur = 0
        private var nbits = 0
        private var ones = 0
        private var inFrame = false

        fun bit(b: Boolean) {
            if (b) {
                ones++
                if (ones > 6) { inFrame = false; reset() }   // abort / idle
                push(true)
                return
            }
            // A zero: after five ones it's stuffing, after six it's the end of a flag.
            when (ones) {
                5 -> { ones = 0; return }
                6 -> { ones = 0; endFlag(); return }
            }
            ones = 0
            push(false)
        }

        private fun push(b: Boolean) {
            if (!inFrame) return
            cur = cur or ((if (b) 1 else 0) shl nbits)
            if (++nbits == 8) {
                buf.write(cur); cur = 0; nbits = 0
                if (buf.size() > 400) { inFrame = false; reset() }
            }
        }

        private fun endFlag() {
            // The flag's leading 0 and six 1s went in as 7 extra bits; the frame is whole only if they're all that's left over.
            if (inFrame && nbits == 7 && buf.size() >= 17) checkFrame(buf.toByteArray())
            inFrame = true
            reset()
        }

        private fun checkFrame(bytes: ByteArray) {
            val n = bytes.size
            val c = crc(bytes, n - 2)
            val got = (bytes[n - 2].toInt() and 0xFF) or ((bytes[n - 1].toInt() and 0xFF) shl 8)
            if (c == got) onFrame(bytes.copyOf(n - 2))
        }

        private fun reset() { buf.reset(); cur = 0; nbits = 0 }
    }
}

/** Turns frames into audio samples (floats, -1..1). Phase-continuous, so there are no clicks between tones. */
class AfskModulator(private val sampleRate: Int, private val amplitude: Float = 0.5f) {
    private var phase = 0.0

    fun modulate(frame: ByteArray, txDelayMs: Int = 300): FloatArray {
        val lead = maxOf(1, txDelayMs * 1200 / 1000 / 8)
        val bits = Hdlc.bits(frame, lead)
        val spb = sampleRate / 1200.0
        val out = FloatArray((bits.size * spb).toInt() + 1)
        var tone = true   // mark
        var t = 0.0
        var i = 0
        for (b in bits) {
            if (!b) tone = !tone
            val f = if (tone) 1200.0 else 2200.0
            t += spb
            while (i < t.toInt() && i < out.size) {
                phase += 2 * PI * f / sampleRate
                if (phase > 2 * PI) phase -= 2 * PI
                out[i++] = (sin(phase) * amplitude).toFloat()
            }
        }
        return out.copyOf(i)
    }
}

/**
 * Decodes AFSK from audio samples. Several demodulators run side by side, each with a different balance
 * between the mark and space tones, because radios and cables tilt the audio (de-emphasis, speaker and mic
 * response) and no single setting copes with all of them; a frame is reported once whichever finds it first.
 */
class AfskDemodulator(sampleRate: Int, private val onFrame: (ByteArray) -> Unit) {
    private val recent = ArrayDeque<Int>()
    private val slicers = listOf(0.5f, 0.71f, 1.0f, 1.41f, 2.0f, 2.83f).map { gain -> Slicer(sampleRate, gain) { f -> deliver(f) } }
    private val core = Correlator(sampleRate)
    /** Recent audio level 0..1 (peak), for the level meter. */
    @Volatile var level = 0f
        private set
    private var peak = 0f
    private var count = 0

    /** True while the tones look like packet audio (for "is the channel busy?"). */
    val busy get() = slicers.any { it.dcd }

    private fun deliver(f: ByteArray) {
        val h = f.contentHashCode()
        if (h in recent) return
        recent.addLast(h); if (recent.size > 8) recent.removeFirst()
        onFrame(f)
    }

    fun feed(samples: FloatArray, n: Int = samples.size) {
        for (i in 0 until n) {
            val s = samples[i]
            peak = maxOf(peak * 0.9999f, abs(s))
            if (++count % 2400 == 0) level = peak
            val (m, sp) = core.step(s)
            for (sl in slicers) sl.step(m, sp)
        }
    }

    /** Mark and space energy per sample: complex correlation over one bit time, after a band-pass. */
    private class Correlator(sr: Int) {
        private val n = sr / 1200
        private val bp = Biquad.bandPass(sr, 1700.0, 0.9)
        private val win = FloatArray(n)
        private var w = 0
        private val mc = DoubleArray(n); private val ms = DoubleArray(n)
        private val sc = DoubleArray(n); private val ss = DoubleArray(n)
        init {
            for (k in 0 until n) {
                mc[k] = cos(2 * PI * 1200 * k / sr); ms[k] = sin(2 * PI * 1200 * k / sr)
                sc[k] = cos(2 * PI * 2200 * k / sr); ss[k] = sin(2 * PI * 2200 * k / sr)
            }
        }
        fun step(x: Float): Pair<Float, Float> {
            win[w] = bp.step(x.toDouble()).toFloat()
            w = (w + 1) % n
            var a = 0.0; var b = 0.0; var c = 0.0; var d = 0.0
            for (k in 0 until n) {
                val v = win[(w + k) % n].toDouble()
                a += v * mc[k]; b += v * ms[k]; c += v * sc[k]; d += v * ss[k]
            }
            return sqrt(a * a + b * b).toFloat() to sqrt(c * c + d * d).toFloat()
        }
    }

    /** Clock recovery (a PLL that nudges toward tone transitions), NRZI decoding and HDLC. */
    private class Slicer(private val sr: Int, private val spaceGain: Float, onFrame: (ByteArray) -> Unit) {
        private val lp = Biquad.lowPass(sr, 1100.0, 0.7)
        private val hdlc = Hdlc.Decoder(onFrame)
        private var clock = 0.0
        private val step = 1200.0 / sr
        private var last = false
        private var lastBit = false
        private var quality = 0.0
        var dcd = false
            private set

        fun step(mark: Float, space: Float) {
            val d = lp.step((mark - space * spaceGain).toDouble())
            val tone = d > 0
            if (tone != last) {
                // A transition should land on a bit boundary (clock = 0.5 after the shift below); pull toward it.
                val err = clock - 0.5
                clock -= err * 0.3
                quality = quality * 0.98 + (if (abs(err) < 0.15) 0.02 else 0.0)
                dcd = quality > 0.4
                last = tone
            }
            clock += step
            if (clock >= 1.0) {
                clock -= 1.0
                // Sample in the middle of the bit: a tone change since the last bit is a 0.
                hdlc.bit(tone == lastBit)
                lastBit = tone
            }
        }
    }
}

/** A second-order IIR filter (RBJ cookbook). */
class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
    fun step(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }

    companion object {
        fun bandPass(sr: Int, f: Double, q: Double): Biquad {
            val w = 2 * PI * f / sr; val al = sin(w) / (2 * q); val a0 = 1 + al
            return Biquad(al / a0, 0.0, -al / a0, -2 * cos(w) / a0, (1 - al) / a0)
        }
        fun lowPass(sr: Int, f: Double, q: Double): Biquad {
            val w = 2 * PI * f / sr; val al = sin(w) / (2 * q); val c = cos(w); val a0 = 1 + al
            return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
        }
        @Suppress("unused") fun dbToGain(db: Double) = exp(db / 20 * kotlin.math.ln(10.0))
    }
}
