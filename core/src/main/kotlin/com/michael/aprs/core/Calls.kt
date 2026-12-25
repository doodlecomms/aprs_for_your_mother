package com.michael.aprs.core

/**
 * The one public conversation: messages sent to a group name every APRS radio knows instead of to a call sign.
 * Heard by everyone in range, confirmed by nobody, and sent once.
 */
object PublicChat {
    /** What our posts are addressed to, and the conversation's key. Not a possible call sign (no digit). */
    const val KEY = "ALL"
    /** The default groups in the APRS spec. */
    val GROUPS = setOf("ALL", "CQ", "QST")
    /** Every post is repeated over a wide area, so keep them short. */
    const val MAX_PARTS = 3
}

/** Call signs and the number after the dash (the SSID), which tells one person's stations apart. */
object Calls {
    /**
     * The number everyone on this app gets, whatever their radio, so a call sign alone is enough to reach another user.
     * There's no registry to ask. Not -5 (APRSdroid's default) or -7 (handhelds, such as the UV-Pro's own APRS): with two
     * stations on one number, one can confirm a message the other never got. The APRS guide leaves -15 generic.
     */
    const val AUTO = 15

    fun base(call: String) = call.uppercase().substringBefore('-')
    fun number(call: String) = call.substringAfter('-', "0").toIntOrNull() ?: 0
    fun withNumber(call: String, n: Int) = base(call) + if (n == 0) "" else "-$n"

    /** What a block applies to: every station of a call sign, or one phone. */
    fun blockKey(peer: String) = if (SmsGateway.isPhone(peer)) peer else base(peer)

    /** [call] with our automatic number if it has none; one that has a number, or no call at all, stays as it is. */
    fun numbered(call: String) = if (call.isEmpty() || '-' in call) call else withNumber(call, AUTO)
}
