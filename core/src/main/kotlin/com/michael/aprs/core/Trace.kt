package com.michael.aprs.core

/** The stations a packet names on its way here, in words a person can follow. */
object Trace {
    const val UNNAMED = "unnamed repeater"
    private val GENERIC = Regex("(WIDE|TRACE)\\d?(-\\d+)?|RELAY|ECHO|GATE|TEMP\\d?|NOGATE|RFONLY")

    /** The repeaters that relayed [f], in order. One that didn't sign its work is [UNNAMED]. */
    fun repeaters(f: Ax25Frame): List<String> {
        val used = f.path.take(f.path.indexOfLast { it.endsWith("*") } + 1).map { it.trimEnd('*').uppercase() }.filterNot(Provenance::isInternetMark)
        return used.mapIndexedNotNull { i, hop ->
            when {
                !GENERIC.matches(hop) -> hop
                // "N0DIG*,WIDE1*" is one repeater: its call, then the request it answered.
                i > 0 && !GENERIC.matches(used[i - 1]) -> null
                else -> UNNAMED
            }
        }
    }

    /** The repeaters and gateway [h] names, for saying where they are. */
    fun stations(h: Heard): List<String> = (listOfNotNull(h.gateway?.uppercase()) + repeaters(h.outer)).filter { it != UNNAMED }.distinct()

    /** A repeated copy of our own text: "You → N0DIG". */
    fun ours(h: Heard): String = (listOf("You") + repeaters(h.outer)).joinToString(" → ")

    /** Something another station sent us: "N0AAA → N0DIG → You", with "internet" where it was used. */
    fun toUs(h: Heard): String = buildList {
        add(if (h.message.source.equals(SmsGateway.CALL, true)) "SMS gateway" else h.message.source.uppercase())
        when (h.route) { Route.INTERNET -> add("internet"); Route.UNKNOWN -> add("not known"); Route.RF -> {} }
        h.gateway?.let { add(it.uppercase()) }
        addAll(repeaters(h.outer))
        add("You")
    }.joinToString(" → ")
}
