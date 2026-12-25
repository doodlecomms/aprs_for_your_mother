package app.aprstext.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import java.util.UUID

/** A byte pipe to the radio. Both kinds deliver the radio's protocol as GAIA frames, so one decoder serves both. */
interface Transport {
    val description: String
    suspend fun open()
    /** Reads until the link closes (returns) or fails (throws), handing over chunks as they arrive. */
    suspend fun readLoop(onBytes: (ByteArray, Int) -> Unit)
    fun write(b: ByteArray)
    fun close()
}

/** Bluetooth Classic serial port (RFCOMM). */
@SuppressLint("MissingPermission")
class ClassicTransport(private val device: BluetoothDevice, private val channel: Int) : Transport {
    private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    override val description get() = "Bluetooth Classic" + if (channel > 0) " channel $channel" else ""

    override suspend fun open() = withContext(Dispatchers.IO) {
        val s = RadioLink.open(device, channel)
        socket = s
        out = s.outputStream
    }

    override suspend fun readLoop(onBytes: (ByteArray, Int) -> Unit) = withContext(Dispatchers.IO) {
        val input = socket?.inputStream ?: return@withContext
        val buf = ByteArray(1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            onBytes(buf, n)
        }
    }

    @Synchronized override fun write(b: ByteArray) {
        val o = out ?: throw java.io.IOException("Not connected")
        o.write(b)
        o.flush()
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
        out = null
    }
}

/**
 * Bluetooth Low Energy. KISS mode uses the BLE KISS service (as in APRSdroid's BLE builds and hessu's
 * BLE-KISS spec); the radio's own protocol uses BTECH's control service, one message per write/notification.
 */
@SuppressLint("MissingPermission")
class BleTransport(private val ctx: Context, private val device: BluetoothDevice, private val benshi: Boolean) : Transport {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var mtu = 23
    /** Largest piece per write, and which BLE layout the TNC turned out to use (for the description and diagnostics). */
    private var chunk = 20
    private var layout = ""
    private val events = Channel<Any>(Channel.UNLIMITED)
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private val writeDone = Channel<Int>(Channel.CONFLATED)
    private var closed = CompletableDeferred<String>()
    override val description get() = "Bluetooth LE (" + (if (benshi) "radio protocol" else "KISS" + (if (layout.isNotEmpty()) ", $layout" else "")) + ", MTU $mtu)"

