package app.aprstext

import com.michael.aprs.core.Ax25Frame
import com.michael.aprs.core.Benshi
import com.michael.aprs.core.Kiss
import app.aprstext.radio.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pretend radio: answers requests in its own protocol and can push events, all as raw bytes. */
private class FakeRadio(private val answer: (Benshi.Msg) -> ByteArray?) : Transport {
    val written: MutableList<ByteArray> = java.util.Collections.synchronizedList(mutableListOf())
    private val toApp = Channel<ByteArray>(Channel.UNLIMITED)
    private val decoder = Benshi.Decoder()
    override val description = "fake"
    override suspend fun open() {}
    override suspend fun readLoop(onBytes: (ByteArray, Int) -> Unit) {
        for (b in toApp) { if (b.isEmpty()) return; onBytes(b, b.size) }
    }
    override fun write(b: ByteArray) {
        written += b
        for (m in decoder.feed(b)) answer(m)?.let { body -> toApp.trySend(reply(m.command, body)) }
    }
    override fun close() { toApp.trySend(ByteArray(0)) }
    fun push(bytes: ByteArray) = toApp.trySend(bytes)
    fun reply(cmd: Int, body: ByteArray) = Benshi.frame(cmd or 0x8000, body).also { it[6] = (it[6].toInt() or 0x80).toByte() }
}

class RadioLinkTest {
    private val frame = Ax25Frame.fromTnc2("KC3ABC-7>APRS,WIDE1-1:!3034.23N/08807.81W>hello")!!

    @Test fun requestsGetTheirReplies() = runBlocking {
        val radio = FakeRadio { m ->
            when (m.command) {
                Benshi.GET_DEV_INFO -> { assertArrayEquals(byteArrayOf(3), m.body); byteArrayOf(0, 1, 2, 3) }
                Benshi.READ_STATUS -> byteArrayOf(0, 0, 4, 87)
                else -> null
            }
        }
        val link = RadioLink(radio, benshi = true, onFrame = {}, onInfo = {})
        val job = launch { link.run() }
        withTimeout(2000) { while (!link.connected) delay(10) }
        assertArrayEquals(byteArrayOf(0, 1, 2, 3), link.request(Benshi.GET_DEV_INFO, Benshi.DEV_INFO_BODY))
        assertEquals(87, link.request(Benshi.READ_STATUS, Benshi.BATTERY_PERCENT_BODY)!![3].toInt())
        assertNull(link.request(Benshi.GET_POSITION, timeoutMs = 200))   // the fake never answers this
        link.close(); job.join()
    }

    private fun sentPieces(radio: FakeRadio) = synchronized(radio.written) { radio.written.filter { it.size > 8 && it[7].toInt() == Benshi.HT_SEND_DATA } }

    @Test fun receivedPacketsArriveAsEventsAndSendsUseHtSendData() = runBlocking {
        // Like the real radio, it answers each HT_SEND_DATA piece with a status (0 = success).
        val radio = FakeRadio { m -> if (m.command == Benshi.HT_SEND_DATA) byteArrayOf(0) else null }
        val got = mutableListOf<Ax25Frame>()
        val link = RadioLink(radio, benshi = true, onFrame = { got += it }, onInfo = {})
        val job = launch { link.run() }
        withTimeout(2000) { while (!link.connected) delay(10) }
        // The radio sends a received packet in two fragments, the last with a channel byte.
        val ax = frame.encode()
        val a = ax.copyOfRange(0, 30); val b = ax.copyOfRange(30, ax.size)
        radio.push(Benshi.frame(Benshi.EVENT_NOTIFICATION, byteArrayOf(Benshi.EVENT_DATA_RXD.toByte(), 0x00) + a))
        radio.push(Benshi.frame(Benshi.EVENT_NOTIFICATION, byteArrayOf(Benshi.EVENT_DATA_RXD.toByte(), 0xC1.toByte()) + b + byteArrayOf(3)))
        withTimeout(2000) { while (got.isEmpty()) delay(10) }
        assertEquals(frame.toTnc2(), got[0].toTnc2())

        val done = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        link.send(frame) { done += it }
        val long = frame.copy(info = ("!3034.23N/08807.81W>" + "x".repeat(60)).toByteArray())
        link.send(long) {}
        withTimeout(3000) { while (sentPieces(radio).size < 4) delay(10) }
        val sent = sentPieces(radio)
        withTimeout(2000) { while (done.isEmpty()) delay(10) }
        assertEquals(listOf(true), done.toList())
        assertEquals(4, sent.size)   // 48 bytes fit one fragment; 103 bytes need three (50 + 50 + 3)
        assertEquals(0x80, sent[0][8].toInt() and 0xFF)       // single fragment: final, id 0, no channel given
        assertEquals(0x00, sent[1][8].toInt() and 0xFF)
        assertEquals(0x01, sent[2][8].toInt() and 0xFF)
        assertEquals(0x82, sent[3][8].toInt() and 0xFF)       // last: final, id 2
        link.close(); withTimeout(2000) { job.join() }        // closing must end run(), send loop and all
    }

