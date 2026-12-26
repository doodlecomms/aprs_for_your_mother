package com.michael.aprs.core

import org.junit.Assert.*
import org.junit.Test

internal class MemStore : MessageStore {
    val all = linkedMapOf<Long, Msg>()
    val packets = mutableListOf<Triple<Long, Boolean, Route?>>()
    private var n = 0
    override fun insert(m: Msg): Long { val id = all.size + 1L; all[id] = m.copy(id = id); return id }
    override fun update(m: Msg) { all[m.id] = m }
    override fun byId(id: Long) = all[id]
    override fun waiting() = all.values.filter { it.waiting }
    override fun outgoing(addressee: String, wireId: String) = all.values.lastOrNull { it.outgoing && it.addressee == addressee && it.wireId == wireId }
    override fun incomingSince(peer: String, since: Long) = all.values.filter { !it.outgoing && it.peer == peer && it.at >= since }
    override fun phoneTexts(since: Long) = all.values.filter { it.outgoing && it.addressee == "SMS" && (it.at >= since || it.nextAt >= since) }
    override fun posted(since: Long) = all.values.filter { it.state == MsgState.POSTED && it.nextAt >= since }
    override fun nextWireId() = (++n).toString()
    override fun keepPacket(messageId: Long, at: Long, sent: Boolean, bytes: ByteArray, route: Route?) { packets += Triple(messageId, sent, route) }
}

class MessengerTest {
    private val s = MemStore()
    private var blocked = setOf<String>()
    private val m = Messenger(s, { "N0AAA-7" }, { 0 }, { blocked })
    private fun rx(line: String, now: Long) = m.receive(Provenance.read(Ax25Frame.fromTnc2(line)!!), now)
    private fun send(peer: String, text: String, now: Long = 0): Msg {
        val x = m.compose(peer, text, now)!!.first()
        assertEquals(x.id, m.due(now, true)!!.id); m.sent(x.id, true, now)
        return s.byId(x.id)!!
    }

    @Test fun everyOrdinaryPacketEndsInNogateAndSmsNever() {
        for (digis in listOf(true, false)) {
            assertEquals("NOGATE", Outgoing.message("N0AAA-7", "N0BBB", "hi", "1", digis).path.last())
            assertEquals("NOGATE", Outgoing.ack("N0AAA-7", "N0BBB", "1", digis).path.last())
            assertFalse("NOGATE" in Outgoing.message("N0AAA-7", "SMS", "@5551234567 hi", "1", digis).path)
            assertFalse("NOGATE" in Outgoing.ack("N0AAA-7", "SMS", "1", digis).path)
        }
        // A call that merely starts like the gateway's still gets it.
        assertEquals("NOGATE", Outgoing.path("SMS-1", true).last())
        assertEquals(listOf("WIDE1-1", "WIDE2-1", "NOGATE"), Outgoing.path("N0BBB", true))
        assertEquals(listOf("NOGATE"), Outgoing.path("N0BBB", false))
    }

    @Test fun ackOnTheRadioIsRf() {
        val x = send("N0BBB-9", "hello")
        assertEquals(MsgState.SENT, x.state)
        rx("N0BBB-9>APRS,N0DIG*,WIDE1*::N0AAA-7  :ack1", 5_000)
        assertEquals(MsgState.DELIVERED, s.byId(x.id)!!.state)
        assertEquals(Route.RF, s.byId(x.id)!!.route)
    }

    @Test fun ackThroughAGatewayIsInternetAndACleanCopyUpgradesIt() {
        val x = send("N0BBB-9", "hello")
        rx("N0GAT>APRS,WIDE1-1:}N0BBB-9>APRS,TCPIP,N0GAT*::N0AAA-7  :ack1", 5_000)
        assertEquals(Route.INTERNET, s.byId(x.id)!!.route)
        assertEquals("N0GAT", s.byId(x.id)!!.gateway)
        rx("N0BBB-9>APRS::N0AAA-7  :ack1", 6_000)
        assertEquals(Route.RF, s.byId(x.id)!!.route)
        rx("N0GAT>APRS:}N0BBB-9>APRS,TCPIP,N0GAT*::N0AAA-7  :ack1", 7_000)
        assertEquals("a later internet copy doesn't downgrade it", Route.RF, s.byId(x.id)!!.route)
    }

