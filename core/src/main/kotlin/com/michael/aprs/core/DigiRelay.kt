package com.michael.aprs.core

/** Which heard packets to repeat, each at most once in 30 seconds. The path rules are in [Digipeater]. */
class DigiRelay {
    private val recent = LinkedHashMap<String, Long>()

    fun offer(f: Ax25Frame, myCall: String, mode: Digipeater.Mode, now: Long): Ax25Frame? {
        val out = Digipeater.relay(f, myCall, mode) ?: return null
        recent.entries.removeIf { now - it.value >= 30_000 }
        val key = f.source + ">" + f.dest + ":" + f.infoText
        if (key in recent) return null
        recent[key] = now
        return out
    }
}
