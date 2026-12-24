package nl.stouthart.tweakerz

import java.util.Locale

/** A cluster of cores that share a speed, a CPU policy: their loads, null before the second reading, and its speeds. */
internal class Cluster(val cores: List<Int>, val loads: List<Float?>, val khz: Long, val maxKhz: Long)

/**
 * One reading of Monitor's script (res/raw/monitor.sh): the CPU's load over the last second, 0 to 1, null on the first;
 * its clusters; the load average over 1, 5 and 15 minutes; the pressure stalls readable, by name, in percent; the GPU
 * busy, 0 to 1, null where it can't be read; and its speed in MHz, 0 where it can't be.
 */
internal class Reading(
    val cpu: Float?,
    val clusters: List<Cluster>,
    val load: List<Float>?,
    val pressure: List<Pair<String, Float>>,
    val gpu: Float?,
    val gpuMhz: Int,
    val first: Boolean = false,
)

/**
 * Reads the script's lines as they come, and makes a [Reading] of each second's. Plain splits, no patterns: it runs
 * each second for as long as Monitor shows.
 */
internal class Sampler {
    private class Policy(val cores: List<Int>, val maxKhz: Long)

    private val policies = sortedMapOf<Int, Policy>()

    /** Each cpu line's busy and total time at the reading before, by its name: "cpu" for all, "cpu0" and on. */
    private val before = HashMap<String, LongArray>()
    private val loads = HashMap<String, Float?>()
    private val khz = HashMap<Int, Long>()
    private var load: List<Float>? = null
    private val pressure = ArrayList<Pair<String, Float>>()
    private var gpu: Float? = null
    private var gpuMhz = 0
    private var readings = 0

    /** [line] of the script's output; the second's [Reading] once its E comes, else null. */
    fun line(line: String): Reading? {
        val f = line.split(' ')
        when (f[0]) {
            "C" -> f.getOrNull(1)?.toIntOrNull()?.let { policy ->
                val max = f.getOrNull(2)?.toLongOrNull() ?: return null
                policies[policy] = Policy(f.drop(3).mapNotNull { it.toIntOrNull() }, max)
            }
            "S" -> if (f.size >= 10) {
                var total = 0L
                for (i in 2..9) total += f[i].toLongOrNull() ?: return null
                val idle = (f[5].toLongOrNull() ?: 0L) + (f[6].toLongOrNull() ?: 0L) // idle and iowait
                val was = before.put(f[1], longArrayOf(total - idle, total))
                loads[f[1]] = if (was == null || total <= was[1]) null
                    else ((total - idle - was[0]).toFloat() / (total - was[1])).coerceIn(0f, 1f)
            }
            "F" -> {
                val policy = f.getOrNull(1)?.toIntOrNull() ?: return null
                khz[policy] = f.getOrNull(2)?.toLongOrNull() ?: return null
            }
            "L" -> if (f.size >= 4) load = f.subList(1, 4).map { it.toFloatOrNull() ?: return null }
            "P" -> f.getOrNull(2)?.toFloatOrNull()?.let { pressure += f[1] to it }
            "U" -> gpu = f.getOrNull(1)?.toFloatOrNull()?.let { (it / 100).coerceIn(0f, 1f) }
            "G" -> { // "0 0" while the GPU sleeps: idle, not unreadable
                val busy = f.getOrNull(1)?.toLongOrNull()
                val total = f.getOrNull(2)?.toLongOrNull()
                if (busy != null && total != null) {
                    gpu = if (total > 0) (busy.toFloat() / total).coerceIn(0f, 1f) else 0f
                }
            }
            "H" -> gpuMhz = ((f.getOrNull(1)?.toLongOrNull() ?: 0L) / 1_000_000).toInt()
            "E" -> return reading()
        }
        return null
    }

    /** The second's reading, from what came since the last; a core without a line this second, offline, has no load. */
    private fun reading(): Reading {
        val clusters = policies.map { (policy, p) ->
            Cluster(p.cores, p.cores.map { loads["cpu$it"] }, khz[policy] ?: 0L, p.maxKhz)
        }
        val r = Reading(loads["cpu"], clusters, load, pressure.toList(), gpu, gpuMhz, readings++ == 0)
        loads.clear()
        khz.clear()
        load = null
        pressure.clear()
        gpu = null
        gpuMhz = 0
        return r
    }
}

/**
 * Whether the GPU's part hides after [r], given whether it hid, [was]: when a run's first reading has no GPU, as on a
 * device whose GPU can't be read, until a reading has one; a reading later on without it, a read that failed once,
 * leaves the part as it is, rather than have it come and go.
 */
internal fun gpuGone(was: Boolean, r: Reading) = if (r.gpu != null) false else was || r.first

/** [script] without its comment lines, which would only travel along with it, and show in `ps`. */
internal fun uncommented(script: String) =
    script.lines().filter { !it.trimStart().startsWith("#") && it.isNotBlank() }.joinToString("\n")

/** [cores] as a range where they follow on, "0–5", else listed, "0, 2". */
internal fun coreRange(cores: List<Int>): String = when {
    cores.size > 1 && cores.zipWithNext().all { (a, b) -> b == a + 1 } -> "${cores.first()}–${cores.last()}"
    else -> cores.joinToString(", ")
}

/** Each core's load in percent, "12 8 5", "off" for one offline; null while there are none yet. */
internal fun coreLoads(loads: List<Float?>): String? =
    if (loads.all { it == null }) null else loads.joinToString(" ") { it?.let { l -> percent(l).toString() } ?: "off" }

internal fun percent(fraction: Float) = (fraction * 100 + 0.5f).toInt()

/** A speed in kHz in GHz, two decimals, as "0.88". */
internal fun gigahertz(khz: Long): String = String.format(Locale.getDefault(), "%.2f", khz / 1e6)

/** The load average, two decimals each, as the speeds: "3.12 · 2.80 · 2.41", with a comma where the device's has. */
internal fun loadAverage(load: List<Float>): String =
    load.joinToString(" · ") { String.format(Locale.getDefault(), "%.2f", it) }

/**
 * Whether BatteryManager's current now, [now], shows the device gives it in µA, as Android documents, not in mA, as
 * some makers do: 20 mA or more in µA, as no screen-on device draws less; 20 A in mA no battery gives.
 */
internal fun inMicroamps(now: Int) = now != Int.MIN_VALUE && kotlin.math.abs(now) >= 20_000

/**
 * The battery's current in mA from BatteryManager's current now, in µA where the device was seen to give it so,
 * [microamps], or where [now] shows it; else in mA: a small current, as near full, would read 1000 times too high
 * once taken as mA on a device that gives µA. Null when it isn't given.
 */
internal fun milliamps(now: Int, microamps: Boolean): Int? = when {
    now == Int.MIN_VALUE || now == 0 -> null
    microamps || inMicroamps(now) -> kotlin.math.abs(now) / 1000
    else -> kotlin.math.abs(now)
}