    @Test fun wrappedPacketWithoutMarksIsNotKnown() {
        val x = send("N0BBB-9", "hello")
        rx("N0GAT>APRS:}N0BBB-9>APRS,N0DIG*::N0AAA-7  :ack1", 5_000)
        assertEquals(Route.UNKNOWN, s.byId(x.id)!!.route)
    }

    @Test fun retriesThenFailsAndALateAckStillCounts() {
        val x = send("N0BBB", "hello")
        val sentAt = mutableListOf(0L)
        var t = 0L
        while (s.byId(x.id)!!.state != MsgState.FAILED && t < 3_600_000) {
            t += 1000
            m.due(t, true)?.let { sentAt += t; m.sent(it.id, true, t) }
        }
        assertEquals(listOf(0L, 30_000L, 90_000L, 210_000L, 450_000L), sentAt)
        assertEquals(510_000L, t)
        rx("N0BBB>APRS::N0AAA-7  :ack1", t + 1)
        assertEquals(MsgState.DELIVERED, s.byId(x.id)!!.state)
    }

    @Test fun theNextTextWaitsForTheAckOfTheLastOne() {
        val a = send("N0BBB", "one")
        val b = m.compose("N0BBB", "two", 100)!!.first()
        assertNull(m.due(100, true)); assertNull(m.due(5_999, true))
        // No ack: it goes once the wait is over.
        assertEquals(b.id, m.due(6_000, true)!!.id); m.sent(b.id, true, 6_000)
        // Acked: the next goes at once.
        val c = m.compose("N0CCC", "three", 6_100)!!.first()
        assertNull(m.due(7_000, true))
        rx("N0BBB>APRS::N0AAA-7  :ack${b.wireId}", 8_000)
        assertEquals(c.id, m.due(8_000, true)!!.id); m.sent(c.id, true, 8_000)
        // Stopped by the user: nothing left to wait for.
        val d = m.compose("N0BBB", "four", 8_100)!!.first()
        assertNull(m.due(8_500, true))
        m.stop(c.id)
        assertEquals(d.id, m.due(8_500, true)!!.id)
        assertEquals("the first is still waiting for its retry", MsgState.SENT, s.byId(a.id)!!.state)
    }

    @Test fun confirmingOthersAndPublicPostsDontWait() {
        send("N0BBB", "one")
        assertNotNull(rx("N0CCC>APRS::N0AAA-7  :hey{5", 1_000).ack)
        val p = m.compose(PublicChat.KEY, "hello all", 6_000)!!.first()
        assertEquals(p.id, m.due(6_000, true)!!.id); m.sent(p.id, true, 6_000)
        val x = m.compose("N0BBB", "two", 6_100)!!.first()
        assertEquals("nobody confirms a public post", x.id, m.due(6_100, true)!!.id)
    }

    @Test fun aRadioThatCouldntSendUsesNoTry() {
        val x = m.compose("N0BBB", "hi", 0)!!.first()
        m.due(0, true); m.sent(x.id, false, 0)
        assertEquals(MsgState.PENDING, s.byId(x.id)!!.state)
        assertEquals(0, s.byId(x.id)!!.tries)
        assertNull(m.due(5_000, true)); assertNotNull(m.due(10_000, true))
    }

    @Test fun hearingOurselvesRepeatedShowsItWasOnTheAir() {
        val x = send("N0BBB", "hello")
        rx("N0AAA-7>APZTXT,WIDE1-1,WIDE2-1,NOGATE::N0BBB    :hello{1", 500)
        assertEquals("not repeated yet", MsgState.SENT, s.byId(x.id)!!.state)
        rx("N0AAA-7>APZTXT,N0DIG*,WIDE1*,WIDE2-1,NOGATE::N0BBB    :hello{1", 900)
        assertEquals(MsgState.REPEATED, s.byId(x.id)!!.state)
    }

