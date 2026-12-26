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

    /**
     * Radios that transmit FM on 2 meters or 70 centimeters as they come, by Hamlib model number. Kept by hand, because
     * Hamlib's own band lists are wrong for some: they give the HF-only Xiegu G90 2 meter FM, and the AnyTone D578 none.
     * Radios that only do it with an optional module (FT-767GX, K3, K3S, KX3) are left out.
     */
    private val FM_2M_70CM = setOf(
        1001, 1038, // Yaesu FT-847, FT-847UNI
        1010, 1020, 1021, 1022, // FT-736R, FT-817, FT-100, FT-857
        1023, 1043, 1035, 1041, 1051, // FT-897, FT-897D, FT-991, FT-818, FTX-1
        2006, 2007, 2008, 2014, // Kenwood TS-711, TS-790, TS-811, TS-2000
        2017, 2019, 2020, 2023, 2033, 2042, // TH-D7A, TH-F6A, TH-F7E, TH-G71, TH-D72A, TH-D74
        2026, 2027, 2034, 2035, // TM-D700, TM-V7, TM-D710(G), TM-V71(A)
        2046, // Hilberling PT-8000A
        3003, 3004, 3006, 3007, // Icom IC-271, IC-275, IC-471, IC-475
        3009, 3010, 3011, 3023, 3046, // IC-706, IC-706MkII, IC-706MkIIG, IC-746, IC-746PRO
        3032, 3034, 3035, 3044, 3068, 3081, // IC-820H, IC-821H, IC-970, IC-910, IC-9100, IC-9700
        3060, 3070, 3085, 3090, // IC-7000, IC-7100, IC-705, IC-905
        3065, 3071, 3072, 3082, 3083, 3084, 3093, // IC-92D, ID-5100, IC-2730, ID-4100, ID-31, ID-51, ID-52
        22001, // TAPR DSP-10
        28001, // Philips/Simoco PRM8060
        31001, 31002, // Dorji DRA818V, DRA818U
        37001, // AnyTone D578A
        40001, 40002, // GUOHETEC PMR-171, Q900
    )

    fun fm2mOr70cm(id: Int): Boolean = id in FM_2M_70CM

    /** The models to choose from: those that can send FM on 2 meters or 70 centimeters.
     *  One chosen earlier keeps working ([find]). [simulated]: also offer Hamlib's simulated radio. */
    fun offered(simulated: Boolean): List<RadioModel>? = all()?.filter { m ->
        if (m.support == RadioSupport.SIMULATED) simulated else fm2mOr70cm(m.id)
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
