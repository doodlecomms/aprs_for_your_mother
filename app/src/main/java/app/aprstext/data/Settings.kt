package app.aprstext.data

import android.content.Context
import com.michael.aprs.core.Calls
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A named frequency. [network]: digipeaters are asked to repeat, the public ones or someone's own on another frequency. */
data class Preset(val name: String, val hz: Long, val network: Boolean) {
    val mhz get() = String.format(Locale.US, "%.3f", hz / 1e6)
    val title get() = "$name · $mhz"
    /** The public APRS network, the only place an SMS text can reach a gateway. */
    val aprs get() = network && hz == 144_390_000L
    /** What the UV-Pro shows for it, 10 letters at most. */
    val radioName get() = if (aprs) "APRS" else name.take(10)
}

enum class RadioKind { UVPRO, DIGIRIG, DEMO }

data class Config(
    val call: String = "",
    val kind: RadioKind = RadioKind.UVPRO,
    val btAddress: String = "",
    val btName: String = "",
    /** Bluetooth LE, else Classic. */
    val ble: Boolean = true,
    /** The radio's KISS mode instead of its own protocol. */
    val kiss: Boolean = false,
    /** Set the UV-Pro or CAT radio to the chosen frequency. */
    val autoTune: Boolean = true,
    /** The UV-Pro channel group and memory channel, from 0, where this app saves its frequency. */
    val group: Int = 5,
    val channel: Int = 29,
    /** Hamlib model for CAT, 0 for none. */
    val catModel: Int = 0,
    val catName: String = "",
    val catBaud: Int = 38400,
    /** Key over CAT instead of a DigiRig: for radios with their own USB sound card. */
    val catPtt: Boolean = false,
    val txDelayMs: Int = 350,
    val txLevel: Float = 0.5f,
    val presets: List<Preset> = DEFAULTS,
    val preset: Int = 0,
    /** "off", "fillin" or "wide". */
    val digipeater: String = "off",
    val smsNoticeSeen: Boolean = false,
    /** Call signs without a number, and phones, whose messages are dropped. */
    val blocked: Set<String> = emptySet(),
    /** Conversations that don't notify. */
    val muted: Set<String> = emptySet(),
    /** Name the repeaters on a message's page. */
    val showRepeaters: Boolean = false,
    /** Ask digipeaters for three repeats instead of two. */
    val thirdRepeat: Boolean = false,
    /** Conversations where sending no longer asks "radio or cell phone?" first. */
    val confirmed: Set<String> = emptySet(),
    /** Dark or light colours; null follows the phone. */
    val dark: Boolean? = null,
) {
    val current get() = presets.getOrElse(preset) { presets.first() }

    companion object {
        val DEFAULTS = listOf(Preset("APRS North America", 144_390_000, true))

        /** Offered for texting straight from radio to radio: the 2 meter channels long used for packet. */
        val SIMPLEX = listOf(145_010_000L, 145_030_000, 145_050_000, 145_070_000, 145_090_000).mapIndexed { i, hz -> Preset("Simplex ${i + 1}", hz, false) }

        /** A preset that 0.2.0 and earlier saved on the phone. */
        private val DROPPED = Preset("APRS Europe", 144_800_000, true)

        /** Saved [presets] without [DROPPED], and where the chosen one is now (the first, if it was the dropped one). */
        fun clean(presets: List<Preset>, chosen: Int): Pair<List<Preset>, Int> {
            val kept = presets.filter { it != DROPPED }.ifEmpty { DEFAULTS }
            return kept to kept.indexOf(presets.getOrNull(chosen)).coerceAtLeast(0)
        }
    }
}

class Settings(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<Config> = _config

    @Synchronized fun update(f: (Config) -> Config) {
        val c = f(_config.value)
        _config.value = c
        prefs.edit().apply {
            putString("call", c.call); putString("kind", c.kind.name); putString("btAddress", c.btAddress); putString("btName", c.btName)
            putBoolean("ble", c.ble); putBoolean("kiss", c.kiss); putBoolean("autoTune", c.autoTune); putInt("group", c.group); putInt("channel", c.channel)
            putInt("catModel", c.catModel); putString("catName", c.catName); putInt("catBaud", c.catBaud); putBoolean("catPtt", c.catPtt)
            putInt("txDelayMs", c.txDelayMs); putFloat("txLevel", c.txLevel); putInt("preset", c.preset)
            putString("digipeater", c.digipeater); putBoolean("smsNoticeSeen", c.smsNoticeSeen)
            putStringSet("blocked", c.blocked); putStringSet("muted", c.muted); putBoolean("showRepeaters", c.showRepeaters); putBoolean("thirdRepeat", c.thirdRepeat); putStringSet("confirmed", c.confirmed)
            c.dark?.let { putBoolean("dark", it) } ?: remove("dark")
            putString("presets", JSONArray().apply {
                c.presets.forEach { put(JSONObject().put("name", it.name).put("hz", it.hz).put("network", it.network)) }
            }.toString())
        }.apply()
    }

    private fun load(): Config {
        val d = Config()
        val saved = runCatching {
            val a = JSONArray(prefs.getString("presets", null)!!)
            (0 until a.length()).map { a.getJSONObject(it) }.map { Preset(it.getString("name"), it.getLong("hz"), it.getBoolean("network")) }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: d.presets
        val (presets, preset) = Config.clean(saved, prefs.getInt("preset", 0))
        fun s(k: String, v: String) = prefs.getString(k, v) ?: v
        // Calls saved before the app chose the number get it now, once. "None" picked after that is kept.
        if (!prefs.getBoolean("numbered", false)) {
            val call = s("call", "")
            prefs.edit().putBoolean("numbered", true).putString("call", Calls.numbered(call)).commit()
        }
        return Config(
            s("call", ""), runCatching { RadioKind.valueOf(s("kind", d.kind.name)) }.getOrDefault(d.kind), s("btAddress", ""), s("btName", ""),
            prefs.getBoolean("ble", d.ble), prefs.getBoolean("kiss", d.kiss), prefs.getBoolean("autoTune", d.autoTune), prefs.getInt("group", d.group), prefs.getInt("channel", d.channel),
            prefs.getInt("catModel", d.catModel), s("catName", ""), prefs.getInt("catBaud", d.catBaud), prefs.getBoolean("catPtt", d.catPtt),
            prefs.getInt("txDelayMs", d.txDelayMs), prefs.getFloat("txLevel", d.txLevel), presets, preset,
            s("digipeater", d.digipeater), prefs.getBoolean("smsNoticeSeen", false),
            prefs.getStringSet("blocked", null)?.toSet() ?: emptySet(), prefs.getStringSet("muted", null)?.toSet() ?: emptySet(),
            prefs.getBoolean("showRepeaters", d.showRepeaters), prefs.getBoolean("thirdRepeat", d.thirdRepeat), prefs.getStringSet("confirmed", null)?.toSet() ?: emptySet(),
            if (prefs.contains("dark")) prefs.getBoolean("dark", false) else null,
        )
    }

    /** Counts 1 to 99999 and goes round, saved at once so a restart never reuses a recent number. */
    @Synchronized fun nextWireId(): String {
        val n = prefs.getInt("wireId", (100..900).random()) % 99_999 + 1
        prefs.edit().putInt("wireId", n).commit()
        return n.toString()
    }
}
