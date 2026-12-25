package app.aprstext.radio

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.aprstext.data.Config
import app.aprstext.data.Db
import app.aprstext.data.Preset
import app.aprstext.data.RadioKind
import app.aprstext.data.RoomStore
import app.aprstext.data.Settings
import com.michael.aprs.core.Aprs
import com.michael.aprs.core.Ax25Frame
import com.michael.aprs.core.Benshi
import com.michael.aprs.core.BenshiTune
import com.michael.aprs.core.BssInfo
import com.michael.aprs.core.Calls
import com.michael.aprs.core.DevInfo
import com.michael.aprs.core.DigiRelay
import com.michael.aprs.core.Digipeater
import com.michael.aprs.core.Messenger
import com.michael.aprs.core.Msg
import com.michael.aprs.core.MsgState
import com.michael.aprs.core.Outgoing
import com.michael.aprs.core.Provenance
import com.michael.aprs.core.RadioChannel
import com.michael.aprs.core.RadioSettings
import com.michael.aprs.core.RadioStatus
import com.michael.aprs.core.SmsGateway
import io.github.x0rro.xara.DigirigPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

enum class Link { OFF, CONNECTING, READY, PROBLEM }

/** [text] is one short line for the user. */
data class Status(val link: Link = Link.OFF, val text: String = "Radio off")

/**
 * What the UV-Pro says about itself. [current] is the channel it's on, as read. [taken] is what fills the channel this
 * app wanted, until the user says to replace it or picks another.
 */
data class UvPro(
    val dev: DevInfo? = null,
    val settings: RadioSettings? = null,
    val status: RadioStatus? = null,
    val beacon: BssInfo? = null,
    val battery: Int? = null,
    val current: ByteArray? = null,
    val taken: RadioChannel? = null,
) {
    val channel get() = settings?.channelA
    val hz get() = current?.let { RadioChannel.parse(it) }?.let { c -> c.rxHz.takeIf { it == c.txHz } }
}

/** Runs the radio link and joins it to the messenger, the database and the digipeater. There is no internet code here. */
@OptIn(ExperimentalCoroutinesApi::class)
class Engine private constructor(private val ctx: Context) {
    val settings = Settings(ctx)
    val config get() = settings.config.value
    val dao = Db.open(ctx).dao()
    val stations = app.aprstext.data.Stations(ctx)
    private val store = RoomStore(dao, settings)
    private val messenger = Messenger(store, { config.call }, blocked = { config.blocked })
    private val relay = DigiRelay()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Everything that touches the messenger runs here, one thing at a time. */
    private val desk = Dispatchers.IO.limitedParallelism(1)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private val _uvpro = MutableStateFlow<UvPro?>(null)
    val uvpro: StateFlow<UvPro?> = _uvpro
    private val _relayed = MutableStateFlow(0)
    /** Packets repeated for others since connecting. */
    val relayed: StateFlow<Int> = _relayed
    private val _clash = MutableStateFlow(false)
    /** Another station has been heard using our exact call sign and number. */
    val clash: StateFlow<Boolean> = _clash
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    @Volatile private var link: RfLink? = null
    @Volatile private var port: DigirigPort? = null
    /** Null while the radio is known to be on the chosen frequency, or can't tell us; otherwise why it isn't. */
    @Volatile private var offFrequency: String? = null
    private val tuneLock = Mutex()
    private var job: Job? = null

    /** The conversation on screen, which needs no notification. */
    @Volatile var openPeer: String? = null
    var onIncoming: (Msg) -> Unit = {}

    val inputLevel get() = (link as? AudioModemLink)?.level ?: 0f
    val demo get() = config.kind == RadioKind.DEMO

