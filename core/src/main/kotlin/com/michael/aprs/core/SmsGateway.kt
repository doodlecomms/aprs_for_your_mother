package com.michael.aprs.core

/**
 * Texting ordinary phones through the volunteer APRS.wiki gateway, the one thing here that needs the internet
 * (the gateway's, not the phone's). A text to a phone is an APRS message to "SMS" that starts with "@number ".
 * Replies come back the same way. Phone conversations are kept under "@number".
 */
object SmsGateway {
    const val CALL = "SMS"
    const val WEBSITE = "https://aprs.wiki"
    /** Asks the gateway for replies that didn't get through. */
    const val FETCH = "APRSM"

    fun isPhone(peer: String) = peer.startsWith("@")
    fun addressee(peer: String) = if (isPhone(peer)) CALL else peer
    fun prefix(peer: String) = if (isPhone(peer)) "$peer " else ""

    /**
     * "@5551234567" for a number typed any usual way, or null. The gateway takes 10 digits for the US, Canada and
     * Puerto Rico, 11 for Australia (61…) and 12 for the UK (44…).
     */
    fun peer(typed: String): String? {
        if (typed.any { it.isLetter() }) return null
        val d = typed.filter { it in '0'..'9' }
        return when {
            d.length == 11 && d[0] == '1' -> "@" + d.substring(1)
            d.length == 10 && d[0] in '2'..'9' -> "@$d"
            d.length == 11 && d.startsWith("61") -> "@$d"
            d.length == 12 && d.startsWith("44") -> "@$d"
            else -> null
        }
    }

    fun show(peer: String): String {
        val d = peer.removePrefix("@")
        return if (d.length == 10) "(${d.substring(0, 3)}) ${d.substring(3, 6)}-${d.substring(6)}" else "+$d"
    }

    private val reply = Regex("""^@(\d{10,12})[ :]+(.*)$""", RegexOption.DOT_MATCHES_ALL)

    /** A reply from the gateway: which phone, and what it said. Null for the gateway's own notices. */
    fun parseReply(text: String): Pair<String, String>? {
        val m = reply.find(text.trim()) ?: return null
        val peer = peer(m.groupValues[1]) ?: return null
        return peer to m.groupValues[2].trim()
    }

    private val refusal = Regex("""not[ -]opted[ -]?in""", RegexOption.IGNORE_CASE)

    /** "NUMBER NOT OPTED IN! https://aprs.wiki". It doesn't say which number. */
    fun isRefusal(text: String) = refusal.containsMatchIn(text)

    fun invite(myCall: String) = "Hi, it's $myCall. I can text you over ham radio, but you have to say yes first. " +
        "Sign up with your mobile number at $WEBSITE and answer the text it sends you. After that my messages can reach you. " +
        "They go over the air unencrypted, so please keep private things out of them."
}
