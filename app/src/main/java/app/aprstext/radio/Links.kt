package app.aprstext.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.michael.aprs.core.Ax25Frame
import com.michael.aprs.core.Benshi
import com.michael.aprs.core.Kiss
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

fun ByteArray.hex(max: Int = 256) = take(max).joinToString(" ") { "%02X".format(it) } + if (size > max) " …" else ""

/** How the radio is carrying packets on this link. */
enum class RadioMode { UNKNOWN, KISS, BENSHI }

/**
 * Link to a radio over Bluetooth Classic or LE. In KISS mode only packets go back and forth. With the radio's
 * KISS TNC off we speak its own protocol: packets travel as HT_SEND_DATA / DATA_RXD, and [request] asks the
 * radio for its settings, channels, battery and GPS.
 */
@SuppressLint("MissingPermission")
class RadioLink(
    private val transport: Transport,
    /** Speak the radio's own protocol (KISS TNC off). In KISS mode we send nothing but packets. */
    private val benshi: Boolean,
    private val onFrame: (Ax25Frame) -> Unit,
    private val onInfo: (String) -> Unit,
    /** Radio-protocol events other than received packets: (event type, payload after the type byte). */
    private val onEvent: (Int, ByteArray) -> Unit = { _, _ -> },
    /** Radio protocol: the channel to send packets on (HTCommander uses the current channel), or null for none. */
    private val txChannel: () -> Int? = { null },
    /** Radio protocol: true while the radio hears a signal or is transmitting, so we wait before sending. */
    private val channelBusy: () -> Boolean = { false },
    /** Radio protocol: false while the radio isn't on the right frequency; a packet already waiting is then dropped. */
    private val onFrequency: () -> Boolean = { true },
) : RfLink {
    /** Packets waiting to go out in radio-protocol mode, sent one at a time with each piece confirmed. */
    private val outbox = kotlinx.coroutines.channels.Channel<Pair<ByteArray, (Boolean) -> Unit>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    @Volatile var mode = if (benshi) RadioMode.BENSHI else RadioMode.KISS
        private set
    /** First bytes received, for the diagnostics report. */
    val firstBytes = java.io.ByteArrayOutputStream()
    @Volatile override var connected = false
        private set
    /** Set when the app closes the link itself (diagnostics, settings change), so it isn't reported as a drop. */
    @Volatile private var closedByApp = false
    private val pending = java.util.concurrent.ConcurrentHashMap<Int, kotlinx.coroutines.CompletableDeferred<Benshi.Msg>>()
    private val requestLock = kotlinx.coroutines.sync.Mutex()

    /** Connects and reads until the link drops (returns normally) or fails (throws). [onReady] runs once connected. */
    suspend fun run(onReady: suspend () -> Unit = {}) = withContext(Dispatchers.IO) {
        transport.open()
        connected = true
        onInfo("Connected over ${transport.description}")
        val since = System.currentTimeMillis()
        var total = 0L
        val kiss = Kiss.Decoder()
        val gaia = Benshi.Decoder()
        val joiner = Benshi.Reassembler()
        // Stopped in finally: otherwise this run would never return when the link drops.
        val sender = if (benshi) launch { sendLoop() } else null
        val ready = launch {
            // The UV-PRO drops a KISS link that receives anything but KISS frames, so only talk its protocol when asked to.
            if (benshi) write(Benshi.frame(Benshi.REGISTER_NOTIFICATION, byteArrayOf(Benshi.EVENT_HT_STATUS_CHANGED.toByte())))
            onReady()
        }
        try {
            transport.readLoop { buf, n ->
                total += n
                if (firstBytes.size() < 256) firstBytes.write(buf, 0, minOf(n, 256 - firstBytes.size()))
                if (!benshi) {
                    for (f in kiss.feed(buf, n)) {
                        if (f.isEmpty() || f[0].toInt() and 0x0F != 0) continue
                        val frame = Ax25Frame.decode(f.copyOfRange(1, f.size))
                        if (frame == null) { onInfo("Radio sent a frame that isn't AX.25: ${f.hex(48)}"); continue }
                        onFrame(frame)
                    }
                } else {
                    for (m in gaia.feed(buf, n)) {
                        if (m.group != Benshi.GROUP_BASIC) continue
                        when {
                            m.isReply -> pending.remove(m.command)?.complete(m)
                            m.command == Benshi.EVENT_NOTIFICATION && m.body.isNotEmpty() -> {
                                val type = m.body[0].toInt() and 0xFF
                                if (type == Benshi.EVENT_DATA_RXD) joiner.feed(m.body)?.let { ax ->
                                    Ax25Frame.decode(ax)?.let(onFrame) ?: onInfo("Radio passed on data that isn't AX.25: ${ax.hex(48)}")
                                } else onEvent(type, m.body.copyOfRange(1, m.body.size))
                            }
                        }
                    }
                }
            }
            onInfo((if (closedByApp) "Radio link closed by the app" else "Radio closed the link") +
                " after ${(System.currentTimeMillis() - since) / 1000} s, $total bytes received")
        } catch (e: java.io.IOException) {
            if (closedByApp) { onInfo("Radio link closed by the app after ${(System.currentTimeMillis() - since) / 1000} s"); return@withContext }
            throw java.io.IOException("link closed after ${(System.currentTimeMillis() - since) / 1000} s, $total bytes received (${e.message})")
        } finally {
            ready.cancel()
            sender?.cancel()
            close()
            outbox.close()
            while (true) { val (_, done) = outbox.tryReceive().getOrNull() ?: break; done(false) }
        }
    }

    private fun write(b: ByteArray) = transport.write(b)

    /**
     * Asks the radio something in its own protocol and waits for the reply body (status byte first).
     * Replies carry no sequence number, so requests go one at a time.
     */
    suspend fun request(command: Int, body: ByteArray = ByteArray(0), timeoutMs: Long = 3000): ByteArray? {
        if (!benshi || !connected) return null
        return requestLock.withLock {
            val d = kotlinx.coroutines.CompletableDeferred<Benshi.Msg>()
            pending[command] = d
            try {
                withContext(Dispatchers.IO) { write(Benshi.frame(command, body)) }
                withTimeoutOrNull(timeoutMs) { d.await() }?.body
            } finally {
                pending.remove(command)
            }
        }
    }

    /** Sends a packet in the radio's mode. */
    override fun send(frame: Ax25Frame, done: (Boolean) -> Unit) {
        if (!connected) { done(false); return }
        val ax = frame.encode()
        if (mode == RadioMode.BENSHI) { if (outbox.trySend(ax to done).isFailure) done(false) }
        else done(runCatching { write(Kiss.encode(ax)) }.isSuccess)
    }

    /** Logged once per connection: the radio's odd "incorrect state" answer. */
    @Volatile private var toldAboutStatus = false

    /**
     * Radio protocol, the way HTCommander does it: waits (up to 10 s) for a clear channel, then sends every piece in
     * turn, each after the radio's reply to the one before. The reply's status is ignored: the UV-PRO (firmware 150)
     * answers INCORRECT_STATE (6) yet transmits the packet, and stopping on it sent half packets. Only no answer at
     * all stops a packet. Whether it really got out shows when a digipeater repeats it.
     */
    private suspend fun sendLoop() {
        for ((ax, done) in outbox) {
            var ok = true
            var waited = 0
            while (channelBusy() && waited < 10_000) { kotlinx.coroutines.delay(200); waited += 200 }
            if (!onFrequency()) { done(false); continue }
            val ch = txChannel()
            for (body in Benshi.dataFragments(ax, ch)) {
                val st = request(Benshi.HT_SEND_DATA, body)?.firstOrNull()?.toInt()
                if (st == null) { onInfo("Radio didn't answer while sending a packet"); ok = false; break }
                if (st != 0 && !toldAboutStatus) {
                    toldAboutStatus = true
                    onInfo("Radio answers ${Benshi.statusName(st)} when sending (channel ${ch?.plus(1) ?: "not given"}); " +
                        "it still transmits, so the app carries on. A digipeater repeating you confirms it.")
                }
            }
            done(ok)
        }
    }

    override fun close() {
        closedByApp = connected || closedByApp
        connected = false
        transport.close()
        pending.values.forEach { it.cancel() }
    }

    companion object {
        /** Serial-port service first (the normal TNC way), then the raw channel fallbacks some phones need. */
        fun open(device: BluetoothDevice, channel: Int): BluetoothSocket {
            val attempts = mutableListOf<() -> BluetoothSocket>()
            if (channel > 0) {
                attempts += { rawChannel(device, channel) }
            } else {
                attempts += { device.createRfcommSocketToServiceRecord(SPP_UUID) }
                attempts += { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) }
                attempts += { rawChannel(device, 1) }
            }
            var last: Exception? = null
            for (a in attempts) {
                val s = try { a() } catch (e: Exception) { last = e; continue }
                try {
                    s.connect()
                    return s
                } catch (e: Exception) {
                    last = e
                    runCatching { s.close() }
                }
            }
            throw last ?: IllegalStateException("Could not connect")
        }

        fun rawChannel(device: BluetoothDevice, ch: Int): BluetoothSocket =
            device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, ch) as BluetoothSocket
    }
}
