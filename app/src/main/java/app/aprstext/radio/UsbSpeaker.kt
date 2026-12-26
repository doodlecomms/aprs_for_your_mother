package app.aprstext.radio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import java.io.IOException
import kotlin.concurrent.thread

/** What the sound output plays next: silence, or a packet when there is one. Frames are counted from the start. */
class TxFeed {
    /** A packet in the stream. [first] is the frame it starts at, or -1 until it's on its way. */
    class Burst(val audio: FloatArray) {
        @Volatile var first = -1L
            internal set
        val end get() = first + audio.size
    }

    private var burst: Burst? = null
    private var at = 0
    private var fed = 0L

    @Synchronized fun start(audio: FloatArray): Burst = Burst(audio).also { burst = it; at = 0 }

    /** Drops what's left of [b]. */
    @Synchronized fun stop(b: Burst) { if (burst === b) burst = null }

    @Synchronized fun fill(out: FloatArray) {
        out.fill(0f)
        burst?.let { b ->
            if (b.first < 0) b.first = fed
            val n = minOf(out.size, b.audio.size - at)
            b.audio.copyInto(out, 0, at, at + n)
            at += n
            if (at == b.audio.size) burst = null
        }
        fed += out.size
    }
}

/**
 * The USB sound output, opened once and kept running with silence between packets. A DigiRig Lite does its sound and
 * its keying in one chip. Opening the output for each packet, just as the radio was keyed, came right before that
 * chip froze and dropped off the USB port.
 */
class UsbSpeaker(output: AudioDeviceInfo, private val rate: Int) {
    val feed = TxFeed()
    private val track: AudioTrack
    private val began: Long
    @Volatile private var running = true
    @Volatile private var failed: String? = null
    private val feeder: Thread

    init {
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), rate / 10 * 4))
            .build()
        if (!track.setPreferredDevice(output)) { track.release(); throw IOException("Android won't play through the USB sound card") }
        track.play()
        began = System.nanoTime()
        feeder = thread(name = "UsbSpeaker") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val chunk = FloatArray(rate / 50)
            while (running) {
                feed.fill(chunk)
                var off = 0
                while (running && off < chunk.size) {
                    val n = track.write(chunk, off, chunk.size - off, AudioTrack.WRITE_BLOCKING)
                    if (n < 0) { if (running) failed = "The sound output stopped ($n)"; return@thread }
                    off += n
                }
            }
        }
    }

    /** Throws if the output has stopped, or Android is playing it anywhere but the USB sound card. */
    fun check() {
        failed?.let { throw IOException(it) }
        // Just opened, it may not be on its way to the USB sound card yet.
        val on = track.routedDevice
        if (on == null || !AudioModemLink.isUsb(on)) {
            if (System.nanoTime() - began > SETTLE_NS) throw IOException("the sound was going somewhere other than the USB sound card")
        }
    }

    val onUsb get() = track.routedDevice?.let(AudioModemLink::isUsb) == true

    /** The frame now coming out, or null if Android can't say. */
    fun played(): Long? {
        val stamp = AudioTimestamp()
        if (!track.getTimestamp(stamp) || stamp.nanoTime <= began) return null
        val age = System.nanoTime() - stamp.nanoTime
        return if (age > STALE_NS) null else stamp.framePosition + age * rate / 1_000_000_000
    }

    /** The frame Android last took to play: ahead of [played], but every phone has it. */
    fun handedOver(): Long = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    fun close() {
        running = false
        runCatching { track.pause(); track.flush() }
        runCatching { feeder.join(500) }
        track.release()
    }

    private companion object {
        const val SETTLE_NS = 2_000_000_000L
        const val STALE_NS = 1_000_000_000L
    }
}
