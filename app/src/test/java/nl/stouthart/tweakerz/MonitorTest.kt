package nl.stouthart.tweakerz

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorTest {
    /** Two seconds of the Legion's, as monitor.sh printed them; the GPU only as busy and total time. */
    private val legion = listOf(
        "C 0 3628800 0 1 2 3 4 5", "C 6 4608000 6 7",
        "S cpu 100 0 100 700 100 0 0 0", "S cpu0 10 0 10 70 10 0 0 0", "S cpu6 10 0 10 70 10 0 0 0",
        "F 0 691200", "F 6 768000", "L 16.61 12.41 11.33", "P io 0.00", "G 34611 1004239", "E",
        "S cpu 150 0 150 800 100 0 0 0", "S cpu0 40 0 10 80 10 0 0 0",
        "F 0 883200", "F 6 4608000", "L 9.23 8.76 10.26", "P io 1.50", "G 502000 1004000", "E",
    )

    @Test
    fun theFirstReadingHasNoLoadsTheSecondHas() {
        val s = Sampler()
        val first = legion.take(11).mapNotNull(s::line).single()
        assertNull(first.cpu)
        assertEquals(listOf(listOf(0, 1, 2, 3, 4, 5), listOf(6, 7)), first.clusters.map { it.cores })
        assertTrue(first.clusters.all { c -> c.loads.all { it == null } })
        assertEquals(691200L, first.clusters[0].khz)
        val second = legion.drop(11).mapNotNull(s::line).single()
        // All: busy 200 → 300, total 1000 → 1200: 100 of 200
        assertEquals(0.5f, second.cpu!!, 0.001f)
        // cpu0: busy 20 → 50 of 100 → 140; cpu6 and the rest gave no line this time: offline
        assertEquals(0.75f, second.clusters[0].loads[0]!!, 0.001f)
        assertNull(second.clusters[1].loads[0])
        assertEquals(4608000L, second.clusters[1].khz)
        assertEquals(listOf(9.23f, 8.76f, 10.26f), second.load)
        assertEquals(listOf("io" to 1.5f), second.pressure)
        assertEquals(0.5f, second.gpu!!, 0.001f)
        assertEquals(0, second.gpuMhz)
    }

    @Test
    fun aPercentageAndASpeedForTheGpuWhereTheyMayBeRead() {
        val s = Sampler()
        val r = listOf("C 0 3532800 0 1 2 3 4 5", "U 4", "H 222000000", "P cpu 3.66", "E").mapNotNull(s::line).single()
        assertEquals(0.04f, r.gpu!!, 0.0001f)
        assertEquals(222, r.gpuMhz)
        assertEquals(listOf("cpu" to 3.66f), r.pressure)
        // Nothing carries over to the next second
        val next = listOf("E").mapNotNull(s::line).single()
        assertNull(next.gpu)
        assertTrue(next.pressure.isEmpty())
        assertNull(next.load)
    }

    @Test
    fun aLineOutOfShapeIsPassedOver() {
        val s = Sampler()
        for (line in listOf("", "S cpu 1 2", "S cpu a b c d e f g h", "F x 1", "C 0", "G x 1", "U x", "Z 1")) {
            assertNull(s.line(line))
        }
        val r = s.line("E")
        assertNotNull(r)
        assertNull(r!!.gpu)
        assertTrue(r.clusters.isEmpty())
    }

    @Test
    fun aSleepingGpuIsIdleNotUnreadable() {
        val s = Sampler()
        assertEquals(0f, listOf("G 0 0", "E").mapNotNull(s::line).single().gpu!!, 0f)
    }

    @Test
    fun theScriptTravelsWithoutItsComments() {
        val sent = uncommented(java.io.File("src/main/res/raw/monitor.sh").readText())
        assertTrue(sent.lines().none { it.trimStart().startsWith("#") || it.isBlank() })
        assertTrue(sent.startsWith("c=/sys/devices/system/cpu/cpufreq"))
        assertTrue("\${a#avg10=}" in sent) // A # inside a line stays
    }

    @Test
    fun coresAsARangeOrAList() {
        assertEquals("0–5", coreRange(listOf(0, 1, 2, 3, 4, 5)))
        assertEquals("7", coreRange(listOf(7)))
        assertEquals("0, 2", coreRange(listOf(0, 2)))
        assertEquals("12 off 100", coreLoads(listOf(0.12f, null, 1f)))
        assertNull(coreLoads(listOf(null, null)))
    }

    @Test
    fun milliampsWhetherTheDeviceGivesMicroOrMilli() {
        assertEquals(412, milliamps(-412_000, false))
        assertEquals(412, milliamps(412_000, false))
        assertEquals(412, milliamps(412, false))
        assertEquals(3675, milliamps(3_675_000, false))
        assertNull(milliamps(Int.MIN_VALUE, false))
        assertNull(milliamps(0, true))
        // Near full on a device seen to give µA: 8 mA, not 8000
        assertEquals(8, milliamps(-8_000, true))
        assertTrue(inMicroamps(-412_000))
        assertFalse(inMicroamps(8_000))
        assertFalse(inMicroamps(Int.MIN_VALUE))
    }

    @Test
    fun theGpuPartHidesOnlyWhenARunStartsWithoutOne() {
        fun reading(first: Boolean, gpu: Float?) = Reading(null, emptyList(), null, emptyList(), gpu, 0, first)
        assertTrue(gpuGone(false, reading(true, null))) // A first reading without it: a GPU that can't be read
        assertFalse(gpuGone(false, reading(false, null))) // Missed once later on, with no CPU load either: stays
        assertTrue(gpuGone(true, reading(false, null)))
        assertFalse(gpuGone(true, reading(false, 0.1f))) // Back as soon as a reading has it
        assertFalse(gpuGone(false, reading(true, 0f)))
        val s = Sampler()
        assertEquals(listOf(true, false), listOf("E", "E").mapNotNull(s::line).map { it.first })
    }

    @Test
    fun theLoadAverageAsTheOtherNumbers() {
        val was = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("3.12 · 2.80 · 10.26", loadAverage(listOf(3.12f, 2.8f, 10.26f)))
            Locale.setDefault(Locale.GERMANY)
            assertEquals("3,12 · 2,80 · 10,26", loadAverage(listOf(3.12f, 2.8f, 10.26f)))
        } finally {
            Locale.setDefault(was)
        }
        assertNull(Sampler().line("L 1.00 x 2.00")) // Out of shape: no load average
    }

    @Test
    fun theScriptPrintsOnlyWithTheShellsOwnReadAndEcho() {
        val script = java.io.File("src/main/res/raw/monitor.sh").readText()
        val loop = script.substringAfter("while :; do")
        // Each second, sleep is the one program it starts
        for (program in listOf("cat ", "head ", "grep ", "awk ", "sed ", "cut ")) assertTrue(program, program !in loop)
        assertTrue("sleep 1" in loop)
    }
}
