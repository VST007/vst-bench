package com.vst.bench

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The Thermal look: colors, fonts and the small parts that every screen is made of. */
const val BACKGROUND = 0xFF0E1014.toInt()
const val TEST_BACKGROUND = 0xFF0A0B0E.toInt()
const val CARD = 0xFF1D2027.toInt()
const val LINE = 0xFF262A33.toInt()
const val OUTLINE = 0xFF3A404A.toInt()
const val TEXT = 0xFFEEEBE4.toInt()
const val GREY = 0xFFA7ABB3.toInt()
const val AMBER = 0xFFF2B84B.toInt()
const val DIM_AMBER = 0xFFB98B36.toInt() // for lines during a test
const val ON_AMBER = 0xFF1A1406.toInt()
val THERMAL = intArrayOf(0xFF1A1220.toInt(), 0xFF6B1F3A.toInt(), 0xFFE2572B.toInt(), AMBER, 0xFFFFF0C2.toInt())
val THERMAL_AT = floatArrayOf(0f, 0.3f, 0.6f, 0.82f, 1f)

private var grotesk: Typeface? = null
private var inter: Typeface? = null

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun View.dp(v: Int) = context.dp(v)

/** Text in Inter. */
fun Context.words(size: Float, color: Int = TEXT, weight: Int = 400, text: CharSequence = "") = TextView(this).apply {
    textSize = size
    setTextColor(color)
    typeface = inter ?: resources.getFont(R.font.inter).also { inter = it }
    fontVariationSettings = "'wght' $weight"
    this.text = text
}

/** Titles and big numbers, in Space Grotesk. */
fun Context.heading(text: CharSequence, size: Float, weight: Int = 600) = TextView(this).apply {
    textSize = size
    setTextColor(TEXT)
    typeface = grotesk ?: resources.getFont(R.font.space_grotesk).also { grotesk = it }
    fontVariationSettings = "'wght' $weight"
    this.text = text
}

/** A number that never gets bigger than [size], also with large text on the phone, and shrinks to stay on one line. */
fun Context.number(size: Int, smallest: Int = 24) = heading("–", 20f).apply {
    maxLines = 1
    letterSpacing = -0.025f
    includeFontPadding = false
    gravity = Gravity.CENTER_VERTICAL
    setAutoSizeTextTypeUniformWithConfiguration(smallest, size, 1, TypedValue.COMPLEX_UNIT_DIP)
}

fun wide(height: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0, bottom: Int = 0, side: Int = 0) =
    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height).apply { setMargins(side, top, side, bottom) }

fun part(height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = LinearLayout.LayoutParams(0, height, 1f)

/** Tells a screen reader that this is a button. */
fun View.asButton(click: () -> Unit) {
    isClickable = true
    isFocusable = true
    setOnClickListener { click() }
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }
}

fun round(color: Int, radius: Float, line: Int = 0, lineColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius; if (line > 0) setStroke(line, lineColor)
}

fun touch(shape: GradientDrawable?, radius: Float = 0f) =
    RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), shape, round(-1, radius))

/** A round button: filled with amber for the main choice, else only an outline. */
fun Context.pill(label: String, main: Boolean = false, click: () -> Unit) =
    words(17f, if (main) ON_AMBER else TEXT, 600, label).apply {
        gravity = Gravity.CENTER
        val r = dp(30).toFloat()
        background = touch(if (main) round(AMBER, r) else round(0, r, dp(3) / 2, OUTLINE), r)
        asButton(click)
    }

fun Context.icon(id: Int, color: Int) = ImageView(this).apply {
    setImageResource(id); imageTintList = ColorStateList.valueOf(color)
}

/** A button that is only an icon. [label] is for screen readers. */
fun Context.iconButton(id: Int, label: String, click: () -> Unit) = icon(id, TEXT).apply {
    scaleType = ImageView.ScaleType.CENTER
    contentDescription = label
    background = touch(null, dp(24).toFloat())
    asButton(click)
}

/** The top of a page that covers the tabs: an arrow back and the name of the page. */
fun Context.header(title: String, back: () -> Unit) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(iconButton(R.drawable.ic_back, "Back", back), LinearLayout.LayoutParams(dp(48), dp(48)))
    addView(heading(title, 22f), part().apply { marginStart = dp(8); marginEnd = dp(8) })
}

/** Averages the samples of a heat run into [count] bars, each a share of [peak] from 0 to 1. */
fun bars(line: List<Double>, peak: Double, count: Int): List<Float> {
    if (line.isEmpty() || peak <= 0) return listOf()
    return List(count) { i ->
        val from = i * line.size / count
        val to = maxOf(from + 1, (i + 1) * line.size / count)
        (line.subList(from, to).average() / peak).toFloat().coerceIn(0f, 1f)
    }
}

/** Where a score bar ends: at 1,200 points, or later for a phone that is faster than that. */
fun barEnd(best: Int) = maxOf(1200, best * 11 / 10)

/** The times under the bars of a heat run: 0, 5, 10, 15, 20 min. */
fun marks(seconds: Int): List<String> {
    if (seconds < 60) return listOf("0", "$seconds s")
    val minutes = seconds / 60
    val times = (0..minutes step if (minutes >= 10) 5 else 1).map { "$it" }
    return times.dropLast(1) + "${times.last()} min"
}
