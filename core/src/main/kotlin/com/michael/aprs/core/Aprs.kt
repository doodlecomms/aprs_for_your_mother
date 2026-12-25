package com.michael.aprs.core

/**
 * APRS text messages: reading and building them. Cut down from APRS++'s Aprs.kt: positions, weather, objects and
 * the internet passcode are left out, since this app only carries text messages.
 */
sealed class AprsData {
    /**
     * [id] is the message number to match on. [rawId] is everything after the '{', which is what an ack must echo:
     * APRS 1.1 says a message numbered "MM}AA" is acknowledged with "ackMM}AA".
     */
    data class Message(val addressee: String, val text: String, val id: String?, val replyAck: String? = null, val rawId: String? = id) : AprsData()
    data class Ack(val addressee: String, val id: String) : AprsData()
    data class Rej(val addressee: String, val id: String) : AprsData()
    data class Other(val text: String) : AprsData()
}

object Aprs {
    fun parseInfo(info: String): AprsData =
        (if (info.startsWith(":")) parseMessage(info) else null) ?: AprsData.Other(info)

    private val ack = Regex("""^(ack|rej)([A-Za-z0-9]{1,5})(\}[A-Za-z0-9]{0,5})?\s*$""")

    private fun parseMessage(info: String): AprsData? {
        if (info.length < 11 || info[10] != ':') return null
        val to = info.substring(1, 10).trim()
        val body = info.substring(11)
        ack.find(body)?.let {
            val id = it.groupValues[2]
            return if (it.groupValues[1] == "ack") AprsData.Ack(to, id) else AprsData.Rej(to, id)
        }
        val brace = body.lastIndexOf('{')
        if (brace >= 0 && body.length - brace in 2..12) {
            val tail = body.substring(brace + 1).trim()
            val id = tail.substringBefore('}')
            if (id.isNotEmpty()) return AprsData.Message(
                to, utf8(body.substring(0, brace)), id, tail.substringAfter('}', "").ifEmpty { null }, tail,
            )
        }
        return AprsData.Message(to, utf8(body), null)
    }

    /** [s] read as UTF-8 if its bytes are valid UTF-8 with something beyond plain ASCII; otherwise as it is. */
    fun utf8(s: String): String {
        if (s.all { it.code < 0x80 } || s.any { it.code > 0xFF }) return s
        val bytes = s.toByteArray(Charsets.ISO_8859_1)
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return runCatching { dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrDefault(s)
    }

    /** The info field is one character per byte; people's words go in as UTF-8. */
    fun messageInfo(to: String, text: String, id: String?): String =
        ":" + to.uppercase().padEnd(9).take(9) + ":" + String(text.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1) + (id?.let { "{$it" } ?: "")

    fun ackInfo(to: String, rawId: String) = ":" + to.uppercase().padEnd(9).take(9) + ":ack$rawId"

    private val call = Regex("""^(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-Z0-9]{3,6}(-([1-9]|1[0-5]))?$""")

    /** An amateur-style call sign, with an optional SSID of 1 to 15. */
    fun isValidCall(s: String) = call.matches(s.uppercase())
}
