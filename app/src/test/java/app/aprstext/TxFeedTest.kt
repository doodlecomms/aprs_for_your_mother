package app.aprstext

import app.aprstext.radio.TxFeed
import org.junit.Assert.*
import org.junit.Test

class TxFeedTest {
    private fun TxFeed.pull(chunks: Int, size: Int = 10) = FloatArray(chunks * size).also { all ->
        repeat(chunks) { i -> FloatArray(size) { 9f }.also(::fill).copyInto(all, i * size) }
    }

    @Test fun `plays silence until there's a packet, then silence again`() {
        val feed = TxFeed()
        assertTrue(feed.pull(3).all { it == 0f })
        val packet = FloatArray(25) { it + 1f }
        val b = feed.start(packet)
        assertEquals(-1L, b.first)
        val out = feed.pull(4)
        assertEquals(30L, b.first)
        assertEquals(55L, b.end)
        assertArrayEquals(packet + FloatArray(15), out, 0f)
    }

    @Test fun `packets one after another are each played whole`() {
        val feed = TxFeed()
        for (n in listOf(1, 10, 11, 37)) {
            val packet = FloatArray(n) { 1f }
            val b = feed.start(packet)
            val out = feed.pull(5)
            assertEquals(n, out.count { it == 1f })
            assertTrue(out.take(n).all { it == 1f })
            assertEquals(b.first + n, b.end)
        }
    }

    @Test fun `a stopped packet goes silent, and stopping an old one leaves the next alone`() {
        val feed = TxFeed()
        val old = feed.start(FloatArray(50) { 1f })
        feed.pull(2)
        feed.stop(old)
        assertTrue(feed.pull(3).all { it == 0f })
        feed.start(FloatArray(10) { 1f })
        feed.stop(old)
        assertEquals(10, feed.pull(1).count { it == 1f })
    }
}