    private object Connected
    private object Discovered
    private data class Mtu(val value: Int)
    private object DescriptorWritten

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) events.trySend(Connected)
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val why = if (status == 0) "disconnected" else "disconnected (GATT status $status)"
                events.trySend(IllegalStateException(why))
                closed.complete(why)
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { events.trySend(Discovered) }
        override fun onMtuChanged(g: BluetoothGatt, value: Int, status: Int) { events.trySend(Mtu(value)) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { events.trySend(DescriptorWritten) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeDone.trySend(status) }
        @Deprecated("Needed below Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") c.value?.let { incoming.trySend(it.copyOf()) }
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(value.copyOf())
        }
    }

    private suspend inline fun <reified T> await(ms: Long): T = withTimeout(ms) {
        while (true) {
            val e = events.receive()
            if (e is Exception) throw e
            if (e is T) return@withTimeout e
        }
        @Suppress("UNREACHABLE_CODE") throw IllegalStateException()
    }

    override suspend fun open() {
        val g = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE) ?: throw IllegalStateException("BLE not available")
        gatt = g
        try {
            await<Connected>(20_000)
            g.discoverServices()
            await<Discovered>(15_000)
            g.requestMtu(247)
            mtu = withTimeoutOrNull(5_000) { await<Mtu>(5_000).value } ?: 23
            val notify: BluetoothGattCharacteristic
            if (benshi) {
                val service = g.getService(BENSHI_SERVICE) ?: throw IllegalStateException(
                    "The radio has no radio-protocol BLE service. Services: " + g.services.joinToString { it.uuid.toString().take(8) })
                writeChar = service.getCharacteristic(BENSHI_WRITE) ?: throw IllegalStateException("BLE write characteristic missing")
                notify = service.getCharacteristic(BENSHI_NOTIFY) ?: throw IllegalStateException("BLE notify characteristic missing")
                chunk = mtu - 3
            } else {
                val (w, n) = findKiss(g)
                writeChar = w; notify = n
            }
            g.setCharacteristicNotification(notify, true)
            val cccd = notify.getDescriptor(CCCD)
            if (cccd != null) {
                val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(cccd, value)
                else @Suppress("DEPRECATION") { cccd.value = value; g.writeDescriptor(cccd) }
                await<DescriptorWritten>(5_000)
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    /**
     * The KISS TNC's write and notify characteristics. BLE TNCs use one of a few layouts, tried in order: the BLE-KISS
     * service (Mobilinkd TNC4, UV-PRO family in KISS mode), Nordic UART (many TNCs and trackers), the FFE0/FFE1 serial
     * module (Radtel RT-950 Pro with Ferrite firmware: one characteristic both ways, 20-byte writes), and finally any
     * service with something that notifies and something that accepts writes.
     */
    private fun findKiss(g: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic> {
        fun props(c: BluetoothGattCharacteristic, mask: Int) = c.properties and mask != 0
        val canWrite = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        val canNotify = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
        for ((name, ids) in listOf(
            "BLE-KISS" to Triple(KISS_SERVICE, KISS_TX, KISS_RX),
            "Nordic UART" to Triple(NUS_SERVICE, NUS_WRITE, NUS_NOTIFY),
            "FFE0 serial" to Triple(FFE0_SERVICE, FFE1_CHAR, FFE1_CHAR),
        )) {
            val svc = g.getService(ids.first) ?: continue
            val w = svc.getCharacteristic(ids.second) ?: continue
            val n = svc.getCharacteristic(ids.third) ?: continue
            layout = name
            // The FFE0/FFE1 serial modules take 20 bytes per write whatever the MTU says.
            chunk = if (ids.first == FFE0_SERVICE) 20 else mtu - 3
            return w to n
        }
        // Unknown layout: a service (not the standard GAP/GATT/device-info ones) with a notify and a write characteristic.
        val standard = setOf("1800", "1801", "180a", "180f")
        for (svc in g.services) {
            if (svc.uuid.toString().substring(4, 8) in standard) continue
            val n = svc.characteristics.firstOrNull { props(it, canNotify) } ?: continue
            val w = svc.characteristics.firstOrNull { props(it, canWrite) } ?: continue
            layout = "service " + svc.uuid.toString().take(8); chunk = 20
            return w to n
        }
        throw IllegalStateException("No KISS TNC found over Bluetooth LE. Services: " + g.services.joinToString { it.uuid.toString().take(8) })
    }

    override suspend fun readLoop(onBytes: (ByteArray, Int) -> Unit) {
        while (!closed.isCompleted) {
            val chunk = withTimeoutOrNull(1000) { incoming.receive() } ?: continue
            // The radio protocol arrives as bare messages over BLE; frame them like the serial port does.
            val b = if (benshi) com.michael.aprs.core.Benshi.wrap(chunk) else chunk
            onBytes(b, b.size)
        }
        throw java.io.IOException("BLE " + closed.await())
    }

    @Synchronized override fun write(b: ByteArray) {
        val g = gatt ?: throw java.io.IOException("Not connected")
        val c = writeChar ?: throw java.io.IOException("Not connected")
        // Radio protocol: strip the 4-byte GAIA header, BLE carries the bare message. KISS: split to the MTU.
        val payloads = if (benshi) listOf(b.copyOfRange(4, b.size)) else b.toList().chunked(chunk.coerceAtLeast(20)).map { it.toByteArray() }
        for (p in payloads) {
            val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            val ok = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, p, type) == BluetoothGatt.GATT_SUCCESS
            else @Suppress("DEPRECATION") run { c.writeType = type; c.value = p; g.writeCharacteristic(c) }
            if (!ok) throw java.io.IOException("BLE write refused")
            // One GATT operation at a time: wait for the write to complete.
            if (type == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) runBlocking { withTimeoutOrNull(3000) { writeDone.receive() } }
        }
    }

    override fun close() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        closed.complete("closed")
    }

    companion object {
        val BENSHI_SERVICE: UUID = UUID.fromString("00001100-d102-11e1-9b23-00025b00a5a5")
        val BENSHI_WRITE: UUID = UUID.fromString("00001101-d102-11e1-9b23-00025b00a5a5")
        val BENSHI_NOTIFY: UUID = UUID.fromString("00001102-d102-11e1-9b23-00025b00a5a5")
        val KISS_SERVICE: UUID = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb")
        val KISS_TX: UUID = UUID.fromString("00000002-ba2a-46c9-ae49-01b0961f68bb")
        val KISS_RX: UUID = UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        // Nordic UART service: the app writes to 6E400002 and gets notifications on 6E400003.
        val NUS_SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_WRITE: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_NOTIFY: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        // The common BLE serial module (HM-10 style): one characteristic FFE1 for both directions.
        val FFE0_SERVICE: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val FFE1_CHAR: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    }
}
