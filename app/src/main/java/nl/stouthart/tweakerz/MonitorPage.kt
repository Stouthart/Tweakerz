package nl.stouthart.tweakerz

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.widget.TextView
import java.io.Closeable
import java.util.Locale
import kotlin.concurrent.thread

private const val TICK_MS = 1_000L // The battery and the throttling, read this often while Monitor shows
private const val HEADROOM_EVERY = 2 // Ticks: Android gives no headroom more often than once a second
private const val MICROAMPS = "microamps" // In prefs: [MonitorPage.microamps]

/**
 * Monitor's page ([R.layout.page_monitor]): while it shows, the battery and the throttling, read by the app itself
 * each second, and the CPU and GPU, through the shell, by one command that runs on and prints a reading each second
 * (res/raw/monitor.sh), until the page goes; its last reading stays, to be replaced when it shows again. Try again
 * shows only after the command failed. Its views are written only when what they show changed. [waits] is the
 * screen's: the text to show, or that it waits for the action that runs, and what to do then.
 */
internal class MonitorPage(
    private val activity: Activity,
    page: View,
    private val waits: (String, () -> Unit) -> String,
) {
    private val main = Handler(Looper.getMainLooper())
    private val cpuText: TextView = page.findViewById(R.id.monitor_cpu_text)
    private val cpuGauge: Gauge = page.findViewById(R.id.monitor_cpu_gauge)
    private val cores: TextView = page.findViewById(R.id.monitor_cores)
    private val gpuPart: View = page.findViewById(R.id.monitor_gpu_part)
    private val gpuText: TextView = page.findViewById(R.id.monitor_gpu_text)
    private val gpuGauge: Gauge = page.findViewById(R.id.monitor_gpu_gauge)
    private val batteryText: TextView = page.findViewById(R.id.monitor_battery_text)
    private val battery: TextView = page.findViewById(R.id.monitor_battery)
    private val thermal: TextView = page.findViewById(R.id.monitor_thermal)
    private val retry: View = page.findViewById(R.id.monitor_retry)
    private val note: TextView = page.findViewById(R.id.monitor_note)
    private val batteries = activity.getSystemService(BatteryManager::class.java)
    private val power = activity.getSystemService(PowerManager::class.java)
    private val statuses = activity.resources.getStringArray(R.array.thermal_status)
    private val batteryChanged = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private val prefs = activity.getSharedPreferences("monitor", Activity.MODE_PRIVATE)
    private var ticks = 0
    private var headroom = Float.NaN

    /** Whether the battery's current was seen in µA on this device: from then on, a small one is µA too. */
    private var microamps = prefs.getBoolean(MICROAMPS, false)

    /** Whether a run's first reading had no GPU: its part stays hidden until a reading has one ([gpuGone]). */
    private var noGpu = false

    /** The run that reads the CPU and GPU, while one does: [Watch.end] ends it, its connection closed at once. */
    private var watch: Watch? = null

    private class Watch {
        @Volatile
        var stopped = false

        @Volatile
        private var link: Closeable? = null

        /** The thread of the run, set as it starts: interrupted while it still finds or opens the connection. */
        var runner: Thread? = null

        /**
         * The run's socket, before it connects: closed at once if the run ended meanwhile. Each looks at what the other
         * set; an interrupt that came meanwhile, and ended nothing, is let go of.
         */
        fun opened(connection: Closeable) {
            link = connection
            if (stopped) {
                Thread.interrupted()
                throw Stopped()
            }
        }

        /**
         * Closes the socket, which ends the connection however far it got; before there is one, ends the search for
         * adbd or the wait before another, which an interrupt ends, so Wireless debugging is as it was at once and an
         * action that waits runs.
         */
        fun end() {
            stopped = true
            val l = link
            if (l != null) thread { runCatching { l.close() } } else runner?.interrupt()
        }
    }

    /** Thrown from a stopped run's next line: ends the command and its connection. */
    private class Stopped : RuntimeException()

    private val tick = object : Runnable {
        override fun run() {
            battery()
            main.postDelayed(this, TICK_MS)
        }
    }

    init {
        retry.setOnClickListener { start() }
    }

    /** In sight: the battery and throttling, and the CPU and GPU, read each second; out of sight, none of them. */
    fun inSight(on: Boolean) {
        main.removeCallbacks(tick)
        if (on) {
            main.post(tick)
            start()
        } else stop()
    }

    private fun start() {
        if (watch != null) return
        retry.shown = false
        if (AdbKey.paired(activity) == null) return say(activity.getString(R.string.pair_first), R.color.warning)
        val w = Watch()
        watch = w
        val starting = activity.getString(R.string.starting)
        say(waits(starting) { if (watch === w) say(starting, R.color.text2) }, R.color.text2)
        val script = uncommented(activity.resources.openRawResource(R.raw.monitor).use { String(it.readBytes()) })
        val context = activity.applicationContext
        val sampler = Sampler()
        w.runner = thread {
            val error = try {
                // Not once stopped while an action ran: it would switch Wireless debugging on for nothing.
                synchronized(Wireless) {
                    if (!w.stopped) Wireless.run(context, script, opened = w::opened, lines = { line ->
                        if (w.stopped) throw Stopped()
                        sampler.line(line)?.let { r -> main.post { if (watch === w) show(r) } }
                    })
                }
                null
            } catch (_: Stopped) {
                null
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            main.post {
                if (watch !== w) return@post // Stopped: out of sight
                watch = null
                say(error ?: activity.getString(R.string.monitor_ended), R.color.warning)
                retry.shown = true
            }
        }
    }

    /** Ends the run, if one runs, at once; the last reading stays. */
    fun stop() {
        val w = watch ?: return
        w.end()
        watch = null
    }

    private fun say(text: String, color: Int) {
        put(note, text)
        note.setTextColor(activity.getColor(color))
        note.shown = true
    }

    /** A second's reading of the CPU and GPU: the load on the first card's gauge and each cluster's line under it. */
    private fun show(r: Reading) {
        note.shown = false
        put(cpuText, r.cpu?.let { activity.getString(R.string.percent, percent(it)) } ?: "")
        cpuGauge.fraction = r.cpu ?: 0f
        val lines = ArrayList<String>(r.clusters.size + 2)
        for (c in r.clusters) {
            val loads = coreLoads(c.loads)?.let { activity.getString(R.string.core_loads, it) }
            val speed = if (c.khz > 0 && c.maxKhz > 0) {
                activity.getString(R.string.speed_of, gigahertz(c.khz), gigahertz(c.maxKhz))
            } else null
            val what = listOfNotNull(loads, speed).joinToString(" · ")
            if (what.isNotEmpty()) {
                lines += activity.getString(if (c.cores.size == 1) R.string.core else R.string.cores,
                    coreRange(c.cores), what)
            }
        }
        r.load?.let { lines += activity.getString(R.string.load_average, loadAverage(it)) }
        if (r.pressure.isNotEmpty()) lines += activity.getString(R.string.pressure, r.pressure.joinToString(" · ") {
            activity.getString(R.string.pressure_part, pressureName(it.first),
                String.format(Locale.getDefault(), "%.1f", it.second))
        })
        put(cores, lines.joinToString("\n"))
        cores.shown = lines.isNotEmpty()
        val gpu = r.gpu
        noGpu = gpuGone(noGpu, r)
        gpuPart.shown = !noGpu
        if (gpu != null) {
            put(gpuText, if (r.gpuMhz > 0) activity.getString(R.string.gpu_text, percent(gpu), r.gpuMhz)
                else activity.getString(R.string.percent, percent(gpu)))
            gpuGauge.fraction = gpu
        }
    }

    private fun pressureName(kind: String) = when (kind) {
        "cpu" -> activity.getString(R.string.pressure_cpu)
        "memory" -> activity.getString(R.string.pressure_memory)
        "io" -> activity.getString(R.string.pressure_io)
        else -> kind
    }

    /**
     * The battery's temperature at the end of its name's line; under it its level, state, current, power and voltage;
     * and Android's throttling, with the thermal headroom where the device gives it: how near severe throttling it is.
     */
    private fun battery() {
        val sticky = activity.registerReceiver(null, batteryChanged)
        if (sticky != null) {
            val tenths = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            put(batteryText, if (tenths == Int.MIN_VALUE) ""
                else activity.getString(R.string.temperature, String.format(Locale.getDefault(), "%.1f", tenths / 10f)))
            val state = when (sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> R.string.charging
                BatteryManager.BATTERY_STATUS_DISCHARGING -> R.string.discharging
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> R.string.not_charging
                BatteryManager.BATTERY_STATUS_FULL -> R.string.full
                else -> null
            }
            val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val mv = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            val now = batteries.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (!microamps && inMicroamps(now)) {
                microamps = true
                prefs.edit().putBoolean(MICROAMPS, true).apply()
            }
            val ma = milliamps(now, microamps)
            put(battery, listOfNotNull(
                if (level >= 0 && scale > 0) activity.getString(R.string.percent, level * 100 / scale) else null,
                state?.let { activity.getString(it) },
                ma?.let { activity.getString(R.string.current, it) },
                if (ma != null && mv > 0) {
                    activity.getString(R.string.watts, String.format(Locale.getDefault(), "%.2f", ma * mv / 1e6))
                } else null,
                if (mv > 0) activity.getString(R.string.volts, String.format(Locale.getDefault(), "%.2f", mv / 1e3))
                else null,
            ).joinToString(" · "))
        }
        if (ticks++ % HEADROOM_EVERY == 0) headroom = power.getThermalHeadroom(0)
        val status = statuses.getOrNull(power.currentThermalStatus) ?: ""
        put(thermal, activity.getString(R.string.throttling, status) +
            if (headroom.isNaN()) "" else " · " + activity.getString(R.string.headroom, percent(headroom)))
    }

    /** [text] into [view], unless it shows that already: a new text lays the page out anew. */
    private fun put(view: TextView, text: String) {
        if (view.text.toString() != text) view.text = text
    }
}
