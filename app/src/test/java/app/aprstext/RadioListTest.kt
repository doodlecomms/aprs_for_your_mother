package app.aprstext

import io.github.x0rro.xara.HamlibModels
import org.junit.Assert.*
import org.junit.Test

class RadioListTest {
    @Test fun `offers radios that send FM on 2 meters or 70 centimeters`() {
        // FT-857, FT-818, FT-991, TS-2000, TM-D710, IC-705, IC-9700, ID-5100, D578A
        for (id in listOf(1022, 1041, 1035, 2014, 2034, 3085, 3081, 3071, 37001)) assertTrue("$id", HamlibModels.fm2mOr70cm(id))
    }

    @Test fun `leaves out radios that don't`() {
        // FT-891, FT-710, TS-590S, K4, QMX, truSDX, IC-7300, IC-7610, G90, X6200, TX-500, IC-765, IC-375 (220), IC-1275 (1.2 GHz), Thetis
        for (id in listOf(1036, 1049, 2031, 2047, 2057, 2055, 3073, 3078, 3088, 3091, 2050, 3029, 3005, 3002, 2054)) assertFalse("$id", HamlibModels.fm2mOr70cm(id))
    }
}
