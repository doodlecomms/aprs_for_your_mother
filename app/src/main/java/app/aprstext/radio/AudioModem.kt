package app.aprstext.radio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import com.michael.aprs.core.AfskDemodulator
import com.michael.aprs.core.AfskModulator
import com.michael.aprs.core.Ax25Frame
import io.github.x0rro.xara.DigirigPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Something that carries packets over the radio. */
interface RfLink {
    val connected: Boolean
    /** [done] says whether the radio took the packet; it's called exactly once, on any thread. */
    fun send(frame: Ax25Frame, done: (Boolean) -> Unit)
    fun close()
}

/**
 * The 1200-baud modem over a DigiRig's sound card. Based on APRS++'s AudioModemLink, with three changes:
 *  - It only ever uses a USB sound card. APRS++ falls back to the phone's own speaker and microphone.
 *  - It un-keys when Android says the last sample has been played, instead of after a fixed time, which could cut
 *    off the end of a packet.
 *  - It reports whether each packet was really played.
 */
@SuppressLint("MissingPermission")
class AudioModemLink(
    private val ctx: Context,
    private val port: DigirigPort,
    private val txDelayMs: Int,
    private val txLevel: Float,
    private val onFrame: (Ax25Frame) -> Unit,
    private val onInfo: (String) -> Unit,
) : RfLink {
    @Volatile override var connected = false
        private set
    @Volatile private var running = true
    private val queue = Channel<Pair<FloatArray, (Boolean) -> Unit>>(Channel.UNLIMITED)
    @Volatile private var demod: AfskDemodulator? = null
    /** Input level 0 to 1, for the meter. */
    val level get() = demod?.level ?: 0f
    private val modulator by lazy { AfskModulator(RATE, txLevel) }

    suspend fun run(onReady: () -> Unit) = withContext(Dispatchers.IO) {
        val input = usb(ctx, true) ?: throw IOException("Android doesn't show a USB sound input")
        val output = usb(ctx, false) ?: throw IOException("Android doesn't show a USB sound output")
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IOException("Can't open the sound input. Is the microphone permission on?") }
        try {
            rec.preferredDevice = input
            val d = AfskDemodulator(RATE) { bytes -> Ax25Frame.decode(bytes)?.let(onFrame) }
            demod = d
            rec.startRecording()
            connected = true
            onReady()
            coroutineScope {
                val tx = launch { transmitLoop(output) }
                val shorts = ShortArray(2048)
                val floats = FloatArray(2048)
                while (running && isActive) {
                    val n = rec.read(shorts, 0, shorts.size)
                    if (n < 0) throw IOException("The sound input stopped ($n)")
                    if (rec.routedDevice?.let { !isUsb(it) } == true) throw IOException("The USB sound input went away")
                    for (i in 0 until n) floats[i] = shorts[i] / 32768f
                    d.feed(floats, n)
                }
                tx.cancel()
            }
        } finally {
            connected = false
            runCatching { rec.stop() }
            rec.release()
            queue.close()
            while (true) { val (_, done) = queue.tryReceive().getOrNull() ?: break; done(false) }
        }
    }

    private suspend fun transmitLoop(output: AudioDeviceInfo) {
        for ((audio, done) in queue) {
            var ok = false
            try {
                // Listen first: up to 10 s for a quiet channel, then a random moment so two stations don't start together.
                var waited = 0
                while (demod?.busy == true && waited < 10_000) { delay(100); waited += 100 }
                delay((0..300).random().toLong())
                ok = play(output, audio)
            } catch (e: IOException) {
                onInfo("Not sent: ${e.message}")
            } finally {
                done(ok)
            }
        }
    }

    private suspend fun play(output: AudioDeviceInfo, audio: FloatArray): Boolean {
        // A little silence at each end: time to check where the sound is going, and for a slow USB buffer to drain.
        val data = FloatArray(LEAD + audio.size + TAIL).also { audio.copyInto(it, LEAD) }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(data.size * 4)
            .build()
        try {
            if (!track.setPreferredDevice(output)) throw IOException("Android won't play through the USB sound card")
            if (track.write(data, 0, data.size, AudioTrack.WRITE_BLOCKING) != data.size) throw IOException("the sound didn't load")
            port.key(true)
            track.play()
            val started = System.nanoTime()
            val limit = data.size * 1000L / RATE + 1_500
            val stamp = AudioTimestamp()
            while (true) {
                delay(10)
                if (track.routedDevice?.let { !isUsb(it) } == true) throw IOException("the sound was going somewhere other than the USB sound card")
                val ms = (System.nanoTime() - started) / 1_000_000
                val played = if (track.getTimestamp(stamp) && stamp.nanoTime > started)
                    stamp.framePosition + (System.nanoTime() - stamp.nanoTime) * RATE / 1_000_000_000 else 0L
                // The packet has ended once we're into the silence after it.
                if (played >= LEAD + audio.size + TAIL / 4) return true
                if (ms > limit) return track.playbackHeadPosition >= LEAD + audio.size
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { track.pause(); track.flush() }
                track.release()
                if (!port.unkey()) onInfo("The radio may still be transmitting: couldn't un-key it. Unplug the cable or switch the radio off.")
            }
        }
    }

    override fun send(frame: Ax25Frame, done: (Boolean) -> Unit) {
        if (!connected || queue.trySend(modulator.modulate(frame.encode(), txDelayMs) to done).isFailure) done(false)
    }

    override fun close() { running = false }

    companion object {
        const val RATE = 48_000
        private const val LEAD = RATE * 80 / 1000
        private const val TAIL = RATE * 120 / 1000

        fun isUsb(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_USB_DEVICE || d.type == AudioDeviceInfo.TYPE_USB_HEADSET

        fun usb(ctx: Context, input: Boolean): AudioDeviceInfo? = ctx.getSystemService(AudioManager::class.java)
            .getDevices(if (input) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS).firstOrNull(::isUsb)
    }
}
