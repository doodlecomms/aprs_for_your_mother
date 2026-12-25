package com.michael.aprs.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class AfskTest {
    private val frame = Ax25Frame.fromTnc2("N4MAH-7>APZMHA,WIDE1-1,WIDE2-1:=3034.23N/08807.81W[Test from the audio modem")!!.encode()

    private fun decode(samples: FloatArray, sr: Int): List<ByteArray> {
        val got = mutableListOf<ByteArray>()
        val d = AfskDemodulator(sr) { got += it }
        // Feed in chunks, as audio arrives in real life.
        var i = 0
        while (i < samples.size) { val n = minOf(1024, samples.size - i); d.feed(samples.copyOfRange(i, i + n)); i += n }
        return got
    }

    private fun withSilence(x: FloatArray, sr: Int) = FloatArray(sr / 4) + x + FloatArray(sr / 4)

    @Test fun roundTripAtCommonSampleRates() {
        for (sr in listOf(48000, 44100, 22050, 16000)) {
            val audio = withSilence(AfskModulator(sr).modulate(frame), sr)
            val got = decode(audio, sr)
            assertEquals("sample rate $sr", 1, got.size)
            assertTrue(got[0].contentEquals(frame))
        }
    }

    @Test fun survivesNoiseAndTilt() {
        val sr = 48000
        val clean = withSilence(AfskModulator(sr, 0.3f).modulate(frame), sr)
        val rnd = Random(1)
        // De-emphasis-like tilt (a one-pole low-pass) plus noise at roughly 12 dB below the signal.
        var y = 0.0
        val tilted = FloatArray(clean.size) { i ->
            y = 0.75 * y + 0.25 * clean[i]
            (y * 2.5 + rnd.nextGaussian() * 0.06).toFloat()
        }
        val got = decode(tilted, sr)
        assertEquals(1, got.size)
        assertTrue(got[0].contentEquals(frame))
    }

    @Test fun twoFramesBackToBack() {
        val sr = 48000
        val m = AfskModulator(sr)
        val other = Ax25Frame.fromTnc2("KC3ABC>APRS::N4MAH-7  :hello{1")!!.encode()
        val got = decode(withSilence(m.modulate(frame) + m.modulate(other, 50), sr), sr)
        assertEquals(2, got.size)
    }

    /** The UV-PRO's beacon recorded off an FT-65 speaker with a phone (2026-11-30); the desktop decoder read it. */
    @Test fun decodesRealRecording() {
        val bytes = javaClass.getResourceAsStream("/uvpro-beacon-22050.raw")!!.readBytes()
        val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val samples = FloatArray(bytes.size / 2) { bb.short.toFloat() / 32768f }
        // The exact frame the desktop decoder recovered from the same recording (the Mic-E speed byte is 0x1C).
        val expected = ("a6 a0 66 a8 64 a8 e0 9c 68 9a 82 90 40 6e ae 92 88 8a 62 40 62 ae 92 88 8a 64 40 63 03 f0 " +
            "60 74 5f 6b 6c 20 1c 5b 2f 22 33 5c 7d 77 69 6e 6c 69 6e 6b").split(' ').map { it.toInt(16).toByte() }.toByteArray()
        val got = decode(samples, 22050)
        assertTrue("decoded ${got.size} frame(s)", got.any { it.contentEquals(expected) })
    }
}
