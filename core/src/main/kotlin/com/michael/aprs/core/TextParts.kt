package com.michael.aprs.core

/** Fitting text into APRS messages, and putting the parts back together. Limits count UTF-8 bytes, not letters. */
object TextParts {
    const val MAX_BYTES = 67
    const val MAX_PARTS = 9

    fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    /** Characters APRS keeps for itself, swapped for the nearest thing; line breaks become spaces. */
    fun clean(s: String) = buildString {
        for (c in s) append(when (c) { '{' -> '('; '}' -> ')'; '|' -> '/'; '~' -> '-'; '\n', '\r', '\t' -> ' '; else -> c })
    }.filter { it.code >= 0x20 && it.code !in 0x7F..0x9F }.trim()

    /**
     * Splits [text] into messages, each starting with [prefix] and, when there's more than one, ending with a
     * counter like " (1/3)". Null if it needs more than [maxParts].
     */
    fun split(text: String, prefix: String = "", maxParts: Int = MAX_PARTS): List<String>? {
        val t = clean(text)
        val room = MAX_BYTES - bytes(prefix)
        if (bytes(t) <= room) return listOf(prefix + t)
        val chunks = chunk(t, room - " (1/9)".length)
        if (chunks.size > maxParts) return null
        return chunks.mapIndexed { i, c -> "$prefix$c (${i + 1}/${chunks.size})" }
    }

    /** Breaks at spaces where it can, and never inside a character. */
    private fun chunk(t: String, room: Int): List<String> {
        val out = mutableListOf<String>()
        var rest = t
        while (bytes(rest) > room) {
            var end = 0
            var used = 0
            while (end < rest.length) {
                val cp = rest.codePointAt(end)
                val n = bytes(String(Character.toChars(cp)))
                if (used + n > room) break
                used += n
                end += Character.charCount(cp)
            }
            val space = rest.lastIndexOf(' ', end)
            val cut = if (space >= end / 2 && space > 0) space else end
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    data class Part(val text: String, val index: Int, val count: Int)

    private val after = Regex("""^(.*?) ?\((\d)/(\d)\)$""", RegexOption.DOT_MATCHES_ALL)
    private val before = Regex("""^\((\d)/(\d)\) (.*)$""", RegexOption.DOT_MATCHES_ALL)

    /** Reads a counter at the end (this app, APRS++) or at the start (HTCommander). Null if there's none. */
    fun part(text: String): Part? {
        fun ok(t: String, i: String, n: String) = Part(t, i.toInt(), n.toInt()).takeIf { it.count in 2..9 && it.index in 1..it.count }
        after.find(text)?.let { return ok(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        before.find(text)?.let { return ok(it.groupValues[3], it.groupValues[1], it.groupValues[2]) }
        return null
    }
}
