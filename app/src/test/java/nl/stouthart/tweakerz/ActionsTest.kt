package nl.stouthart.tweakerz

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun anExitEndsOnlyTheMeasuredCommand() {
        for (exit in listOf(0, 7)) {
            val line = measure("echo hidden; exit $exit # Done", "echo 1024", settle = 0)
            val out = ProcessBuilder("sh", "-c", line).start().inputStream.bufferedReader().use { it.readText() }
            assertEquals(exit to 0, freed(out))
        }
    }

    @Test
    fun measureRunsTheCommandSilently() {
        assertEquals("m(){ $MEMORY;};m;(\ntrue # Done\n) >/dev/null 2>&1;echo \$?;sleep 4;m", measure("true # Done"))
        assertEquals("m(){ $STORAGE;};m;(\nx\n) >/dev/null 2>&1;echo \$?;sleep 0;m", measure("x", STORAGE, settle = 0))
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

    @Test
    fun aConfirmedStepSaysItBegan() {
        val say = "echo '$BEGUN' >&3"
        assertEquals("(\na\n) &&\n(\n$say\nsvc power reboot\n) &&\n(\nb\n)",
            chained(listOf("a" to false, "svc power reboot" to true, "b" to true), whole = false))
        assertEquals("(\n$say\na\n) &&\n(\nb\n)", chained(listOf("a" to false, "b" to false), whole = true))
        assertEquals("(\na\n)", chained(listOf("a" to false), whole = false)) // None confirms: no word
        assertEquals("$say\nreboot", begun("reboot"))
    }

    @Test
    fun theBeginGetsPastTheMeasuresSilence() { // As the app sends it, in a shell here: Android's is mksh
        val script = "exec 3>&1\n" + measure(chained(listOf("echo a" to false, "echo b" to true), false), "echo 5", 0)
        val shell = ProcessBuilder("/bin/sh", "-c", script).start()
        val out = shell.inputStream.bufferedReader().readText()
        assertEquals(0, shell.waitFor())
        assertEquals("5\n$BEGUN\n0\n5\n", out) // a and b silenced, the word not
        assertEquals(0 to 0, freed(unbegun(out)))
    }

    @Test
    fun longOutputShowsItsEnd() {
        assertEquals("short", tail("short"))
        val lines = (1..20_000).joinToString("\n") { "line $it" }
        val shown = tail(lines)
        assertTrue(shown.startsWith("… cut off before the last 64 KB\nline "))
        assertTrue(shown.endsWith("line 20000"))
        assertTrue(shown.length <= MAX_SHOWN + 40)
        assertTrue(lines.endsWith(shown.substringAfter('\n'))) // From a line's start
        assertTrue(shown.substringAfter('\n').length > MAX_SHOWN - "line 20000\n".length) // The first that fits
        assertEquals("line ", shown.lines()[1].take(5))
        val fits = "b\n".repeat(MAX_SHOWN / 2) // Starts a line right where the room starts: all of it shows
        assertEquals("… cut off before the last 64 KB\n$fits", tail("aaaaaaaaa\n$fits"))
        val one = "x".repeat(MAX_SHOWN + 10) // One line: cut within it
        assertEquals(MAX_SHOWN, tail(one).substringAfter('\n').length)
    }

    @Test
    fun exitFooterDoesNotHideALongOutputLine() {
        val output = "x".repeat(MAX_SHOWN + 10) + " last words\nexit 7"
        val shown = tail(output).substringAfter('\n')
        assertEquals(MAX_SHOWN, shown.length)
        assertTrue(shown.endsWith(" last words\nexit 7"))
    }
}
