package io.github.x0rro.xara

/** How far a radio model has been checked with Gateway. */
enum class RadioSupport(val label: String) {
    TESTED("Tested"),
    EXPERIMENTAL("Experimental – not verified on hardware"),
    UNTESTED("Untested – provided by Hamlib"),
    SIMULATED("Simulated radio, for testing"),
}

/** One radio in the picker. */
data class RadioModel(val id: Int, val manufacturer: String, val name: String, val support: RadioSupport, val transmits: Boolean = true) {
    val title: String get() = "$manufacturer $name"
}

/**
 * Every radio this Hamlib build can drive over a USB serial adapter, read from libhamlib at run
 * time (not a fixed list). Only serial (CAT) models are offered: network-only, GPIO, CM108 and
 * libusb-only backends can't work through Android USB serial (and this build has no libusb).
 */
object HamlibModels {
    private const val QMX_MODEL = 2057

    /** Checked on real hardware with Gateway's predecessor (the xara Android app): FT-857D, QMX. */
    private val TESTED = setOf(1022, QMX_MODEL)

    @Volatile private var cache: List<RadioModel>? = null

    /** Hamlib's version, or null if it cannot load on this phone. */
    fun version(): String? = if (HamlibRig.load()) HamlibRig.version() else null

    /** Marked as transceivers by Hamlib, but no radio a phone on a cable can send Winlink mail with. */
    private val NOT_FOR_WINLINK = setOf(
        2038, // Elecraft XG3: a signal generator
        2048, // FlexRadio/Apache PowerSDR: a program on a computer
        2054, // TAPR Thetis: a program on a computer
        2040, // OpenHPSDR PiHPSDR: a program on a computer
        2056, // SDR Radio SDRConsole: a program on a computer
        36001, // MDS 4710: an industrial data radio
        36002, // MDS 9710: an industrial data radio
        35001, // GOMSPACE GS100: a satellite radio
    )

    /** The models to choose from: [all] without receivers, scanners, test equipment and [NOT_FOR_WINLINK].
     *  One chosen earlier keeps working ([find]). [simulated]: also offer Hamlib's simulated radio. */
    fun offered(simulated: Boolean): List<RadioModel>? = all()?.filter { m ->
        if (m.support == RadioSupport.SIMULATED) simulated else m.transmits && m.id !in NOT_FOR_WINLINK
    }

    /** Every serial model, tested ones first; null if Hamlib cannot load on this phone. */
    fun all(): List<RadioModel>? = cache ?: run {
        if (!HamlibRig.load()) return null
        HamlibRig.models().map { m ->
            val support = when {
                m.id == HamlibRig.DUMMY_MODEL -> RadioSupport.SIMULATED
                m.id in TESTED -> RadioSupport.TESTED
                // Hamlib's (tr)uSDX CAT model: CAT over USB serial only; never verified with Gateway.
                m.name.contains("uSDX", ignoreCase = true) -> RadioSupport.EXPERIMENTAL
                else -> RadioSupport.UNTESTED
            }
            RadioModel(m.id, m.manufacturer, m.name, support, m.transmits)
        }.sortedBy { it.support.ordinal }.also { cache = it }
    }

    fun find(id: Int): RadioModel? = all()?.firstOrNull { it.id == id }

    /**
     * Radios with their own USB sound card: they plug straight into the phone, with no DigiRig, and are keyed over
     * CAT. Names as Hamlib has them, letters and digits only.
     */
    private val OWN_SOUND = setOf(
        "QMX", "QDX",
        "IC705", "IC7100", "IC7200", "IC7300", "IC7300MK2", "IC7410", "IC7600", "IC7610", "IC7760", "IC78507851", "IC905", "IC9100", "IC9700",
        "FT991", "FT710", "FTDX10", "FTDX3000", "FTDX101D", "FTDX101MP", "FTX1",
        "TS590S", "TS590SG", "TS890S", "TS990S",
        "K3S", "K4", "X6100", "X6200",
    )

    internal fun ownSound(name: String) = name.uppercase().filter { it.isLetterOrDigit() } in OWN_SOUND

    fun hasOwnSound(id: Int): Boolean = id == QMX_MODEL || find(id)?.let { ownSound(it.name) } == true

    /** The CAT speed a tested radio is set to: the FT-857D at 38400 (its CAT RATE menu). */
    private val PREFERRED_BAUD = mapOf(1022 to 38400)

    /** A baud rate for [id]: a tested radio's own speed; else [current] when the radio accepts it,
     *  else the model's highest. */
    fun baudFor(id: Int, current: Int): Int {
        PREFERRED_BAUD[id]?.let { return it }
        val info = HamlibRig.modelInfo(id) ?: return current
        if (!info.serial || info.rateMax <= 0) return current
        return if (current in info.rateMin..info.rateMax) current else info.rateMax
    }

    const val UNTESTED_NOTE = "Untested radios use Hamlib's standard CAT protocol over a USB serial cable. They may " +
        "need settings changes (baud rate on the radio and here, PTT line). FieldMail makes no claim that an untested " +
        "radio works."
}
