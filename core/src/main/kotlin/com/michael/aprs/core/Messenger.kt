package com.michael.aprs.core

enum class MsgState {
    /** Not handed to a radio yet. */ PENDING,
    /** The radio or sound card took it. */ SENT,
    /** A digipeater's copy was heard, so it really was on the air. */ REPEATED,
    /** A matching ack came back. For a phone text: the SMS gateway has it. */ DELIVERED,
    /** The other station refused it. */ REJECTED,
    /** The SMS gateway won't text that phone, because its owner hasn't signed up. */ NOT_OPTED_IN,
    /** No ack after every try. */ FAILED,
    /** The user stopped it. */ STOPPED,
    /** A public post that went out. Nobody confirms those, so this is as far as it gets. */ POSTED,
    /** One we received. */ RECEIVED,
}

/** One APRS message. A long text is several of these with the same [group]. */
data class Msg(
    val id: Long = 0,
    /** Who the conversation is with: a call sign, "@number" for a phone, or [PublicChat.KEY]. */
    val peer: String,
    val outgoing: Boolean,
    val text: String,
    /** The APRS message number, without the '{'. */
    val wireId: String?,
    val at: Long,
    val state: MsgState,
    val tries: Int = 0,
    val nextAt: Long = 0,
    /** Sent: how its ack came. Received: how the text came. Null until known. */
    val route: Route? = null,
    val gateway: String? = null,
    val group: Long = 0,
    val part: Int = 1,
    val parts: Int = 1,
    val read: Boolean = true,
    /** Who wrote a received public post. Null elsewhere. */
    val from: String? = null,
    /** Set when it was sent to another of our numbers, like N0AAA instead of N0AAA-5. */
    val sentTo: String? = null,
) {
    val public get() = peer == PublicChat.KEY
    val addressee get() = SmsGateway.addressee(peer)
    val waiting get() = outgoing && (state == MsgState.PENDING || state == MsgState.SENT || state == MsgState.REPEATED)
}

interface MessageStore {
    fun insert(m: Msg): Long
    fun update(m: Msg)
    fun byId(id: Long): Msg?
    /** Outgoing messages in PENDING, SENT or REPEATED. */
    fun waiting(): List<Msg>
    /** The newest outgoing message to [addressee] numbered [wireId]. */
    fun outgoing(addressee: String, wireId: String): Msg?
    /** Our public posts that went out ([Msg.nextAt]) since [since], oldest first. */
    fun posted(since: Long): List<Msg>
    fun incomingSince(peer: String, since: Long): List<Msg>
    /** Our texts to phones written or last sent since [since], oldest first. */
    fun phoneTexts(since: Long): List<Msg>
    /** Message numbers count up and are remembered, so a late ack can't match the wrong message. */
    fun nextWireId(): String
    /** Keeps the exact packet with the message, as the evidence behind its RF or internet result. */
    fun keepPacket(messageId: Long, at: Long, sent: Boolean, bytes: ByteArray, route: Route?)
}

/**
 * The message queue, retries, acks and delivery decisions. No Android and no radio in here; not thread-safe.
 *
 * Rules worth knowing:
 *  - When tries run out a message fails. Nothing switches to another route.
 *  - After a text, the next one waits a moment for its ack, so we don't transmit over it. Acks we owe others don't wait.
 *  - An ack that shows internet marks is recorded as INTERNET, never as RF. A clean copy heard later upgrades it.
 *  - A copy of a text from another user of this app that came through the internet isn't acked, so an ack between
 *    two users of this app means a copy arrived with no internet marks.
 */
