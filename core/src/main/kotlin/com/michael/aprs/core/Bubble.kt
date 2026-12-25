package com.michael.aprs.core

/** One bubble in a chat: a message, or the parts of a long one shown together. */
data class Bubble(val messages: List<Msg>, val text: String, val missing: Int) {
    val first get() = messages.first()
    val outgoing get() = first.outgoing

    /** The parts' overall state: any trouble shows first, and it's delivered only when every part is. */
    val state: MsgState get() {
        val s = messages.map { it.state }
        return listOf(MsgState.NOT_OPTED_IN, MsgState.FAILED, MsgState.REJECTED, MsgState.STOPPED, MsgState.PENDING, MsgState.SENT, MsgState.REPEATED, MsgState.POSTED).firstOrNull { it in s } ?: s.first()
    }

    /** RF only if every part was RF. Null while it isn't known for all of them yet. */
    val route: Route? get() {
        val r = messages.map { it.route }
        return when {
            Route.INTERNET in r -> Route.INTERNET
            null in r -> null
            Route.UNKNOWN in r -> Route.UNKNOWN
            else -> Route.RF
        }
    }

    companion object {
        private const val TOGETHER_MS = 15 * 60_000L

        /** [messages] of one conversation, oldest first. */
        fun list(messages: List<Msg>): List<Bubble> {
            val out = mutableListOf<MutableList<Pair<Msg, TextParts.Part?>>>()
            for (m in messages) {
                val p = TextParts.part(m.text)
                val home = if (p == null) null else out.lastOrNull { g ->
                    val (m0, p0) = g.first()
                    p0 != null && m0.outgoing == m.outgoing && m0.from == m.from && p0.count == p.count &&
                        if (m.outgoing) m.group != 0L && m.group == m0.group
                        else m.at - m0.at < TOGETHER_MS && g.none { it.second!!.index == p.index }
                }
                if (home != null) home += m to p else out += mutableListOf(m to p)
            }
            return out.map { g ->
                val count = g.first().second?.count
                // A lone "(1/3)" someone typed stays as written.
                if (count == null || (g.size == 1 && g[0].first.outgoing)) Bubble(g.map { it.first }, g.first().first.text, 0)
                else {
                    val s = g.sortedBy { it.second!!.index }
                    val have = s.associate { it.second!!.index to it.second!!.text }
                    Bubble(s.map { it.first }, (1..count).joinToString(" ") { have[it] ?: "…" }, count - s.size)
                }
            }
        }
    }
}