    @Test fun incomingIsAckedOnceAndNotShownTwice() {
        val a = rx("N0BBB>APRS::N0AAA-7  :hey{42", 0)
        assertEquals(Messenger.Ack("N0BBB", "42"), a.ack); assertEquals("hey", a.fresh!!.text)
        val b = rx("N0BBB>APRS,N0DIG*::N0AAA-7  :hey{42", 1_000)
        assertNull(b.ack); assertNull(b.fresh)
        val c = rx("N0BBB>APRS::N0AAA-7  :hey{42", 31_000)
        assertNotNull(c.ack); assertNull(c.fresh)
        assertEquals("same number, new words", "other", rx("N0BBB>APRS::N0AAA-7  :other{42", 90_000).fresh!!.text)
    }

    @Test fun replyAckNumbersAreEchoedExactlyAndAckOurs() {
        val x = send("N0BBB", "question")
        val r = rx("N0BBB>APRS::N0AAA-7  :answer{AB}1", 2_000)
        assertEquals("AB}1", r.ack!!.rawId)
        assertEquals(MsgState.DELIVERED, s.byId(x.id)!!.state)
        assertEquals("ack for a reply-ack number", "7", (Aprs.parseInfo(":N0AAA-7  :ack7}AB") as AprsData.Ack).id)
    }

    @Test fun internetCopyFromAnotherUserOfThisAppIsShownButNotAcked() {
        val net = "N0GAT>APRS:}N0BBB>APZTXT,TCPIP,N0GAT*::N0AAA-7  :hey{9"
        val a = rx(net, 0)
        assertNull(a.ack); assertEquals(Route.INTERNET, a.fresh!!.route)
        val b = rx("N0BBB>APZTXT,NOGATE::N0AAA-7  :hey{9", 2_000)
        assertNotNull(b.ack); assertNull(b.fresh)
        assertEquals(Route.RF, s.byId(a.fresh!!.id)!!.route)
        assertNotNull("other apps are acked as usual", rx(net.replace("APZTXT", "APRS").replace("{9", "{8"), 3_000).ack)
    }

    @Test fun publicPostsAreShownAndNeverConfirmed() {
        for ((i, g) in listOf("ALL", "CQ", "QST").withIndex()) {
            val r = rx("N0BBB-9>APRS::${g.padEnd(9)}:hello $g{$i", i * 1_000L)
            assertNull(r.ack); assertEquals("ALL", r.fresh!!.peer); assertEquals("N0BBB-9", r.fresh!!.from); assertEquals("hello $g", r.fresh!!.text)
        }
        assertNull("a digipeater's copy", rx("N0BBB-9>APRS,N0DIG*::ALL      :hello ALL{0", 5_000).fresh)
        assertNotNull("someone else saying the same", rx("N0CCC>APRS::ALL      :hello ALL", 6_000).fresh)
        assertNull("bulletins aren't chat", rx("N0CCC>APRS::BLN1     :net tonight", 7_000).fresh)
    }

    @Test fun ourPublicPostGoesOutOnceAndStaysOffTheInternet() {
        val x = m.compose(PublicChat.KEY, "anyone around?", 0)!!.single()
        assertEquals("N0AAA-7>APZTXT,WIDE1-1,WIDE2-1,NOGATE::ALL      :anyone around?", m.frame(m.due(0, true)!!, true).toTnc2())
        m.sent(x.id, true, 0)
        assertEquals(MsgState.POSTED, s.byId(x.id)!!.state)
        assertNull(m.due(3_600_000, true)); m.expire(100 * 3_600_000L)
        assertEquals("never turns into a failure", MsgState.POSTED, s.byId(x.id)!!.state)
        rx("N0AAA-7>APZTXT,N0DIG*,WIDE1*,WIDE2-1,NOGATE::ALL      :anyone around?", 2_000)
        assertEquals(Route.RF, s.byId(x.id)!!.route)
        assertNull("too long for a public post", m.compose(PublicChat.KEY, "word ".repeat(60), 0))
    }

    @Test fun blockingCoversEveryNumberOfACall() {
        blocked = setOf("N0BBB", "@5551234567")
        val r = rx("N0BBB-9>APRS::N0AAA-7  :hey{42", 0)
        assertNull(r.ack); assertNull(r.fresh)
        assertNull(rx("N0BBB>APRS::ALL      :hey all", 0).fresh)
        val p = rx("N0GAT>APRS:}SMS>APRS,TCPIP,N0GAT*::N0AAA-7  :@5551234567 hi{7", 0)
        assertNull(p.fresh); assertNotNull("or the gateway keeps resending", p.ack)
        assertNotNull(rx("N0BBC>APRS::N0AAA-7  :hey{42", 0).fresh)
    }

