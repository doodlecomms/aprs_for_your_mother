package io.github.x0rro.xara

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * The PTT of a DigiRig Lite: pin GPIO3 of its CM108 sound chip, set through the chip's USB HID
 * interface. Only that interface is taken from Android, so its sound card keeps working.
 *
 * The pin stays as it was last set, so [open] and [close] both un-key.
 */
internal class Cm108Ptt private constructor(private val connection: UsbDeviceConnection, private val hid: UsbInterface) {

    /** Whether the chip took it. */
    fun key(on: Boolean): Boolean {
        val r = report(on)
        // HID SET_REPORT: class request to the interface, output report, no report number.
        return connection.controlTransfer(0x21, 0x09, 0x0200, hid.id, r, r.size, TIMEOUT_MS) == r.size
    }

    fun close() {
        for (attempt in 0 until 3) if (key(false)) break
        connection.releaseInterface(hid)
        connection.close()
    }

    companion object {
        private const val C_MEDIA = 0x0D8C
        private const val TIMEOUT_MS = 500
        private const val GPIO3 = 0x04

        /** Output report: write the pins, their values, which are outputs, unused. */
        fun report(on: Boolean): ByteArray = byteArrayOf(0, if (on) GPIO3.toByte() else 0, GPIO3.toByte(), 0)

        private fun hid(device: UsbDevice): UsbInterface? =
            (0 until device.interfaceCount).map { device.getInterface(it) }
                .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }

        /** A sound chip that could have PTT on GPIO3. A DigiRig Mobile has one too, with nothing on that pin. */
        fun find(manager: UsbManager): UsbDevice? =
            manager.deviceList.values.firstOrNull { it.vendorId == C_MEDIA && hid(it) != null }

        /** With USB permission for [device]. Null if Android or the chip refused. */
        fun open(manager: UsbManager, device: UsbDevice): Cm108Ptt? {
            val hid = hid(device) ?: return null
            val connection = manager.openDevice(device) ?: return null
            if (!connection.claimInterface(hid, true)) {
                connection.close()
                return null
            }
            val ptt = Cm108Ptt(connection, hid)
            if (ptt.key(false)) return ptt
            ptt.close()
            return null
        }
    }
}

/** The DigiRig's PTT line: which DigiRig is plugged in. */
internal enum class PttLine {
    /** RTS of a USB serial adapter (DigiRig Mobile). */
    RTS,

    /** GPIO3 of the sound chip (DigiRig Lite, which has no serial adapter). */
    GPIO3,
    ;

    companion object {
        /** A DigiRig Mobile's serial chip (CP2102N). Other Silicon Labs chips are radios' own (a CP2105 in Yaesus). */
        fun isMobile(vendor: Int, product: Int) = vendor == 0x10C4 && product == 0xEA60

        /**
         * For a radio FieldMail only keys. A DigiRig Mobile's serial chip wins, as its sound chip looks like
         * a Lite's. Any other serial adapter comes last: with a Lite it is the radio's own USB cable.
         */
        fun pick(mobile: Boolean, otherSerial: Boolean, soundChip: Boolean): PttLine? = when {
            mobile -> RTS
            soundChip -> GPIO3
            otherSerial -> RTS
            else -> null
        }

        /**
         * For a radio FieldMail tunes over the serial adapter in use: whether to key GPIO3 as well as RTS.
         * A Lite beside the radio's CAT cable needs it. Not with a Mobile, nor for a radio with
         * [ownSound]: the sound chip is then the radio's.
         */
        fun alsoGpio3(mobile: Boolean, soundChip: Boolean, ownSound: Boolean) = soundChip && !mobile && !ownSound
    }
}
