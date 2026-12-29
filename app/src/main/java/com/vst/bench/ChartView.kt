package com.vst.bench

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import kotlin.math.roundToInt

/**
 * Speed during a heat run, as a share of the best sample. Starts at zero, so a small dip looks small.
 * [plain] is the one during a test: a single dim line, without words.
 */
class ChartView(context: Context, private val plain: Boolean = false) : View(context) {
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (plain) DIM_AMBER else AMBER
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }
    private val grid = Paint().apply { color = LINE; strokeWidth = d }
    private val label = context.words(13f, GREY).paint.apply { color = GREY }
    private var values = listOf<Double>()
    private var slots = 1
    private var minutes = ""

    fun show(values: List<Double>, slots: Int, minutes: String) {
        this.values = values; this.slots = maxOf(slots, values.size, 2); this.minutes = minutes
        contentDescription = "Speed during the heat test"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val left = if (plain) 0f else label.measureText("100%") + 8 * d
        val top = if (plain) 8 * d else label.textSize
        val bottom = if (plain) height - d else height - label.textSize * 1.6f
        val right = width - if (plain) 0f else 4 * d
        for (p in 0..100 step if (plain) 100 else 25) {
            val y = bottom - (bottom - top) * p / 100
            canvas.drawLine(left, y, right, y, grid)
            if (!plain && p % 50 == 0) canvas.drawText("$p%", 0f, y + label.textSize / 3, label)
        }
        if (!plain) {
            canvas.drawText("0", left, height - 2 * d, label)
            canvas.drawText(minutes, right - label.measureText(minutes), height - 2 * d, label)
        }
        val best = values.maxOrNull() ?: return
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = left + (right - left) * i / (slots - 1)
            val y = bottom - (bottom - top) * (v / best).toFloat()
            if (i == 0) { path.moveTo(x, y); path.lineTo(x + 0.1f, y) } else path.lineTo(x, y)
        }
        canvas.drawPath(path, line)
    }
}

/** The thermal bars: a heat run from left to right. Without a run, and after a run stopped, a row of short grey ones. */
class BarsView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var line = listOf<Double>()
    private var peak = 0.0
    private var share = 1f
    private var mark: Pair<Float, String>? = null
    private val label = context.words(14f).paint.apply { color = TEXT; textSize = minOf(textSize, 18 * d) }

    /** [share]: how much of the planned time the run lasted. [mark]: a dot with a short label, and where it is from 0 to 1. */
    fun show(line: List<Double>, peak: Double, share: Float = 1f, mark: Pair<Float, String>? = null) {
        this.line = line; this.peak = peak; this.share = share; this.mark = mark
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = shade()

    /** Free room above the bars for the label and its dot. */
    private fun room() = if (mark == null) 4 * d else label.textSize + 22 * d

    private fun shade() {
        paint.shader = LinearGradient(0f, height + d, 0f, room() - 4 * d, THERMAL, THERMAL_AT, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val count = (width / (5.72f * d)).roundToInt().coerceAtLeast(1)
        val step = width.toFloat() / count
        val tall = bars(line, peak, (count * share).roundToInt().coerceIn(1, count))
        paint.color = -1
        if (tall.isNotEmpty()) shade()
        for (i in 0 until count) {
            if (i == tall.size) { paint.shader = null; paint.color = OUTLINE }
            val x = step * (i + 0.5f)
            val h = if (i >= tall.size) 12 * d else tall[i] * (height - room())
            canvas.drawRect(x - 2 * d, height - h, x + 2 * d, height.toFloat(), paint)
        }
        val (at, text) = mark ?: return
        if (tall.isEmpty()) return
        val bar = (at * count).toInt().coerceIn(0, tall.lastIndex)
        val x = (step * (bar + 0.5f)).coerceIn(5 * d, width - 5 * d)
        val y = height - tall[bar] * (height - room()) - 8 * d
        paint.shader = null
        paint.color = TEXT
        canvas.drawRect(x - d / 2, label.textSize + 5 * d, x + d / 2, y, paint)
        canvas.drawCircle(x, y, 4.5f * d, paint)
        val wide = label.measureText(text)
        canvas.drawText(text, (x - wide / 2).coerceIn(8 * d, maxOf(8 * d, width - 8 * d - wide)), label.textSize, label)
    }
}

/** The minutes under the thermal bars, evenly spread from left to right. */
class AxisView(context: Context, private val marks: List<String>) : View(context) {
    private val d = resources.displayMetrics.density
    private val label = context.words(14f, GREY).paint.apply { color = GREY; textSize = minOf(textSize, 18 * d) }

    override fun onDraw(canvas: Canvas) = marks.forEachIndexed { i, mark ->
        val wide = label.measureText(mark)
        val x = when (i) {
            0 -> 8 * d
            marks.lastIndex -> width - 8 * d - wide
            else -> width.toFloat() * i / marks.lastIndex - wide / 2
        }
        canvas.drawText(mark, x, 8 * d + label.textSize, label)
    }
}

/** A CPU score as a thermal bar from edge to edge, with a white line at 1,000 points. */
class ScoreBar(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint()
    private var score = 0
    private var end = 1

    fun show(score: Int, end: Int) { this.score = score; this.end = end; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        paint.shader = null
        paint.color = 0xFF16181E.toInt()
        canvas.drawRect(0f, 5 * d, w, height - 5 * d, paint)
        paint.color = -1
        paint.shader = LinearGradient(0f, 0f, w, 0f, THERMAL, THERMAL_AT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 5 * d, w * score / end, height - 5 * d, paint)
        paint.shader = null
        paint.color = TEXT
        val x = w * 1000 / end
        canvas.drawRect(x - d, 0f, x + d, height.toFloat(), paint)
    }
}

/**
 * A very big number, or a few words on fixed lines. As tall as its digits, without the empty room of normal text,
 * and it shrinks to fit the width. Never bigger than [size], also with large text on the phone.
 */
class BigText(context: Context, private val size: Int, weight: Int, private val end: Boolean = false) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = context.heading("", 20f, weight).paint.apply { color = TEXT; letterSpacing = if (size > 90) -0.045f else -0.03f }
    private var lines = listOf<String>()
    private val box = Rect()

    fun show(text: String) {
        lines = text.split("\n")
        contentDescription = text.replace("\n", " ")
        requestLayout()
        invalidate()
    }

    private fun digits(): Int { paint.getTextBounds("0", 0, 1, box); return box.height() }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        paint.textSize = size * d
        val most = lines.maxOfOrNull { paint.measureText(it) } ?: 0f
        if (most > w && w > 0) paint.textSize *= 0.99f * w / most
        val under = if (lines.lastOrNull()?.contains(',') == true) 0.2f else 0.04f // room for a comma
        setMeasuredDimension(w, (digits() + (lines.size - 1).coerceAtLeast(0) * paint.textSize + under * paint.textSize).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val first = digits().toFloat()
        lines.forEachIndexed { i, text ->
            paint.getTextBounds(text, 0, text.length, box)
            canvas.drawText(text, if (end) (width - box.right).toFloat() else -box.left.toFloat(), first + i * paint.textSize, paint)
        }
    }
}
