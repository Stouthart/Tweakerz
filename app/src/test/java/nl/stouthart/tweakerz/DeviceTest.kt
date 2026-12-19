package nl.stouthart.tweakerz

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceTest {
    @Test
    fun uptimeInDaysHoursAndMinutes() {
        assertEquals("0m", uptime(59))
        assertEquals("59m", uptime(3599))
        assertEquals("1h 0m", uptime(3600))
        assertEquals("23h 59m", uptime(86399))
        assertEquals("6d 8h 22m", uptime(6 * 86400 + 8 * 3600 + 22 * 60 + 5))
    }

    @Test
    fun codenameIsTheNewestApart() {
        assertEquals("Cinnamon Bun", codename("Base,Base11,Cupcake,VanillaIceCream,Baklava,CinnamonBun"))
        assertEquals("Baklava", codename("Baklava"))
        assertEquals("", codename(""))
    }

    @Test
    fun patchDateLongOrShort() {
        assertEquals("October 5, 2026", patchDate("2026-10-05", Locale.US, long = true))
        assertEquals("Oct 5, 2026", patchDate("2026-10-05", Locale.US, long = false))
        assertEquals("", patchDate("", Locale.US, long = true))
        assertEquals("", patchDate("2026-13-05", Locale.US, long = false))
    }
}
