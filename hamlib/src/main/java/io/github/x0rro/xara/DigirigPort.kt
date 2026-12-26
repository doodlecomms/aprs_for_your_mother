package io.github.x0rro.xara

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialProber

/**
 * A DigiRig's keying line, and the radio's CAT when it's on the same cable. Cut down from FieldMail's UsbRadio:
 * Hamlib is called directly, with no local rigctld server, because even a connection inside the phone would need
 * Android's INTERNET permission.
 *
 * Hamlib gets the serial port for CAT only. RTS is switched here on that same port, as FieldMail does.
 *
 * A radio that plugs straight into the phone with its own USB sound card needs no DigiRig: it's keyed over CAT.
 */
class DigirigPort private constructor(private val rig: HamlibRig?, private val serial: Boolean, private val gpio: Cm108Ptt?, private val catPtt: Boolean) {
    val name = when {
        catPtt -> "USB radio"
        gpio == null -> "DigiRig"
        serial -> "DigiRig Lite with a CAT cable"
        else -> "DigiRig Lite"
    }
    val canTune get() = rig != null
    /** Keying goes through the sound chip itself (a DigiRig Lite). Done while the chip is recording, it stops the sound input for about 2 seconds. */
    val keysSoundChip get() = gpio != null
    @Volatile private var keyed = false

    @Synchronized fun key(on: Boolean) {
        if (on) keyed = true
        if (catPtt) {
            // Hamlib reads the radio's transmit state back where it can, so a failed un-key shows up here.
            rig!!.setPtt(on)
            if (!on) keyed = false
            return
        }
        // Both when there are both: an un-key has to reach each line even if the other fails.
        val rts = !serial || RigUsbSerial.setRts(if (on) 1 else 0) == 0
        val pin = gpio?.key(on) ?: true
        if (!rts || !pin) throw java.io.IOException("The $name didn't take the ${if (on) "key" else "un-key"} command")
        if (!on) keyed = false
    }

    /** Un-keys, trying three times. */
    fun unkey(): Boolean {
        for (i in 0 until 3) if (runCatching { key(false) }.isSuccess) return true
        return false
    }

    /** Sets the frequency and FM, and returns the frequency the radio then reports. */
    @Synchronized fun tune(hz: Long): Long {
        val r = rig ?: throw java.io.IOException("No CAT connection")
        r.setFrequency(hz.toDouble())
        // Packet FM where the radio has it (it's what takes the data jack's audio), else plain FM.
        runCatching { r.setMode(PKTFM, 0) }.getOrElse { r.setMode(FM, 0) }
        return Math.round(r.frequency)
    }

    @Synchronized fun close() {
        if (keyed) unkey()
        rig?.close()
        gpio?.close()
        if (serial) RigUsbSerial.close()
    }

    companion object {
        private const val FM = 1L shl 5
        private const val PKTFM = 1L shl 12

        private fun manager(ctx: Context) = ctx.getSystemService(UsbManager::class.java)
        private fun isMobile(d: UsbDevice) = PttLine.isMobile(d.vendorId, d.productId)
        private fun serials(um: UsbManager) = UsbSerialProber.getDefaultProber().findAllDrivers(um).map { it.device }

        /** The USB devices that need permission before [open]. Empty if nothing usable is plugged in. */
        fun devices(ctx: Context, cat: Boolean, catPtt: Boolean): List<UsbDevice> {
            val um = manager(ctx)
            val serial = serials(um)
            if (cat && catPtt) return serial.take(1)
            val chip = Cm108Ptt.find(um)
            val mobile = serial.firstOrNull(::isMobile)
            return when {
                mobile != null -> listOf(mobile)
                chip != null -> listOfNotNull(chip, serial.firstOrNull().takeIf { cat })
                else -> emptyList()
            }
        }

        /** [model]: the Hamlib model to tune over CAT, or null to only key. [catPtt]: key it over CAT too. Blocks. Needs USB permission. */
        fun open(ctx: Context, model: Int?, baud: Int, catPtt: Boolean): DigirigPort {
            val overCat = catPtt && model != null
            val um = manager(ctx)
            RigUsbSerial.setUsbManager(um)
            val devices = devices(ctx, model != null, overCat)
            if (devices.isEmpty()) throw java.io.IOException(if (overCat) "No radio found on the USB port" else "No DigiRig found on the USB port")
            val chip = if (overCat) null else Cm108Ptt.find(um)
            val dev = devices.firstOrNull { it != chip }
            val lite = !overCat && (dev == null || !isMobile(dev))
            if (model != null && dev == null) throw java.io.IOException("A DigiRig Lite has no CAT. Choose \"No CAT\", or plug in the radio's own CAT cable too")
            var rig: HamlibRig? = null
            if (dev != null) {
                if (model != null) {
                    if (!HamlibRig.load()) throw java.io.IOException("Radio control can't run on this phone: ${HamlibRig.loadError()}")
                    rig = HamlibRig()
                    try { rig.open(model, baud, "android-usb:${dev.deviceId}:0", false) }
                    catch (e: Exception) { RigUsbSerial.close(); throw java.io.IOException("The radio didn't answer over CAT: ${e.message}") }
                } else if (RigUsbSerial.open(dev.deviceId, 0, 9600, 8, 1, 0) != 0) throw java.io.IOException("Couldn't open the DigiRig's serial port")
            }
            val gpio = if (!lite) null else Cm108Ptt.open(um, chip!!) ?: run {
                rig?.close(); if (dev != null) RigUsbSerial.close()
                throw java.io.IOException("Couldn't open the DigiRig Lite's keying line")
            }
            return DigirigPort(rig, dev != null, gpio, overCat)
        }

        /** The cable was pulled: fail reads and writes at once instead of waiting. */
        fun unplugged() = RigUsbSerial.markGone()
    }
}
