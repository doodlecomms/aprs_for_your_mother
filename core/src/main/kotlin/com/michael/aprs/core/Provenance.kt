package com.michael.aprs.core

/**
 * How a packet got here, as far as the packet itself shows.
 * [RF] means no sign of the internet was found. It is not proof: a gateway can leave its marks out.
 */
enum class Route { UNKNOWN, INTERNET, RF }

/** A frame as heard, with what it carries. [message] is the inner packet when a gateway wrapped it. */
class Heard(val outer: Ax25Frame, val message: Ax25Frame, val data: AprsData, val route: Route, val gateway: String?)

/**
 * Works out where a packet came from before anything else looks at it. APRS++ unwrapped gateway packets and forgot
 * the wrapper, so an ack that came over the internet looked like one heard on the radio.
 * The rules follow HTCommander's packet classifier (Apache-2.0, Ylian Saint-Hilaire).
 */
object Provenance {
    /** TCPIP, TCPXX or a qA? entry: the packet has been on the internet. */
    fun isInternetMark(hop: String): Boolean {
        val h = hop.trimEnd('*').uppercase()
        return h == "TCPIP" || h == "TCPXX" || (h.length == 3 && h.startsWith("QA"))
    }

    private val NAME = Regex("[A-Za-z0-9]{1,9}(-[A-Za-z0-9]{1,2})?")
    private val HOP = Regex("[A-Za-z0-9-]+\\*?")
    private fun isName(s: String) = s.length <= 9 && NAME.matches(s)

    /** Marks in the packet as heard. A TCPIP that no station has used yet proves nothing: gateways mark theirs as used. */
    private fun marksOnAir(f: Ax25Frame): Route {
        val used = f.path.indexOfLast { it.endsWith("*") }
        val marks = f.path.withIndex().filter { isInternetMark(it.value) }
        return when {
            marks.isEmpty() -> Route.RF
            marks.any { (i, hop) -> i <= used || !hop.startsWith("TCP", true) } -> Route.INTERNET
            else -> Route.UNKNOWN
        }
    }

    /** Marks in a packet inside a gateway's wrapper. A header that isn't well formed can't be trusted either way. */
    private fun marksInside(f: Ax25Frame): Boolean =
        isName(f.dest) && f.path.all(HOP::matches) && (f.path.any(::isInternetMark) ||
            // ",N0IGT-10,I": the older way for a gateway to say it put the packet on the internet.
            (f.path.size >= 2 && f.path.last() == "I" && Aprs.isValidCall(f.path[f.path.size - 2].trimEnd('*'))))

    fun read(frame: Ax25Frame): Heard {
        var f = frame
        var wrapped = false
        val onAir = marksOnAir(frame)
        var internet = onAir == Route.INTERNET
        // "}" is a third-party packet: another whole packet inside. Never more than a few deep.
        for (depth in 0 until 3) {
            val t = f.infoText
            if (!t.startsWith("}")) break
            wrapped = true
            // No station can have a sender like "hi there", so what follows isn't a message from anyone.
            f = Ax25Frame.fromTnc2(t.substring(1))?.takeIf { isName(it.source) } ?: break
            internet = internet || marksInside(f)
        }
        val route = when {
            internet -> Route.INTERNET
            wrapped -> Route.UNKNOWN
            else -> onAir
        }
        return Heard(frame, f, Aprs.parseInfo(f.infoText), route, if (wrapped) frame.source else null)
    }
}