    @Test fun piecesCarryTheChannelAndAreAllSentWhateverTheStatus() = runBlocking {
        // Like the UV-PRO on firmware 150: answers INCORRECT_STATE (6) to every piece, yet transmits.
        val radio = FakeRadio { m -> if (m.command == Benshi.HT_SEND_DATA) byteArrayOf(6) else null }
        val info = mutableListOf<String>()
        val link = RadioLink(radio, benshi = true, onFrame = {}, onInfo = { info += it }, txChannel = { 0 })
        val job = launch { link.run() }
        withTimeout(2000) { while (!link.connected) delay(10) }
        val long = frame.copy(info = ("!3034.23N/08807.81W>" + "x".repeat(60)).toByteArray())
        link.send(long) {}
        link.send(frame) {}
        withTimeout(3000) { while (sentPieces(radio).size < 4) delay(10) }
        delay(200)
        val sent = sentPieces(radio)
        assertEquals(4, sent.size)                                       // all three pieces, then the short one: nothing dropped
        assertEquals(listOf(0x40, 0x41, 0xC2, 0xC0), sent.map { it[8].toInt() and 0xFF })
        assertTrue(sent.all { it.last().toInt() == 0 })                  // channel byte on every piece
        assertEquals(1, info.count { it.contains("INCORRECT_STATE") })   // explained once, not every packet
        link.close(); withTimeout(2000) { job.join() }
    }

    @Test fun kissModeSendsNothingButPackets() = runBlocking {
        val radio = FakeRadio { null }
        val got = mutableListOf<Ax25Frame>()
        val link = RadioLink(radio, benshi = false, onFrame = { got += it }, onInfo = {})
        val job = launch { link.run() }
        withTimeout(2000) { while (!link.connected) delay(10) }
        delay(200)
        assertTrue("nothing written on connect", radio.written.isEmpty())
        radio.push(Kiss.encode(frame.encode()))
        withTimeout(2000) { while (got.isEmpty()) delay(10) }
        link.send(frame) {}
        assertArrayEquals(Kiss.encode(frame.encode()), radio.written.single())
        link.close(); job.join()
    }

    @Test fun aLostLinkReportsUnsentPackets() = runBlocking {
        val radio = FakeRadio { null }     // never answers
        val done = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val link = RadioLink(radio, benshi = true, onFrame = {}, onInfo = {}, channelBusy = { true })
        val job = launch { link.run() }
        withTimeout(2000) { while (!link.connected) delay(10) }
        link.send(frame) { done += it }; link.send(frame) { done += it }
        delay(100)
        link.close(); withTimeout(2000) { job.join() }
        link.send(frame) { done += it }
        assertEquals("the waiting one and the late one", listOf(false, false), done.toList().takeLast(2))
    }
}