    @Test fun textsToOurOtherNumbersAreShownButNotConfirmed() {
        val r = rx("N0BBB>APRS::N0AAA    :hey{42", 0)
        assertNull(r.ack); assertEquals("N0AAA", r.fresh!!.sentTo)
        assertNull(rx("N0BBB>APRS::N0AAB    :hey{43", 0).fresh)
    }

    @Test fun usersOfThisAppAreConfirmedWhicheverNumberTheyUsed() {
        for (to in listOf("N0AAA", "N0AAA-15")) {
            val r = rx("N0BBB-15>APZTXT,WIDE1-1,NOGATE::${to.padEnd(9)}:hey $to{42", 0)
            assertEquals(to, r.ack!!.from); assertEquals(to, r.fresh!!.sentTo)
        }
        assertNull("our own number needs no note", rx("N0BBB-15>APZTXT,NOGATE::N0AAA-7  :hey{43", 0).ack!!.from)
    }

    @Test fun anotherStationWithOurNameIsNoticed() {
        assertTrue(rx("N0AAA-7>APRS,WIDE1-1:=4903.50N/07201.75W>", 0).clash)
        assertFalse(rx("N0AAA-9>APRS,WIDE1-1:=4903.50N/07201.75W>", 0).clash)
        assertEquals("N0AAA-15", Calls.withNumber("n0aaa-7", Calls.AUTO)); assertEquals("N0AAA", Calls.withNumber("N0AAA-7", 0)); assertEquals(7, Calls.number("N0AAA-7"))
    }

    @Test fun ourOwnPacketsHeardBackAreNotASecondPhone() {
        fun back(f: Ax25Frame) = m.receive(Provenance.read(f.copy(path = listOf("N0DIG*", "WIDE1*") + f.path.drop(1))), 100_000).clash
        m.receive(Provenance.read(Ax25Frame.fromTnc2("N0DIG>APRS:>on the air")!!), 0)
        for ((i, peer) in listOf("N0BBB-15", "@5551234567", PublicChat.KEY).withIndex())
            assertFalse(peer, back(m.frame(send(peer, "caf\u00e9 ", i * Messenger.LISTEN_MS), true)))
        val a = rx("N0BBB-15>APZTXT::N0AAA-7  :hi{42", 1_000).ack!!
        assertFalse("our confirmation", back(Outgoing.ack("N0AAA-7", a.to, a.rawId, true)))
        // Deleted here while a digipeater still had it.
        val f = m.frame(send("N0CCC-15", "bye", 3 * Messenger.LISTEN_MS), true); s.all.clear()
        assertFalse(back(f))
    }

    @Test fun aSecondPhoneWithThisAppIsNoticed() {
        send("N0BBB-15", "mine")
        val now = 100_000L
        rx("N0DIG>APRS:>on the air", 0)
        assertTrue("a text we never wrote", rx("N0AAA-7>APZTXT,NOGATE::N0BBB-15 :theirs{9", now).clash)
        assertTrue("same number, other words", rx("N0AAA-7>APZTXT,NOGATE::N0BBB-15 :theirs{1", now).clash)
        assertTrue("texting us", rx("N0AAA-7>APZTXT,NOGATE::N0AAA-7  :hi me{9", now).clash)
        assertTrue("a confirmation we never sent", rx("N0AAA-7>APZTXT,NOGATE::N0BBB-15 :ack55", now).clash)
        assertTrue("a post we never wrote", rx("N0AAA-7>APZTXT,NOGATE::ALL      :hello all", now).clash)
        assertFalse("another of our numbers is fine", rx("N0AAA-15>APZTXT,NOGATE::N0BBB-15 :theirs{9", now).clash)
        assertFalse("may be ours, back through a gateway", rx("N0GAT>APRS:}N0AAA-7>APZTXT,TCPIP,N0GAT*::N0BBB-15 :theirs{9", now).clash)
    }

