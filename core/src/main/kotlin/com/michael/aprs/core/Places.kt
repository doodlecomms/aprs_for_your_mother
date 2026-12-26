package com.michael.aprs.core

import kotlin.math.cos

/**
 * Where a station says it is, and whether its map symbol marks it as a digipeater or gateway. [approximate]: it left
 * digits out on purpose, so it can be up to about a mile off, or more if it left out several.
 */
data class StationAt(val lat: Double, val lon: Double, val relays: Boolean, val approximate: Boolean = false) {
    companion object {
        private val plain = Regex("""^(\d{2})([\d ]{2})\.([\d ]{2})([NSns])(.)(\d{3})([\d ]{2})\.([\d ]{2})([EWew])(.)""")

        /**
         * Reads a position report, plain or compressed. Only used to say in words where repeaters are, so the kinds
         * that trackers send (Mic-E, raw GPS) and objects are left out.
         */
        fun read(info: String): StationAt? {
            val at = when (info.firstOrNull()) {
                '!', '=' -> 1
                '/', '@' -> 8
                // Some older digipeaters put it after other text.
                else -> { if (info.startsWith(":") || info.startsWith("}")) return null; info.take(40).indexOf('!').takeIf { it >= 0 }?.plus(1) ?: return null }
            }
            val s = info.drop(at)
            plain.find(s)?.let { m ->
                val g = m.groupValues
                // Digits blanked on purpose count as the middle of what they hide.
                fun min(a: String, b: String) = if (a[0] == ' ') 30.0 else if (a[1] == ' ') a[0].digitToInt() * 10 + 5.0
                    else a.toInt() + (if (b[0] == ' ') 0.5 else if (b[1] == ' ') b[0].digitToInt() / 10.0 + 0.05 else b.toInt() / 100.0)
                val lat = (g[1].toInt() + min(g[2], g[3]) / 60) * if (g[4].uppercase() == "S") -1 else 1
                val lon = (g[6].toInt() + min(g[7], g[8]) / 60) * if (g[9].uppercase() == "W") -1 else 1
                return of(lat, lon, g[10][0], listOf(g[2], g[3], g[7], g[8]).any { ' ' in it })
            }
            if (s.length < 10 || s[0].isDigit() || s.substring(1, 9).any { it !in '!'..'{' }) return null
            fun n(from: Int) = (from until from + 4).fold(0) { a, i -> a * 91 + (s[i].code - 33) }
            return of(90 - n(1) / 380926.0, -180 + n(5) / 190463.0, s[9])
        }

        private fun of(lat: Double, lon: Double, symbol: Char, approximate: Boolean = false) =
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) null else StationAt(lat, lon, symbol == '#' || symbol == '&', approximate)
    }
}

/** Names a nearby town from a list kept inside the app: lines of latitude, longitude, name and square miles, split by tabs. */
class Places(lines: Sequence<String>) {
    private class Place(val lat: Double, val lon: Double, val name: String, val size: Double)
    private val all = lines.mapNotNull { l -> l.split('\t').takeIf { it.size == 4 }?.let { Place(it[0].toDouble(), it[1].toDouble(), it[2], it[3].toDouble()) } }.toList()

    /** "Boulder, CO": the largest within about 6 miles, as people know that one, or else the nearest. Null if nothing is within about 40 miles, as outside the US. */
    fun near(lat: Double, lon: Double): String? {
        val k = cos(Math.toRadians(lat))
        fun far(p: Place): Double { val y = p.lat - lat; val x = (p.lon - lon) * k; return x * x + y * y }
        all.filter { far(it) < 0.087 * 0.087 }.maxByOrNull { it.size }?.let { return it.name }
        return all.minByOrNull(::far)?.takeIf { far(it) < 0.58 * 0.58 }?.name
    }
}
