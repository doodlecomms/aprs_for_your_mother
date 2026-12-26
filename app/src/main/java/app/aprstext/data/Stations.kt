package app.aprstext.data

import android.content.Context
import com.michael.aprs.core.Heard
import com.michael.aprs.core.Places
import com.michael.aprs.core.StationAt
import com.michael.aprs.core.Trace
import java.util.zip.GZIPInputStream

/**
 * Where repeaters and gateways are, from what they announce by radio. Nobody else's position is kept, and nothing is
 * looked up online: the towns are a list inside the app (US Census Bureau, public domain).
 */
class Stations(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("stations", Context.MODE_PRIVATE)
    private val seen = HashSet<String>()
    private val places by lazy { GZIPInputStream(ctx.assets.open("places.bin")).bufferedReader().useLines { Places(it) } }

    fun heard(h: Heard) {
        if (seen.size < 5000) seen += Trace.stations(h)
        val p = StationAt.read(h.message.infoText) ?: return
        val call = h.message.source.uppercase()
        val at = "${p.lat} ${p.lon}" + if (p.approximate) " $APPROXIMATE" else ""
        if ((p.relays || call in seen) && prefs.getString(call, null) != at && (prefs.contains(call) || prefs.all.size < 3000)) prefs.edit().putString(call, at).apply()
    }

    /** Latitude and longitude it last announced by radio, or null. */
    fun at(call: String): Pair<Double, Double>? =
        prefs.getString(call, null)?.split(' ')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }

    /** Whether it left digits out of the position it announced. */
    fun approximate(call: String) = prefs.getString(call, null)?.endsWith(APPROXIMATE) == true

    /** "near Boulder, CO". Reads the town list, so not for the main thread. */
    fun place(call: String): String {
        val (lat, lon) = at(call) ?: return "hasn't said where it is yet"
        return places.near(lat, lon)?.let { "near $it" } ?: String.format(java.util.Locale.US, "at %.2f, %.2f", lat, lon)
    }

    private companion object { const val APPROXIMATE = "approximate" }
}