    @Test fun packetsSentJustBeforeARestartAreNotASecondPhone() {
        val f = m.frame(send("N0BBB-15", "mine"), true)
        val again = Messenger(s, { "N0AAA-7" }, { 0 })
        assertFalse(again.receive(Provenance.read(f), 0).clash)
        val ack = Provenance.read(Outgoing.ack("N0AAA-7", "N0BBB-15", "55", true))
        assertFalse(again.receive(ack, 5_000).clash); assertTrue(again.receive(ack, 60_000).clash)
    }

    @Test fun suggestsANumberWhenATextToAPlainCallFails() {
        fun chat(peer: String, vararg st: MsgState) = Calls.missingNumber(peer, st.map { Msg(peer = peer, outgoing = it != MsgState.RECEIVED, text = "x", wireId = "1", at = 0, state = it, tries = 5) })
        assertEquals("N0CCC-7", chat("N0CCC", MsgState.FAILED))
        assertNull(chat("N0CCC-9", MsgState.FAILED)); assertNull(chat("@5551234567", MsgState.FAILED)); assertNull(chat("ALL", MsgState.FAILED)); assertNull(chat("SMS", MsgState.FAILED))
        assertNull("they answered", chat("N0CCC", MsgState.RECEIVED, MsgState.FAILED)); assertNull("it worked before", chat("N0CCC", MsgState.DELIVERED, MsgState.FAILED))
        assertNull("still trying", chat("N0CCC", MsgState.FAILED, MsgState.SENT)); assertNull(chat("N0CCC"))
        assertNull("never went out", Calls.missingNumber("N0CCC", listOf(Msg(peer = "N0CCC", outgoing = true, text = "x", wireId = "1", at = 0, state = MsgState.FAILED))))
    }

    @Test fun messagesForOthersAreIgnored() {
        assertNull(rx("N0BBB>APRS::N0CCC    :hey{42", 0).ack)
        assertTrue(s.all.isEmpty())
    }

    @Test fun smsRoundTrip() {
        val x = send("@5551234567", "on my way")
        val f = m.frame(x, true)
        assertEquals("N0AAA-7>APZTXT,WIDE1-1,WIDE2-1::SMS      :@5551234567 on my way{1", f.toTnc2())
        rx("N0GAT>APRS:}SMS>APRS,TCPIP,N0GAT*::N0AAA-7  :ack1", 5_000)
        assertEquals(MsgState.DELIVERED, s.byId(x.id)!!.state); assertEquals(Route.INTERNET, s.byId(x.id)!!.route)
        val r = rx("N0GAT>APRS:}SMS>APRS,TCPIP,N0GAT*::N0AAA-7  :@5551234567 ok see you{77", 9_000)
        assertEquals("@5551234567", r.fresh!!.peer); assertEquals("ok see you", r.fresh!!.text)
        assertEquals(Messenger.Ack("SMS", "77"), r.ack)
    }

    private fun gate(info: String, now: Long, to: String = "N0AAA-7  ") = rx("N0GAT>APRS:}SMS>APRS,TCPIP,N0GAT*::$to:$info", now)
    private val no = "NUMBER NOT OPTED IN! https://aprs.wiki"

    @Test fun aRefusalMarksThePhoneThatHasNotOptedIn() {
        val x = send("@5551234567", "hi")
        gate("ack1", 1_000)
        val r = gate("$no{50", 2_000)
        assertNull("no separate chat", r.fresh); assertEquals(Messenger.Ack("SMS", "50"), r.ack)
        assertEquals(MsgState.NOT_OPTED_IN, s.byId(x.id)!!.state)
        gate("ack1", 3_000); assertEquals("a late ack doesn't hide it", MsgState.NOT_OPTED_IN, s.byId(x.id)!!.state)
        // The gateway repeats itself: that isn't about a text sent since.
        val y = send("@5557654321", "hi", 60_000)
        gate("$no{50", 61_000); assertEquals(MsgState.SENT, s.byId(y.id)!!.state)
        m.retry(x.id, 90_000); assertEquals(MsgState.PENDING, s.byId(x.id)!!.state)
    }

