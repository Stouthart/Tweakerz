package nl.stouthart.tweakerz

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.text.Editable
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

private const val FULL = 0.9f // A gauge filled this far, or further, is nearly full: worth a look

/** Shown, or gone and taking no room. */
var View.shown: Boolean
    get() = visibility == View.VISIBLE
    set(v) {
        visibility = if (v) View.VISIBLE else View.GONE
    }

/** Its corners rounded by [dp], what it draws cut to them: the app's icon in the head, as a launcher shows it. */
fun View.rounded(dp: Int) {
    clipToOutline = true
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) =
            outline.setRoundRect(0, 0, view.width, view.height, dp * view.resources.displayMetrics.density)
    }
}

/** Calls [f] with the text each time it has changed. */
fun EditText.changed(f: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(s: Editable?) = f(s.toString())
})

/**
 * [clear], the box's ✕ (style Clear), over its end: shown while it holds text; a tap empties it, and it keeps the
 * focus. Its glyph ends where the text did, as far in as the text starts, and sits on the text's line, where the box
 * puts it once laid out: not the box's middle, which a box (Field) has lower, with more room under its text than
 * over it. The text stops short of it.
 */
fun EditText.clearedBy(clear: View) {
    val end = paddingEnd // The box's own, by its style (Field)
    val glyph = clear.layoutParams.width - clear.paddingStart - clear.paddingEnd
    setPaddingRelative(paddingStart, paddingTop, end + glyph + clear.paddingStart, paddingBottom)
    val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    clear.translationX = (clear.paddingEnd - end) * if (rtl) -1f else 1f
    val line = Rect()
    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        getLineBounds(0, line)
        clear.translationY = line.exactCenterY() - (parent as View).height / 2f // From its frame's middle
    }
    clear.shown = text.isNotEmpty()
    changed { clear.shown = it.isNotEmpty() }
    clear.setOnClickListener {
        text.clear()
        requestFocus()
    }
}

/**
 * What it holds, in the middle and no wider than its android:maxWidth, its own padding counted in: a card doesn't
 * stretch across a tablet's screen.
 */
class Capped(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val widest: Int
    private val start = paddingLeft
    private val end = paddingRight
    private var added = 0

    init {
        val a = context.obtainStyledAttributes(attrs, intArrayOf(android.R.attr.maxWidth))
        widest = a.getDimensionPixelSize(0, Int.MAX_VALUE)
        a.recycle()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val extra = maxOf(0, (MeasureSpec.getSize(widthSpec) - widest) / 2)
        if (extra != added) {
            added = extra
            setPadding(start + extra, paddingTop, end + extra, paddingBottom)
        }
        super.onMeasure(widthSpec, heightSpec)
    }
}

/**
 * What lies behind frosted glass ([Glass]): the pages that scroll on under the head. It draws what it holds through a
 * drawing of its own, which the glass over it draws once more, blurred; what changes in it, as a page that scrolls,
 * shows in both without either being drawn anew.
 */
class Behind(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    val drawing = RenderNode("behind")

    override fun dispatchDraw(canvas: Canvas) {
        if (!canvas.isHardwareAccelerated) return super.dispatchDraw(canvas)
        drawing.setPosition(0, 0, width, height)
        val into = drawing.beginRecording()
        try {
            super.dispatchDraw(into)
        } finally {
            drawing.endRecording()
        }
        canvas.drawRenderNode(drawing)
    }
}

private const val BLUR_DP = 34f // A blur of 20dp, as a web page counts one (its spread; this is the radius)
private const val SATURATE = 1.8f

/**
 * Frosted glass, as the head is: what is [behind] it shows through blurred, its colors stronger, under a wash of the
 * page's ground; what it holds is drawn over that. Without something behind it, the page's ground alone.
 */
class Glass(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val blurred = RenderNode("glass").apply {
        val radius = BLUR_DP * resources.displayMetrics.density
        val colors = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(SATURATE) })
        val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        setRenderEffect(RenderEffect.createColorFilterEffect(colors, blur))
    }
    private val here = IntArray(2)
    private val there = IntArray(2)

    /** What scrolls under this glass. */
    var behind: Behind? = null
        set(b) {
            field = b
            invalidate()
        }

    init {
        setWillNotDraw(false) // The glass itself, under what it holds
    }

    // A touch on the glass that none of its buttons takes is the glass's: not one for the row that scrolled under
    // it, which the page beneath would get otherwise.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = true

    override fun onDraw(canvas: Canvas) {
        val b = behind
        if (b == null || !canvas.isHardwareAccelerated) return canvas.drawColor(context.getColor(R.color.bg))
        getLocationInWindow(here)
        b.getLocationInWindow(there)
        blurred.setPosition(0, 0, width, height)
        val into = blurred.beginRecording()
        try {
            into.translate((there[0] - here[0]).toFloat(), (there[1] - here[1]).toFloat())
            into.drawRenderNode(b.drawing)
        } finally {
            blurred.endRecording()
        }
        canvas.drawColor(context.getColor(R.color.bg)) // Under the blur: where nothing lies behind, the page's ground
        canvas.drawRenderNode(blurred)
        canvas.drawColor(context.getColor(R.color.glass))
    }
}

private const val LINE_DP = 3

/**
 * The tabs under the head: each as wide as its name, the chosen one marked by a line under it, not by a heavier name,
 * which would move its neighbors. The tabs are its children. It sits in a [HorizontalScrollView]: where the screen has
 * no room for them all, as with a large font, the row scrolls sideways, with the chosen one brought to its middle, as
 * far as the row's ends allow.
 */
class Tabs(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val line = context.getDrawable(R.drawable.tab_line)!!
    private val thick = (LINE_DP * resources.displayMetrics.density).toInt()

    /** The chosen one's place, from 0; -1 for none yet. */
    var chosen = -1
        private set

    init {
        orientation = HORIZONTAL
        setWillNotDraw(false) // The chosen one's line
    }

    /** Marks tab [to]. */
    fun choose(to: Int) {
        for (i in 0 until childCount) getChildAt(i).isSelected = i == to // TalkBack says "Selected" on the chosen one.
        chosen = to
        if (isLaidOut) center()
        invalidate()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) post { center() } // Once the row that holds it is laid out too
    }

    private fun center() {
        val row = parent as HorizontalScrollView
        val v = getChildAt(chosen) ?: return
        row.scrollTo(left + v.left + v.width / 2 - row.width / 2, 0) // The row stops it at its ends
    }

    override fun onDraw(canvas: Canvas) {
        val v = getChildAt(chosen) ?: return
        line.setBounds(v.left + v.paddingLeft, height - thick, v.right - v.paddingRight, height) // As wide as the name
        line.draw(canvas)
    }
}

/**
 * A gauge: a capsule of the panel's gray, filled from its start as far as [fraction]: in green while there's room, or
 * the warning's red from [FULL] on.
 */
class Gauge(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val success = context.getColor(R.color.success)
    private val warning = context.getColor(R.color.warning)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.panel) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = success }

    /** How far it's filled, 0 to 1; drawn again only when that changed. */
    var fraction = 0f
        set(f) {
            val to = f.coerceIn(0f, 1f)
            if (to == field) return
            field = to
            fill.color = if (to >= FULL) warning else success
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2
        canvas.drawRoundRect(0f, 0f, w, h, r, r, track)
        if (fraction > 0f) {
            val end = maxOf(h, w * fraction) // At least a dot: a capsule no shorter than it's tall
            val start = if (layoutDirection == LAYOUT_DIRECTION_RTL) w - end else 0f
            canvas.drawRoundRect(start, 0f, start + end, h, r, r, fill)
        }
    }
}
