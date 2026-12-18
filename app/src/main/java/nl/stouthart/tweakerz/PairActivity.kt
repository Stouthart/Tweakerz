package nl.stouthart.tweakerz

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Pairing, beside Settings. Settings drops the pairing code the moment it's paused, which happens when another app
 * takes the screen; beside a floating window or in split screen it stays running, so the code can go in here. The
 * screen has its own number pad: the system keyboard would cover Settings' dialog, which One UI shows at the bottom.
 * It finds the pairing port by mDNS, pairs once six digits are in, and has the shell grant the app
 * WRITE_SECURE_SETTINGS, with which it switches Wireless debugging itself from then on.
 */
class PairActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var code: TextView
    private lateinit var search: Discovery
    private var searching = false
    private val digits = StringBuilder()

    /** The pairing service's port while Settings shows the dialog. Main thread only. */
    private var port: Int? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val gap = (16 * density).toInt()
        status = TextView(this).apply { textSize = 16f }
        code = TextView(this).apply {
            setHint(R.string.code_hint)
            setTextColor(getColor(R.color.text))
            textSize = 24f
            gravity = Gravity.CENTER
            letterSpacing = 0.2f
        }
        val ripple = TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (keys in listOf("123", "456", "789", " 0<")) {
            pad.addView(LinearLayout(this).apply {
                for (key in keys) addView(key(key, ripple.resourceId), LinearLayout.LayoutParams(0, -1, 1f))
            }, LinearLayout.LayoutParams(-1, (48 * density).toInt()))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(code, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap / 2 })
            addView(pad, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap / 2 })
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left + gap, bars.top + gap, bars.right + gap, bars.bottom + gap)
                WindowInsets.CONSUMED
            }
        })
        if (savedInstanceState == null && intent.getBooleanExtra(SPLIT, false)) {
            startActivity(Wireless.settings().addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
        }
        search = Discovery(this, Discovery.PAIRING) { found -> runOnUiThread { show(found) } }
        if (Discovery.allowed(this)) {
            searching = true
            search.start()
            status.setText(R.string.open_pairing)
        } else {
            status.setText(R.string.local_network_needed) // Else Android 17 shows its device picker.
        }
    }

    /** A key of the number pad: a digit, '<' to delete, or ' ' for a gap. */
    private fun key(key: Char, ripple: Int): View = when (key) {
        ' ' -> View(this)
        '<' -> ImageView(this).apply {
            setImageResource(R.drawable.ic_backspace)
            imageTintList = getColorStateList(R.color.text)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.delete)
            setBackgroundResource(ripple)
            setOnClickListener { type(null) }
        }
        else -> TextView(this).apply {
            text = key.toString()
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.text))
            setBackgroundResource(ripple)
            setOnClickListener { type(key) }
        }
    }

    /** Digits from a hardware keyboard, or from `adb shell input text`. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val char = event.unicodeChar.toChar()
        when {
            char in '0'..'9' -> type(char)
            keyCode == KeyEvent.KEYCODE_DEL -> type(null)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onDestroy() {
        if (searching) search.stop()
        super.onDestroy()
    }

    /** Adds [digit] to the code, or deletes the last one (null); six digits pair. */
    private fun type(digit: Char?) {
        if (busy) return
        if (digit == null) {
            if (digits.isNotEmpty()) digits.setLength(digits.length - 1)
        } else if (digits.length < 6) {
            digits.append(digit)
        }
        code.text = digits.toString()
        if (digits.length == 6) pair(digits.toString())
    }

    /** [text] over the code: green once paired, red for what went wrong, else as the rest. */
    private fun say(text: String, color: Int = R.color.text) {
        status.text = text
        status.setTextColor(getColor(color))
    }

    /** The pairing dialog opened ([found] its port) or closed (null). */
    private fun show(found: Int?) {
        port = found
        if (busy || isDestroyed) return
        say(getString(if (found == null) R.string.open_pairing else R.string.type_code))
    }

    private fun pair(digits: String) {
        val target = port
        if (target == null) {
            say(getString(R.string.open_pairing))
            return
        }
        busy = true
        say(getString(R.string.pairing))
        thread {
            val (text, done) = try {
                AdbKey.setPaired(this, Pairing.pair(target, digits, AdbKey.load(this)))
                if (!Wireless.canSwitch(this)) Wireless.grantSelf(this)
                getString(R.string.paired) to true
            } catch (e: WrongCode) {
                getString(R.string.wrong_code) to false
            } catch (e: Exception) {
                getString(R.string.pair_failed, e.message ?: e.toString()) to false
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = done // Paired, it stays busy: the dialog closing must not replace the message.
                say(text, if (done) R.color.success else R.color.warning)
                this.digits.setLength(0)
                code.text = ""
                if (done) status.postDelayed(::finish, 2_000)
            }
        }
    }

    companion object {
        /**
         * Opens Settings and the pairing screen beside it. With floating windows (ZUI, One UI), it floats at the top
         * over Settings, clear of the pairing dialog: in the middle in AOSP, at the bottom in One UI (ZUI places
         * floating windows itself). Without them (RedMagic OS), it opens full screen and starts Settings next to it
         * in split screen. Called from the app's own screen, while the app may start activities.
         */
        fun open(activity: Activity) {
            val pair = Intent(activity, PairActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) // A fresh one each time.
            if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) {
                activity.startActivity(pair.putExtra(SPLIT, true))
                return
            }
            activity.startActivity(Wireless.settings())
            val metrics = activity.windowManager.maximumWindowMetrics
            val screen = metrics.bounds
            val density = activity.resources.displayMetrics.density
            val width = minOf(screen.width() * 9 / 10, (420 * density).toInt())
            val height = (336 * density).toInt()
            val left = screen.left + (screen.width() - width) / 2
            val top = screen.top + (8 * density).toInt() +
                metrics.windowInsets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            val options = ActivityOptions.makeBasic().setLaunchBounds(Rect(left, top, left + width, top + height))
                .toBundle().apply { putInt(WINDOWING_MODE, FREEFORM) }
            activity.startActivity(pair, options)
        }

        /** Extra: open Settings in split screen, beside this screen. */
        private const val SPLIT = "split"

        /** ActivityOptions' hidden launch windowing mode, as `am start --windowingMode 5` sets it: freeform. */
        private const val WINDOWING_MODE = "android.activity.windowingMode"
        private const val FREEFORM = 5
    }
}
