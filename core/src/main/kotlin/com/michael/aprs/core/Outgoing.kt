package com.michael.aprs.core

/**
 * The only place that builds the packets this station originates, so the internet rule lives in one spot:
 * everything carries NOGATE, which asks internet gateways to leave it alone, except what goes to the SMS gateway.
 * No setting changes this.
 */
object Outgoing {
    /** This app's own identifier, in the experimental APZ range. */
    const val TOCALL = "APZTXT"
    const val NOGATE = "NOGATE"
    private val DIGIS = listOf("WIDE1-1", "WIDE2-1")
    /** Asks for a third repeat. */
    private val FAR = listOf("WIDE1-1", "WIDE2-2")

    /** [viaDigis]: ask digipeaters to repeat it. NOGATE is always last, or digipeaters would stop at it. */
    fun path(addressee: String, viaDigis: Boolean, far: Boolean = false): List<String> =
        (if (!viaDigis) emptyList() else if (far) FAR else DIGIS) + (if (addressee == SmsGateway.CALL) emptyList() else listOf(NOGATE))

    fun message(my: String, to: String, wire: String, id: String?, viaDigis: Boolean, far: Boolean = false) =
        frame(my, to, Aprs.messageInfo(to, wire, id), viaDigis, far)

    fun ack(my: String, to: String, rawId: String, viaDigis: Boolean, far: Boolean = false) =
        frame(my, to, Aprs.ackInfo(to, rawId), viaDigis, far)

    private fun frame(my: String, to: String, info: String, viaDigis: Boolean, far: Boolean) =
        Ax25Frame(my.uppercase(), TOCALL, path(to.uppercase(), viaDigis, far), info.toByteArray(Charsets.ISO_8859_1))
}
