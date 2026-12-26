package app.aprstext.radio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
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
 * The 1200-baud modem over a DigiRig's sound card. Based on APRS++'s AudioModemLink, with five changes:
 *  - It only ever uses a USB sound card. APRS++ falls back to the phone's own speaker and microphone.
 *  - The sound output stays open between packets ([UsbSpeaker]), instead of being opened for each one.
 *  - With a DigiRig Lite, it stops listening just before it keys and starts again right after it un-keys.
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
    /** The sound input is closed for a transmission. */
    @Volatile private var paused = false
    private val queue = Channel<Pair<FloatArray, (Boolean) -> Unit>>(Channel.UNLIMITED)
    @Volatile private var demod: AfskDemodulator? = null
    /** Input level 0 to 1, for the meter. */
    val level get() = demod?.level ?: 0f
    private val modulator by lazy { AfskModulator(RATE, txLevel) }

    suspend fun run(onReady: () -> Unit) = withContext(Dispatchers.IO) {
        val input = usb(ctx, true) ?: throw IOException("Android doesn't show a USB sound input")
        val output = usb(ctx, false) ?: throw IOException("Android doesn't show a USB sound output")
        val speaker = UsbSpeaker(output, RATE)
        try { listen(input, speaker, onReady) } finally { speaker.close() }
    }

    private suspend fun listen(input: AudioDeviceInfo, speaker: UsbSpeaker, onReady: () -> Unit) {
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
                val tx = launch { transmitLoop(speaker, rec) }
                val shorts = ShortArray(2048)
                val floats = FloatArray(2048)
                while (running && isActive) {
                    if (paused) { delay(5); continue }
                    val n = rec.read(shorts, 0, shorts.size)
                    if (paused) continue
                    if (n < 0) throw IOException("The sound input stopped ($n)")
                    if (rec.routedDevice?.let { !isUsb(it) } == true) throw IOException("The USB sound input went away")
                    speaker.check()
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

    private suspend fun transmitLoop(speaker: UsbSpeaker, rec: AudioRecord) {
        for ((audio, done) in queue) {
            var ok = false
            try {
                // Listen first: up to 10 s for a quiet channel, then a random moment so two stations don't start together.
                var waited = 0
                while (demod?.busy == true && waited < 10_000) { delay(100); waited += 100 }
                delay((0..300).random().toLong())
                ok = if (port.keysSoundChip) deaf(rec) { play(speaker, audio) } else play(speaker, audio)
            } catch (e: IOException) {
                onInfo("Not sent: ${e.message}")
            } finally {
                done(ok)
            }
        }
    }

    /** Runs [send] with the sound input closed. */
    private suspend fun deaf(rec: AudioRecord, send: suspend () -> Boolean): Boolean {
        paused = true
        try {
            rec.stop()
            delay(CLOSE_MS)
            return send()
        } finally {
            // If it doesn't start, the next read fails and the radio reconnects.
            runCatching { rec.startRecording() }
            paused = false
        }
    }

    private suspend fun play(speaker: UsbSpeaker, audio: FloatArray): Boolean {
        speaker.check()
        if (!speaker.onUsb) throw IOException("the USB sound card isn't ready")
        val limit = System.nanoTime() + (audio.size * 1000L / RATE + 3_000) * 1_000_000
        val burst = speaker.feed.start(audio)
        try {
            // Key just before the first tone comes out, not when it's handed over: Android holds it for a moment.
            while (burst.first < 0 || (speaker.played() ?: burst.first) < burst.first - LEAD) {
                speaker.check()
                if (System.nanoTime() > limit) throw IOException("the sound didn't start")
                delay(5)
            }
            port.key(true)
            while (true) {
                delay(10)
                speaker.check()
                if ((speaker.played() ?: 0L) >= burst.end + TAIL) return true
                if (System.nanoTime() > limit) return speaker.handedOver() >= burst.end
            }
        } finally {
            withContext(NonCancellable) {
                speaker.feed.stop(burst)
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
        /** Keyed this long before the first tone, as in APRS++, and for this long after the last. */
        private const val LEAD = RATE * 30 / 1000
        /** Time for Android to close the sound input. */
        private const val CLOSE_MS = 100L
        private const val TAIL = RATE * 30 / 1000

        fun isUsb(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_USB_DEVICE || d.type == AudioDeviceInfo.TYPE_USB_HEADSET

        fun usb(ctx: Context, input: Boolean): AudioDeviceInfo? = ctx.getSystemService(AudioManager::class.java)
            .getDevices(if (input) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS).firstOrNull(::isUsb)
    }
}
