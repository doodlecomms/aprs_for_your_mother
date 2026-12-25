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

    fun read(frame: Ax25Frame): Heard {
        var f = frame
        var wrapped = false
        var internet = f.path.any(::isInternetMark)
        // "}" is a third-party packet: another whole packet inside. Never more than a few deep.
        for (depth in 0 until 3) {
            val t = f.infoText
            if (!t.startsWith("}")) break
            wrapped = true
            f = Ax25Frame.fromTnc2(t.substring(1)) ?: break
            internet = internet || f.path.any(::isInternetMark)
        }
        val route = when {
            internet -> Route.INTERNET
            wrapped -> Route.UNKNOWN
            else -> Route.RF
        }
        return Heard(frame, f, Aprs.parseInfo(f.infoText), route, if (wrapped) frame.source else null)
    }
}
