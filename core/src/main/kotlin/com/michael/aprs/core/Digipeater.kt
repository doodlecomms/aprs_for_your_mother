package com.michael.aprs.core

/**
 * Deciding whether to relay a packet heard on the radio, and how its path changes, the way APRS digipeaters do
 * (the "New-N paradigm"). Never relays our own packets or one we've already relayed.
 */
object Digipeater {
    enum class Mode {
        OFF,
        /** Fill-in: only WIDE1-1, the first hop a mobile or handheld asks for. Fine for a home or field station. */
        FILL_IN,
        /** Also WIDE2-N, for a station covering a gap; paths asking for more than two hops are not relayed. */
        WIDE,
    }

    private val wide = Regex("""^WIDE([1-7])-([1-7])$""")
    private const val MAX_PATH = 8

    /** The frame to transmit to relay [f], or null if it shouldn't be relayed. */
    fun relay(f: Ax25Frame, myCall: String, mode: Mode): Ax25Frame? {
        if (mode == Mode.OFF || myCall.isBlank()) return null
        val me = myCall.uppercase()
        if (f.source.equals(me, true)) return null
        val used = f.path.indexOfLast { it.endsWith("*") }
        // Already relayed by us (our call among the used hops).
        if (f.path.take(used + 1).any { it.trimEnd('*').equals(me, true) }) return null
        val i = used + 1
        if (i >= f.path.size) return null
        val next = f.path[i].uppercase()
        val path = f.path.toMutableList()

        // Addressed to us by name: just mark it used.
        if (next == me) {
            path[i] = "$me*"
            return f.copy(path = path)
        }
        val m = wide.matchEntire(next) ?: return null
        val n = m.groupValues[1].toInt(); val hops = m.groupValues[2].toInt()
        if (hops > n) return null                       // malformed (e.g. WIDE1-3)
        when (mode) {
            Mode.FILL_IN -> if (n != 1) return null
            Mode.WIDE -> if (n > 2) return null           // WIDE3-3 and up: too far for a station like this
            Mode.OFF -> return null
        }
        val left = hops - 1
        path[i] = if (left > 0) "WIDE$n-$left" else "WIDE$n*"
        // Our call goes in front of the hop (a trace of who relayed it) if the path has room.
        if (path.size < MAX_PATH) path.add(i, "$me*")
        return f.copy(path = path)
    }

    fun mode(s: String) = when (s) { "fillin" -> Mode.FILL_IN; "wide" -> Mode.WIDE; else -> Mode.OFF }
}
