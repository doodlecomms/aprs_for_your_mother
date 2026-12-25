package com.michael.aprs.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsFieldsTest {
    @Test fun layoutMatchesKnownFields() {
        fun at(n: String) = SettingsFields.ALL.first { it.name == n }
        // The offsets the app already relies on (RadioSettings) and benlink's table.
        assertEquals(12, at("squelch_level").offset)
        assertEquals(50, at("positioning_system").offset); assertEquals(4, at("positioning_system").width)
        assertEquals(70, at("kiss_en").offset)
        assertEquals(96, at("kiss_tx_delay").offset)
        assertEquals(120, at("ns_en").offset)
        assertEquals(176, SettingsFields.ALL.last().let { it.offset + it.width })
    }

    @Test fun diffNamesTheChangedField() {
        val a = ByteArray(22); val b = a.copyOf()
        b[6] = (b[6].toInt() or 0x04).toByte()   // positioning_system's lowest bit (bit 53)
        val d = SettingsFields.diff(a, b)
        assertEquals(1, d.size)
        assertEquals("positioning_system", d[0].field); assertEquals(0L, d[0].before); assertEquals(1L, d[0].after)
    }

    @Test fun blockDiffShowsBits() {
        assertEquals(listOf("advanced byte 1: 00001000 → 00000000"), BlockDiff.describe("advanced", byteArrayOf(0, 8), byteArrayOf(0, 0)))
        assertEquals(listOf("position: answered → no answer"), BlockDiff.describe("position", byteArrayOf(0), null))
        assertEquals(emptyList<String>(), BlockDiff.describe("bss", byteArrayOf(1, 2), byteArrayOf(1, 2)))
    }

    @Test fun gpsSwitchFromTheRealRadio() {
        // The user's UV-PRO, GPS on then off (Learn GPS setting, 2026-12-04).
        fun hex(h: String) = h.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val on = RadioSettings.parse(hex("441128061a011cc0a90000201e05087800000000000000000000"))!!
        val off = RadioSettings.parse(hex("441128061a0100c0a90000201e05087800000000000000000000"))!!
        assertEquals(26, on.raw.size)
        assertEquals(7, on.positioningSystem); assertEquals(true, on.gpsOn)
        assertEquals(0, off.positioningSystem); assertEquals(false, off.gpsOn)
        // Switching changes exactly that field and nothing else.
        assertEquals(off.raw.toList(), on.withPositioningSystem(0).raw.toList())
        assertEquals(on.raw.toList(), off.withPositioningSystem(7).raw.toList())
        assertEquals(30, on.kissTxDelay)
    }
}