class Messenger(
    private val store: MessageStore,
    private val myCall: () -> String,
    private val jitter: () -> Long = { (0L..5_000L).random() },
    /** Blocked call signs and phones, as [Calls.blockKey]s. */
    private val blocked: () -> Set<String> = { emptySet() },
) {
    private var sending: Pair<Long, Long>? = null
    /** The text last sent and when: nothing else is sent for [LISTEN_MS] unless its ack comes first. */
    private var listening: Pair<Long, Long>? = null
    private val ackedAt = LinkedHashMap<String, Long>()
    /** What this app has put on the air since it started, to tell our own packets from another phone's under our name. */
    private val ours = LinkedHashSet<String>()
    private var started: Long? = null
    /** Numbers of the gateway's refusals already dealt with, as it repeats them. */
    private val refusals = LinkedHashMap<String, Long>()

    /** Queues [text]; long ones become several parts. Null if it's empty or too long. */
    fun compose(peer: String, text: String, now: Long): List<Msg>? {
        if (TextParts.clean(text).isEmpty()) return null
        val public = peer == PublicChat.KEY
        val parts = TextParts.split(text, SmsGateway.prefix(peer), if (public) PublicChat.MAX_PARTS else TextParts.MAX_PARTS) ?: return null
        val skip = SmsGateway.prefix(peer).length
        var group = 0L
        return parts.mapIndexed { i, w ->
            val m = Msg(peer = peer, outgoing = true, text = w.substring(skip), wireId = if (public) null else store.nextWireId(), at = now,
                state = MsgState.PENDING, group = group, part = i + 1, parts = parts.size)
            val id = store.insert(m)
            if (i == 0) { group = id; store.update(m.copy(id = id, group = id)) }
            m.copy(id = id, group = group)
        }
    }

    /**
     * The next message to transmit, or null. Call only while the radio is ready: with no radio, messages wait
     * and no tries are used. [sms]: the radio is on the APRS network, where an SMS text can reach a gateway.
     * Every part goes out once before any is repeated. Follow with [sent].
     */
    fun due(now: Long, sms: Boolean): Msg? {
        sending?.let { (_, since) -> if (now - since < SEND_TIMEOUT) return null }
        sending = null
        listening?.let { (id, since) -> if (now - since in 0 until LISTEN_MS && store.byId(id)?.waiting == true) return null }
        listening = null
        val ready = store.waiting().filter { it.nextAt <= now && (sms || it.addressee != SmsGateway.CALL) }
        ready.filter { it.tries >= WAITS.size }.forEach { store.update(it.copy(state = MsgState.FAILED)) }
        val m = ready.filter { it.tries < WAITS.size }.minWithOrNull(compareBy({ it.tries }, { it.id })) ?: return null
        sending = m.id to now
        return m
    }

    fun frame(m: Msg, viaDigis: Boolean, far: Boolean = false): Ax25Frame =
        Outgoing.message(myCall(), m.addressee, SmsGateway.prefix(m.peer) + m.text, m.wireId, viaDigis, far).also { remember(it.infoText) }

    private fun remember(info: String) {
        ours += info.trimEnd()
        if (ours.size > 500) ours.remove(ours.first())
    }

    /** The radio took the packet ([ok]) or couldn't. A failure to transmit isn't counted as a try. */
    fun sent(id: Long, ok: Boolean, now: Long, bytes: ByteArray? = null) {
        if (sending?.first == id) sending = null
        val m = store.byId(id) ?: return
        if (ok && bytes != null) store.keepPacket(id, now, true, bytes, null)
        if (!m.waiting) return
        if (ok && !m.public) listening = id to now
        store.update(
            if (ok && m.public) m.copy(state = MsgState.POSTED, tries = 1, nextAt = now)
            else if (ok) m.copy(state = if (m.state == MsgState.PENDING) MsgState.SENT else m.state, tries = m.tries + 1,
                nextAt = now + WAITS[m.tries.coerceAtMost(WAITS.lastIndex)] + jitter())
            else m.copy(nextAt = now + 10_000),
        )
    }

    fun linkLost() { sending = null; listening = null }

    /** On connecting: a text that has been waiting since yesterday shouldn't go out by surprise. */
    fun expire(now: Long) = store.waiting().filter { now - it.at > EXPIRE_MS }.forEach { store.update(it.copy(state = MsgState.FAILED)) }

    /** The user asked to send a failed or stopped message again. */
    fun retry(id: Long, now: Long) {
        val m = store.byId(id) ?: return
        if (m.outgoing && m.state in setOf(MsgState.FAILED, MsgState.STOPPED, MsgState.REJECTED, MsgState.NOT_OPTED_IN))
            store.update(m.copy(state = MsgState.PENDING, tries = 0, nextAt = now))
    }

    fun stop(id: Long) {
        val m = store.byId(id) ?: return
        if (m.waiting) store.update(m.copy(state = MsgState.STOPPED))
    }

    /**
     * [ack] goes out on the radio if not null. [fresh] is a text not seen before. [clash]: another station is on the
     * air with our exact call sign and number.
     */
    class Result(val ack: Ack? = null, val fresh: Msg? = null, val clash: Boolean = false)
    data class Ack(val to: String, val rawId: String, /** The number it was sent to, if not our own one. */ val from: String? = null)

    fun receive(h: Heard, now: Long): Result {
        val since = started ?: now.also { started = it }
        val my = myCall().uppercase()
        val from = h.message.source.uppercase()
        if (my.isEmpty()) return Result()
        if (from == my) { ownPacketHeard(h, now); return Result(clash = h.route == Route.RF && !isOurs(h, now - since)) }
        return when (val d = h.data) {
            is AprsData.Ack -> { if (d.addressee.equals(my, true)) answered(from, d.id, h, now, MsgState.DELIVERED); Result() }
            is AprsData.Rej -> { if (d.addressee.equals(my, true)) answered(from, d.id, h, now, MsgState.REJECTED); Result() }
            is AprsData.Message -> {
                val to = d.addressee.uppercase()
                when {
                    to == my -> incoming(from, d, h, now)
                    to in PublicChat.GROUPS -> post(from, d, h, now)
                    // For another of our numbers.
                    Aprs.isValidCall(to) && Calls.base(to) == Calls.base(my) -> incoming(from, d, h, now, sentTo = to)
                    else -> Result()
                }
            }
            is AprsData.Other -> Result()
        }
    }

    /** Whether a packet under our name is one this app sent, not another app's or another phone's. */
    private fun isOurs(h: Heard, running: Long): Boolean {
        if (!h.message.dest.equals(Outgoing.TOCALL, true)) return false
        if (h.message.infoText.trimEnd() in ours) return true
        // Sent before the app was restarted: texts are in the store, but confirmations aren't, so allow those a minute.
        val d = h.data as? AprsData.Message ?: return running < 60_000
        if (d.addressee.uppercase() in PublicChat.GROUPS) return running < 60_000
        val m = store.outgoing(d.addressee.uppercase(), d.id ?: return false) ?: return false
        return d.text == SmsGateway.prefix(m.peer) + m.text
    }

    /** Our own message heard back from a digipeater: it was on the air. */
    private fun ownPacketHeard(h: Heard, now: Long) {
        val d = h.data as? AprsData.Message ?: return
        if (h.route != Route.RF || h.outer.path.none { it.endsWith("*") }) return
        if (d.addressee.equals(PublicChat.KEY, true)) {
            val p = store.posted(now - DUPLICATE_POST_MS).lastOrNull { it.text == d.text } ?: return
            keep(p.id, h, now)
            store.update(p.copy(route = Route.RF))
            return
        }
        val m = store.outgoing(d.addressee.uppercase(), d.id ?: return) ?: return
        if (d.text != SmsGateway.prefix(m.peer) + m.text) return
        keep(m.id, h, now)
        if (m.state == MsgState.PENDING || m.state == MsgState.SENT) store.update(m.copy(state = MsgState.REPEATED))
    }

    private fun answered(from: String, id: String, h: Heard, now: Long, state: MsgState) {
        val m = store.outgoing(from, id) ?: return
        keep(m.id, h, now)
        val route = if (from == SmsGateway.CALL) Route.INTERNET else better(m.route, h.route)
        val next = if (m.state == MsgState.DELIVERED || m.state == MsgState.NOT_OPTED_IN) m.state else state
        store.update(m.copy(state = next, route = route, gateway = if (route == Route.RF) null else h.gateway ?: m.gateway))
    }

    /** A public post: shown, never confirmed. */
    private fun post(from: String, d: AprsData.Message, h: Heard, now: Long): Result {
        if (Calls.blockKey(from) in blocked() || d.text.isBlank()) return Result()
        val old = store.incomingSince(PublicChat.KEY, now - DUPLICATE_POST_MS).firstOrNull { it.from == from && it.text == d.text }
        if (old != null) {
            keep(old.id, h, now)
            val r = better(old.route, h.route)
            if (r != old.route) store.update(old.copy(route = r, gateway = if (r == Route.RF) null else h.gateway))
            return Result()
        }
        val m = Msg(peer = PublicChat.KEY, outgoing = false, text = d.text, wireId = d.id, at = now, state = MsgState.RECEIVED,
            route = h.route, gateway = h.gateway, read = false, from = from)
        val id = store.insert(m)
        keep(id, h, now)
        return Result(fresh = m.copy(id = id))
    }

    private fun incoming(from: String, d: AprsData.Message, h: Heard, now: Long, sentTo: String? = null): Result {
        d.replyAck?.let { answered(from, it, h, now, MsgState.DELIVERED) }
        // Automatic queries (?APRSP and the like) aren't something a person wrote.
        if (d.id == null && d.text.startsWith("?")) return Result()
        val sms = if (from == SmsGateway.CALL) SmsGateway.parseReply(d.text) else null
        val peer = sms?.first ?: from
        val text = sms?.second ?: d.text
        val route = if (from == SmsGateway.CALL) Route.INTERNET else h.route

        if (from != SmsGateway.CALL && Calls.blockKey(from) in blocked()) return Result()
        // Sent to another of our numbers: that station confirms it, unless the sender uses this app, whose users should
        // always reach each other. Then we answer as the number they used.
        val ack = d.rawId?.takeIf { (sentTo == null || h.message.dest.equals(Outgoing.TOCALL, true)) && mayAck(from, h) }?.let { ackOnce(from, it, now, sentTo) }
        // A blocked phone is still confirmed to the gateway, or it would keep resending.
        if (sms != null && peer in blocked()) return Result(ack)
        if (from == SmsGateway.CALL && sms == null) {
            if (sentTo != null) return Result(ack)
            if (SmsGateway.isRefusal(d.text) && refused(d.id, h, now)) return Result(ack)
        }
        val since = now - if (d.id != null) DUPLICATE_MS else DUPLICATE_NO_ID_MS
        val old = store.incomingSince(peer, since).firstOrNull { it.wireId == d.id && it.text == text }
        if (old != null) {
            keep(old.id, h, now)
            val r = better(old.route, route)
            if (r != old.route) store.update(old.copy(route = r, gateway = if (r == Route.RF) null else h.gateway))
            return Result(ack)
        }
        val m = Msg(peer = peer, outgoing = false, text = text, wireId = d.id, at = now, state = MsgState.RECEIVED,
            route = route, gateway = h.gateway, read = false, sentTo = sentTo)
        val id = store.insert(m)
        keep(id, h, now)
        return Result(ack, m.copy(id = id))
    }

    /**
     * The gateway says a phone hasn't opted in, but not which. True if it can only be one: the single phone texted
     * lately that has never answered. That phone's texts are then marked, and any still waiting are not sent.
     */
    private fun refused(id: String?, h: Heard, now: Long): Boolean {
        refusals.entries.removeIf { now - it.value > DUPLICATE_MS }
        if (id != null && id in refusals) return true
        val recent = store.phoneTexts(now - REFUSAL_MS).filter { store.incomingSince(it.peer, 0).isEmpty() }
        val peer = recent.filter { it.tries > 0 }.map { it.peer }.distinct().singleOrNull() ?: return false
        if (id != null) refusals[id] = now
        val hit = recent.filter { it.peer == peer && (it.waiting || it.state == MsgState.DELIVERED) }
        hit.forEach { store.update(it.copy(state = MsgState.NOT_OPTED_IN)) }
        hit.lastOrNull()?.let { keep(it.id, h, now) }
        return true
    }

    /** Not when another user of this app sent it and this copy came through a gateway. */
    private fun mayAck(from: String, h: Heard) =
        from == SmsGateway.CALL || h.route == Route.RF || !h.message.dest.equals(Outgoing.TOCALL, true)

    /** One ack per 30 s for the same message: digipeaters drop identical packets sooner than that anyway. */
    private fun ackOnce(to: String, rawId: String, now: Long, sentTo: String?): Ack? {
        ackedAt.entries.removeIf { now - it.value > 60_000 }
        val key = "$to $rawId ${sentTo ?: ""}"
        ackedAt[key]?.let { if (now - it < ACK_EVERY_MS) return null }
        ackedAt[key] = now
        remember(Aprs.ackInfo(to, rawId))
        return Ack(to, rawId, sentTo)
    }

    private fun keep(id: Long, h: Heard, now: Long) = store.keepPacket(id, now, false, h.outer.raw ?: h.outer.encode(), h.route)

    private fun better(a: Route?, b: Route) = if (a == null || b.ordinal > a.ordinal) b else a

    companion object {
        /** After each try, how long to wait for the ack. After the last one the message fails. */
        val WAITS = longArrayOf(30_000, 60_000, 120_000, 240_000, 60_000)
        /** How long to keep the channel clear for an ack: the other radio has to hear the text, decode it and key up. */
        const val LISTEN_MS = 6_000L
        const val ACK_EVERY_MS = 30_000L
        const val DUPLICATE_MS = 30 * 60_000L
        const val DUPLICATE_NO_ID_MS = 2 * 60_000L
        const val DUPLICATE_POST_MS = 5 * 60_000L
        const val REFUSAL_MS = 15 * 60_000L
        const val EXPIRE_MS = 12 * 3_600_000L
        const val SEND_TIMEOUT = 90_000L
    }
}