    fun say(text: String) {
        Log.i(TAG, text)
        val t = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date())
        synchronized(this) { _log.value = (_log.value + "$t  $text").takeLast(200) }
    }

    // --- Connecting -----------------------------------------------------------

    /** Called by the service, which keeps the app running while the radio is connected. */
    @Synchronized fun start() {
        if (job?.isActive == true) return
        _relayed.value = 0
        job = scope.launch {
            withContext(desk) { messenger.expire(System.currentTimeMillis()) }
            launch { while (isActive) { runCatching { pump() }.onFailure { if (it is CancellationException) throw it; say("Queue: $it") }; delay(1000) } }
            var wait = 5_000L
            while (isActive) {
                _status.value = Status(Link.CONNECTING, "Connecting…")
                val began = System.currentTimeMillis()
                var why = "The radio disconnected"
                try {
                    when (config.kind) {
                        RadioKind.UVPRO -> runBluetooth(config)
                        RadioKind.DIGIRIG -> runDigirig(config)
                        RadioKind.DEMO -> runDemo()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    why = e.message ?: e.javaClass.simpleName
                } finally {
                    link = null
                    withContext(kotlinx.coroutines.NonCancellable + desk) { messenger.linkLost() }
                }
                say(why)
                wait = if (System.currentTimeMillis() - began > 60_000) 5_000 else minOf(wait * 2, 60_000)
                _status.value = Status(Link.PROBLEM, "$why. Trying again in ${wait / 1000} s")
                delay(wait)
            }
        }
    }

    @Synchronized fun stop() {
        job?.cancel(); job = null
        link?.close(); link = null
        _uvpro.value = null
        _status.value = Status()
    }

    private suspend fun runDemo() {
        offFrequency = null
        val l = DemoLink(scope, ::heard)
        link = l
        _status.value = Status(Link.READY, "Pretend radio (nothing is transmitted)")
        try { while (l.connected) delay(1000) } finally {
            l.close()
            // Texts typed to the pretend radio must never go out on a real one later.
            withContext(kotlinx.coroutines.NonCancellable + desk) { store.waiting().forEach { messenger.stop(it.id) } }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runBluetooth(c: Config) {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: throw IOException("This phone has no Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")
        if (c.btAddress.isBlank()) throw IOException("No radio chosen")
        val device = adapter.getRemoteDevice(c.btAddress)
        val own = !c.kiss
        _uvpro.value = null
        offFrequency = if (own) "Reading the radio…" else null
        val l = RadioLink(
            if (c.ble) BleTransport(ctx, device, own) else ClassicTransport(device, 0), own, ::heard, ::say, ::uvproEvent,
            txChannel = { _uvpro.value?.channel },
            channelBusy = { _uvpro.value?.status?.let { (it.rssi ?: 0) > 0 || it.inTx || it.inRx } ?: false },
            onFrequency = { offFrequency == null },
        )
        link = l
        try {
            l.run {
                if (own) uvproSession(l) else _status.value = Status(Link.READY, "${c.btName} · set it to ${config.current.mhz} yourself")
            }
        } finally {
            l.close()
            _uvpro.value = null
        }
    }

    private suspend fun runDigirig(c: Config) {
        offFrequency = null
        val cat = c.catModel != 0
        val devices = DigirigPort.devices(ctx, cat, c.catPtt)
        if (devices.isEmpty()) throw IOException(if (cat && c.catPtt) "Plug the radio into the phone" else "Plug the DigiRig into the phone")
        for (d in devices) if (!askUsb(d)) throw IOException("Android's USB permission was refused")
        val p = withContext(Dispatchers.IO) { DigirigPort.open(ctx, c.catModel.takeIf { cat }, c.catBaud, c.catPtt) }
        port = p
        val l = AudioModemLink(ctx, p, c.txDelayMs, c.txLevel, ::heard, ::say)
        val unplugged = object : BroadcastReceiver() {
            override fun onReceive(x: Context, i: Intent) {
                val d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                if (devices.any { it.deviceId == d?.deviceId }) { DigirigPort.unplugged(); l.close() }
            }
        }
        ContextCompat.registerReceiver(ctx, unplugged, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            say("${p.name} open")
            if (cat && c.autoTune) tuneCat(p, config.current)
            link = l
            l.run { showDigirig() }
        } finally {
            l.close()
            port = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { p.close() }
            runCatching { ctx.unregisterReceiver(unplugged) }
        }
    }

    private fun showDigirig() {
        val p = port ?: return
        val off = offFrequency
        _status.value = when {
            off != null -> Status(Link.PROBLEM, off)
            p.canTune && config.autoTune -> Status(Link.READY, "${p.name} · ${config.current.title}")
            else -> Status(Link.READY, "${p.name} · set the radio to ${config.current.mhz} yourself")
        }
    }

    private suspend fun askUsb(d: UsbDevice): Boolean {
        val um = ctx.getSystemService(UsbManager::class.java)
        if (um.hasPermission(d)) return true
        _status.value = Status(Link.CONNECTING, "Waiting for USB permission…")
        return suspendCancellableCoroutine { cont ->
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    runCatching { ctx.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                }
            }
            ContextCompat.registerReceiver(ctx, r, IntentFilter(ACTION_USB), ContextCompat.RECEIVER_NOT_EXPORTED)
            cont.invokeOnCancellation { runCatching { ctx.unregisterReceiver(r) } }
            um.requestPermission(d, PendingIntent.getBroadcast(ctx, 0, Intent(ACTION_USB).setPackage(ctx.packageName), PendingIntent.FLAG_MUTABLE))
        }
    }

    // --- Frequency --------------------------------------------------------------

    fun choosePreset(i: Int) {
        settings.update { it.copy(preset = i) }
        retune()
    }

    /** Applies the chosen frequency to the connected radio, if the app can set it. */
    fun retune() { scope.launch {
        val l = link ?: return@launch
        val p = port
        when {
            l is RadioLink && !config.kiss -> tuneUvPro(l, config.current)
            l is RadioLink -> _status.value = Status(Link.READY, "${config.btName} · set it to ${config.current.mhz} yourself")
            p != null -> { if (p.canTune && config.autoTune) withContext(Dispatchers.IO) { tuneCat(p, config.current) }; showDigirig() }
        }
    } }

    private fun mhz(hz: Long?) = if (hz == null || hz == 0L) "another channel" else String.format(Locale.US, "%.3f", hz / 1e6)

    private fun tuneCat(p: DigirigPort, want: Preset) {
        offFrequency = "Tuning…"
        offFrequency = try {
            val got = p.tune(want.hz)
            if (kotlin.math.abs(got - want.hz) <= 100) null else "The radio is on ${mhz(got)}, not ${want.mhz}"
        } catch (e: Exception) { "The radio couldn't be tuned: ${e.message}" }
        say(offFrequency ?: "Radio set to ${want.mhz} MHz")
    }

    private fun data(b: ByteArray?) = b?.takeIf { it.isNotEmpty() && it[0].toInt() == 0 }?.copyOfRange(1, b.size)

    private suspend fun uvproSession(l: RadioLink) {
        suspend fun ask(cmd: Int, body: ByteArray = ByteArray(0)) = data(l.request(cmd, body))
        val dev = ask(Benshi.GET_DEV_INFO, Benshi.DEV_INFO_BODY)?.let(DevInfo::parse)
            ?: throw IOException("The radio didn't answer. Turn its KISS TNC off, and close other apps that use it").also { l.close() }
        _uvpro.value = UvPro(
            dev, ask(Benshi.READ_SETTINGS)?.let(RadioSettings::parse), ask(Benshi.GET_HT_STATUS)?.let(RadioStatus::parse),
            ask(Benshi.READ_BSS_SETTINGS, Benshi.BSS_BODY)?.let(BssInfo::parse), battery(l),
        )
        say("UV-Pro: firmware ${dev.softVer}, ${dev.regionCount} groups of ${dev.channelCount} channels")
        recheckUvPro(l)
        tuneUvPro(l, config.current)
        var n = 0
        while (l.connected) {
            // Turning the knob or changing channel group on the radio isn't always reported, so look again.
            withTimeoutOrNull(10_000) { moved.receive() }
            recheckUvPro(l)
            if (++n % 6 == 0) battery(l)?.let { b -> _uvpro.update { it?.copy(battery = b) } }
        }
    }

    private val moved = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    private fun memory(l: RadioLink) = UvProChannel { command, body, wait -> l.request(command, body, wait) }

    /** Reads which channel the radio is on, and that channel's frequency, afresh. */
    private suspend fun recheckUvPro(l: RadioLink) = tuneLock.withLock { if (lookAt(l)) checkUvPro() }

    private suspend fun lookAt(l: RadioLink): Boolean {
        val m = memory(l)
        val st = m.status() ?: return false
        val s = m.settings() ?: return false
        val ch = m.read(s.channelA) ?: return false
        _uvpro.update { it?.copy(settings = s, status = st, current = ch) }
        return true
    }

    private suspend fun battery(l: RadioLink): Int? = data(l.request(Benshi.READ_STATUS, Benshi.BATTERY_PERCENT_BODY))?.getOrNull(2)?.let { it.toInt() and 0xFF }

    /** Why the last attempt to set the UV-Pro failed, shown until it is on the right frequency. */
    @Volatile private var tuneProblem: String? = null

    /** Uses the chosen group and channel even if the radio is on the frequency already; [replace] whatever is there. */
    fun useChannel(replace: Boolean = false) { scope.launch { (link as? RadioLink)?.takeIf { !config.kiss }?.let { tuneUvPro(it, config.current, move = true, replace) } } }

    /**
     * Puts the UV-Pro on the chosen frequency, in the memory channel set aside for this app. A radio that is already on
     * the frequency is left as it is, and a channel holding something else is only replaced when the user says so.
     */
    private suspend fun tuneUvPro(l: RadioLink, want: Preset, move: Boolean = false, replace: Boolean = false) = tuneLock.withLock {
        val u = _uvpro.value ?: return@withLock
        if (u.current == null && !lookAt(l)) return@withLock
        tuneProblem = null
        _uvpro.update { it?.copy(taken = null) }
        if ((move || _uvpro.value?.hz != want.hz) && config.autoTune) {
            offFrequency = "Tuning…"
            _status.value = Status(Link.CONNECTING, "Tuning to ${want.mhz}…")
            val group = config.group.coerceAtMost(maxOf(u.dev?.regionCount ?: 1, 1) - 1)
            val id = config.channel.coerceAtMost(maxOf(u.dev?.channelCount ?: 1, 1) - 1)
            try {
                val presets = config.presets
                val taken = memory(l).use(group, id, want.hz, want.radioName, replace) { raw ->
                    presets.any { BenshiTune.isPlain(raw, it.hz) && RadioChannel.parse(raw)?.name == it.radioName }
                }
                if (taken != null) {
                    tuneProblem = "Group ${group + 1}, channel ${id + 1} is in use. Choose what to do on the Radio page"
                    _uvpro.update { it?.copy(taken = taken) }
                } else say("Radio is on group ${group + 1}, channel ${id + 1}")
            } catch (e: IOException) {
                tuneProblem = e.message
            }
            if (!lookAt(l)) { tuneProblem = tuneProblem ?: "The radio didn't say which channel it's on"; offFrequency = tuneProblem }
        }
        checkUvPro()
    }

    /** Nothing goes out unless the radio is on the chosen frequency: it might be sitting on a voice repeater. */
    private fun checkUvPro() {
        val u = _uvpro.value ?: return
        if (u.current == null) return
        val want = config.current
        val was = _status.value
        if (u.hz == want.hz && u.taken == null) tuneProblem = null
        offFrequency = if (u.hz == want.hz) null else tuneProblem ?: "The radio is on ${mhz(u.hz)}, not ${want.mhz}"
        _status.value = offFrequency?.let { Status(Link.PROBLEM, it) } ?: Status(Link.READY, "UV-Pro · ${want.title}")
        if (_status.value != was && offFrequency != null) say(offFrequency!!)
    }

    private fun uvproEvent(type: Int, d: ByteArray) {
        when (type) {
            Benshi.EVENT_HT_STATUS_CHANGED -> RadioStatus.parse(d)?.let { st ->
                val before = _uvpro.value?.status?.channel
                _uvpro.update { it?.copy(status = st) }
                if (before != null && before != st.channel) moved.trySend(Unit)
            }
            Benshi.EVENT_HT_SETTINGS_CHANGED, Benshi.EVENT_HT_CH_CHANGED -> moved.trySend(Unit)
        }
    }

    // --- Packets ------------------------------------------------------------------

    private fun ready(): RfLink? = link?.takeIf { it.connected && offFrequency == null && Aprs.isValidCall(config.call) }

    private suspend fun pump() = withContext(desk) {
        val l = ready() ?: return@withContext
        val network = config.current.network
        val m = messenger.due(System.currentTimeMillis(), sms = config.current.aprs) ?: return@withContext
        val f = messenger.frame(m, network, config.thirdRepeat)
        l.send(f) { ok -> scope.launch(desk) { messenger.sent(m.id, ok, System.currentTimeMillis(), f.encode()) } }
    }

    private fun heard(f: Ax25Frame) {
        scope.launch(desk) {
            val now = System.currentTimeMillis()
            repeatFor(f, now)
            val h = Provenance.read(f)
            stations.heard(h)
            val r = messenger.receive(h, now)
            r.ack?.let { a -> ready()?.send(Outgoing.ack(a.from ?: config.call, a.to, a.rawId, config.current.network, config.thirdRepeat)) {} }
            if (r.clash && !_clash.value) { _clash.value = true; say("Another station is using ${config.call}") }
            r.fresh?.let { if (it.peer != openPeer && it.peer !in config.muted) onIncoming(it) }
        }
    }

    private fun repeatFor(f: Ax25Frame, now: Long) {
        val mode = Digipeater.mode(config.digipeater)
        if (mode == Digipeater.Mode.OFF) return
        val l = ready() ?: return
        val out = relay.offer(f, config.call, mode, now) ?: return
        l.send(out) { ok -> if (ok) { _relayed.value++; say("Repeated a packet from ${f.source}") } }
    }

    // --- For the screens ------------------------------------------------------------

    /** False if it's empty or too long to send. */
    suspend fun send(peer: String, text: String): Boolean = withContext(desk) { messenger.compose(peer, text, System.currentTimeMillis()) != null }
    fun retry(ms: List<Msg>) { scope.launch(desk) { ms.forEach { messenger.retry(it.id, System.currentTimeMillis()) } } }
    fun cancel(ms: List<Msg>) { scope.launch(desk) { ms.forEach { messenger.stop(it.id) } } }

    /** Asks the SMS gateway for replies that didn't get through. */
    fun checkReplies() { scope.launch(desk) { messenger.compose(SmsGateway.CALL, SmsGateway.FETCH, System.currentTimeMillis()) } }

    /** Saves the call sign. One typed without a number gets the automatic one. */
    fun setCall(typed: String) {
        settings.update { it.copy(call = if ('-' in typed) typed else Calls.withNumber(typed, Calls.AUTO)) }
        _clash.value = false
    }
    fun setNumber(n: Int) = settings.update { it.copy(call = Calls.withNumber(it.call, n)) }.also { _clash.value = false }

    fun block(peer: String, on: Boolean) {
        val k = Calls.blockKey(peer)
        settings.update { it.copy(blocked = if (on) it.blocked + k else it.blocked - k) }
        if (on) scope.launch { dao.markSenderRead(k); dao.markRead(peer) }
    }
    fun mute(peer: String, on: Boolean) = settings.update { it.copy(muted = if (on) it.muted + peer else it.muted - peer) }

    fun markRead(peer: String) { scope.launch { dao.markRead(peer) } }
    fun deleteConversation(peer: String) { scope.launch(desk) { dao.deletePackets(peer); dao.deleteConversation(peer) } }
    /** Saves every key under one name: a person's call sign and cell phone. */
    fun saveContact(keys: List<String>, name: String) { scope.launch { keys.forEach { dao.put(app.aprstext.data.Contact(it, name)) } } }
    fun deleteContact(key: String) { scope.launch { dao.deleteContact(key) } }

    companion object {
        private const val TAG = "AprsText"
        private const val ACTION_USB = "app.aprstext.USB_PERMISSION"
        @SuppressLint("StaticFieldLeak") @Volatile private var instance: Engine? = null
        fun get(ctx: Context): Engine = instance ?: synchronized(this) { instance ?: Engine(ctx.applicationContext).also { instance = it } }
    }
}