    @Test fun aRefusalIsNotPinnedOnTheWrongPhone() {
        val a = send("@5551234567", "hi"); val b = send("@5557654321", "hi", 60_000)
        assertNotNull("could be either, so it's only shown", gate("$no{50", 61_000).fresh)
        assertEquals(MsgState.SENT, s.byId(a.id)!!.state); assertEquals(MsgState.SENT, s.byId(b.id)!!.state)
        gate("@5557654321 yes{51", 62_000)
        assertNull("the one that answered has opted in", gate("$no{52", 63_000).fresh)
        assertEquals(MsgState.NOT_OPTED_IN, s.byId(a.id)!!.state); assertEquals(MsgState.SENT, s.byId(b.id)!!.state)
    }

    @Test fun phoneRepliesToOurPlainCallAreShown() {
        val r = gate("@5551234567 hello{60", 0, "N0AAA    ")
        assertEquals("hello", r.fresh!!.text); assertEquals("N0AAA", r.fresh!!.sentTo); assertNull(r.ack)
        assertNull(gate("$no{61", 0, "N0AAA    ").fresh)
    }

    @Test fun aCallSavedWithoutANumberGetsOne() {
        assertEquals("N0AAA-15", Calls.numbered("N0AAA")); assertEquals("N0AAA-7", Calls.numbered("N0AAA-7")); assertEquals("", Calls.numbered(""))
    }

    @Test fun smsWaitsWhenNotOnTheAprsNetwork() {
        m.compose("@5551234567", "hi", 0)
        assertNull(m.due(0, sms = false)); assertNotNull(m.due(0, sms = true))
    }

    @Test fun partsAllGoOnceBeforeAnyRepeat() {
        val parts = m.compose("N0BBB", "word ".repeat(80), 0)!!
        assertTrue("still sending when the first is due again", parts.size * Messenger.LISTEN_MS > Messenger.WAITS[0]); assertTrue(parts.all { it.group == parts[0].id })
        val order = parts.indices.map { i -> (i * Messenger.LISTEN_MS).let { t -> m.due(t, true)!!.id.also { id -> m.sent(id, true, t) } } }
        assertEquals(parts.map { it.id }, order)
        assertEquals(parts[0].id, m.due(parts.size * Messenger.LISTEN_MS, true)!!.id)
    }

    @Test fun stopAndRetry() {
        val x = send("N0BBB", "hi")
        m.stop(x.id); assertNull(m.due(1_000_000, true))
        m.retry(x.id, 5); assertEquals(x.id, m.due(5, true)!!.id)
    }

    @Test fun oldQueuedTextsDontGoOutBySurprise() {
        val x = m.compose("N0BBB", "hi", 0)!!.first()
        m.expire(3_600_000); assertEquals(MsgState.PENDING, s.byId(x.id)!!.state)
        m.expire(13 * 3_600_000L); assertEquals(MsgState.FAILED, s.byId(x.id)!!.state)
    }

    @Test fun partsMakeOneBubble() {
        rx("N0BBB>APRS::N0AAA-7  :world (2/3){2", 1_000)
        rx("N0BBB>APRS::N0AAA-7  :hello (1/3){1", 2_000)
        rx("N0BBB>APRS::N0AAA-7  :separate{4", 3_000)
        var b = Bubble.list(s.all.values.toList())
        assertEquals(listOf("hello world …", "separate"), b.map { it.text }); assertEquals(1, b[0].missing)
        rx("N0BBB>APRS::N0AAA-7  :again (3/3){3", 4_000)
        b = Bubble.list(s.all.values.toList())
        assertEquals("hello world again", b[0].text); assertEquals(Route.RF, b[0].route); assertEquals(0, b[0].missing)

        s.all.clear()
        val parts = m.compose("N0BBB", "word ".repeat(30), 0)!!
        s.update(parts[0].copy(state = MsgState.DELIVERED, route = Route.RF))
        b = Bubble.list(s.all.values.toList())
        assertEquals("word ".repeat(30).trim(), b.single().text)
        assertEquals(MsgState.PENDING, b.single().state); assertNull(b.single().route)
        parts.forEachIndexed { i, p -> s.update(p.copy(state = MsgState.DELIVERED, route = if (i == 1) Route.INTERNET else Route.RF)) }
        assertEquals(MsgState.DELIVERED, Bubble.list(s.all.values.toList()).single().state)
        assertEquals("one part by internet makes it internet", Route.INTERNET, Bubble.list(s.all.values.toList()).single().route)
    }
}
