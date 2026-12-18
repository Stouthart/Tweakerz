package nl.stouthart.tweakerz

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActionsTest {
    @Test
    fun freedMemory() {
        assertEquals(0 to 200, freed("1000000\n0\n1204800\n")) // kB in, MB out
        assertEquals(1 to -1, freed("1000000\n1\n998976"))
        assertNull(freed("1000000\n0\n")) // The second sample missing
        assertNull(freed("sed: not found\n0\n1000000"))
    }

    @Test
    fun printedKeepsTheFirstLinesIndent() {
        assertEquals(" 1876 MB  a\n  337 MB  b", printed("\n \n 1876 MB  a\n  337 MB  b \n\n"))
        assertEquals("", printed(" \n\n"))
    }

    @Test
    fun scriptSetsSelfAndTheApp() {
        assertEquals("self='nl.stouthart.tweakerz'\nid", script("nl.stouthart.tweakerz", null, "id"))
        assertEquals("self='t'\napp='com.spotify.music'\nam stop-app \"\$app\"",
            script("t", "com.spotify.music", "am stop-app \"\$app\""))
    }

    @Test
    fun appsByNameOrPackage() {
        val apps = listOf(App("com.spotify.music", "Spotify", system = false, on = true),
            App("com.android.chrome", "Chrome", system = true, on = false))
        assertEquals(listOf("Spotify"), appsMatching(apps, "", all = false).map { it.label })
        assertEquals(listOf("Spotify", "Chrome"), appsMatching(apps, " ", all = true).map { it.label })
        assertEquals(listOf("Chrome"), appsMatching(apps, "ANDROID", all = true).map { it.label })
        assertEquals(listOf("Spotify"), appsMatching(apps, "spot", all = true).map { it.label })
        assertEquals(emptyList<App>(), appsMatching(apps, "chrome", all = false))
    }

    @Test
    fun measureRunsTheCommandSilently() {
        assertEquals("m(){ $MEMORY;};m;{\ntrue # Done\n} >/dev/null 2>&1;echo \$?;sleep 4;m", measure("true # Done"))
        assertEquals("m(){ $STORAGE;};m;{\nx\n} >/dev/null 2>&1;echo \$?;sleep 0;m", measure("x", STORAGE, settle = 0))
    }

    @Test
    fun gigabytesAsTheGaugesShowThem() {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            assertEquals("7.6 GB", gigabytes(7_640_000_000))
            assertEquals("0.0 GB", gigabytes(0))
            assertEquals("256 GB", gigabytes(256_000_000_000))
        } finally {
            Locale.setDefault(was)
        }
    }
}
