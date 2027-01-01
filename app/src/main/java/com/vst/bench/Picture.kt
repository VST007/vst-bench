package com.vst.bench

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONObject
import java.util.Locale

/**
 * One result as a picture to share. Always 1080 x 1350 pixels, whatever the screen or the text size of the phone.
 * All positions are for 540 x 675, and everything is drawn twice as big.
 */
class Picture(private val context: Context) {
    private val bitmap = Bitmap.createBitmap(2 * W, 2 * H, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap).apply { scale(2f, 2f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val inter = context.resources.getFont(R.font.inter)
    private val grotesk = context.resources.getFont(R.font.space_grotesk)

    companion object {
        const val W = 540
        const val H = 675
        private const val SIDE = 36f

        /** Everything with a score. A stopped run has nothing to show. */
        fun has(r: JSONObject) = r.optString("ended") == "complete" && summary(r).second != "–"

        fun modeText(r: JSONObject) = when (val m = mode(r)) { null, Mode.UNSURE -> "Power mode not known"; else -> "${m.label} mode" }
    }

    private fun n(v: Int) = "%,d".format(Locale.US, v)

    /** Writes on the line [y], from [x] to the right, or with [end] up to [x]. Shrinks to fit [room]. Gives back its width. */
    private fun write(text: String, x: Float, y: Float, size: Float, color: Int = TEXT, weight: Int = 400, title: Boolean = false, end: Boolean = false, room: Float = W - 2 * SIDE, tight: Float = 0f): Float {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (title) grotesk else inter
            fontVariationSettings = "'wght' $weight"
            textSize = size
            letterSpacing = tight
            this.color = color
        }
        val wide = p.measureText(text)
        if (wide > room) p.textSize = size * room / wide
        val now = p.measureText(text)
        canvas.drawText(text, if (end) x - now else x, y, p)
        return now
    }

    fun draw(r: JSONObject): Bitmap {
        canvas.drawColor(BACKGROUND)
        val test = r.getString("test")
        if (test == "gpu") scene()
        write(Phone.NAME, SIDE, 60f, 30f, weight = 600, title = true, room = 340f)
        val name = write(testName(test), SIDE, 87f, 17f, if (test == "gpu") TEXT else GREY)
        write(testLength(r) + if (oldCpu(r)) ", old version" else "", SIDE + name + 6, 87f, 14f, GREY)
        write("VST Bench", W - SIDE, 60f, 20f, AMBER, 600, title = true, end = true)
        when {
            Score.isHeat(test) -> heat(r)
            test == "cpu" -> cpu(r)
            else -> gpu(r)
        }
        write(modeText(r), SIDE, 649f, 15f, GREY, room = 210f)
        write((if (test == "cpu") "White line: 1,000 = " else "1,000 points = ") + markOf(r), W - SIDE, 649f, 15f, GREY, end = true, room = 270f)
        return bitmap
    }

    private fun heat(r: JSONObject) {
        val wide = write("${r.getInt("keeps")}%", SIDE - 6, 262f, 176f, weight = 700, title = true, tight = -0.05f, room = 330f)
        val x = SIDE + wide + 12
        listOf("of its speed", "kept after", long(r.planned())).forEachIndexed { i, line -> write(line, x, 208f + 26 * i, 20f, 0xFFC9CBD0.toInt(), room = W - SIDE - x) }
        val peak = write("Peak", SIDE, 334f, 17f, GREY)
        write(n(r.getInt("peak")), SIDE + peak + 10, 334f, 32f, weight = 600, title = true)
        val after = write(n(r.getInt("after")), W - SIDE, 334f, 32f, weight = 600, title = true, end = true)
        write("At the end", W - SIDE - after - 10, 334f, 17f, GREY, end = true)
        val bottom = 590f
        val tall = 196f
        fill.shader = LinearGradient(0f, bottom, 0f, bottom - tall, THERMAL, THERMAL_AT, Shader.TileMode.CLAMP)
        val count = 78
        val step = W.toFloat() / count
        bars(heatLine(r), r.getInt("peak").toDouble(), count).forEachIndexed { i, v ->
            canvas.drawRect(step * (i + 0.5f) - 2.5f, bottom - v * tall, step * (i + 0.5f) + 2.5f, bottom, fill)
        }
        fill.shader = null
        val marks = marks(r.planned())
        marks.forEachIndexed { i, mark ->
            val at = 12f + (W - 24f) * i / marks.lastIndex
            if (i == marks.lastIndex) write(mark, W - 12f, 613f, 15f, GREY, end = true) else write(mark, if (i == 0) at else at - 5, 613f, 15f, GREY)
        }
    }

    private fun cpu(r: JSONObject) {
        val one = r.getInt("one_core")
        val all = r.getInt("all_cores")
        val end = barEnd(maxOf(one, all))
        listOf(Triple("One core", one, 232f), Triple("All cores", all, 450f)).forEach { (label, score, y) ->
            write(n(score), SIDE - 4, y, 124f, weight = 700, title = true, tight = -0.045f, room = 370f)
            write(label, W - SIDE, y, 20f, 0xFFC9CBD0.toInt(), end = true)
            fill.shader = LinearGradient(0f, 0f, W.toFloat(), 0f, THERMAL, THERMAL_AT, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, y + 43, W.toFloat() * score / end, y + 73, fill)
            fill.shader = null
            fill.color = TEXT
            canvas.drawRect(W * 1000f / end - 1, y + 38, W * 1000f / end + 1, y + 78, fill)
        }
        heldByPhone(r)?.let { write("$HELD: $it% of its top speed", SIDE, 336f, 16f, AMBER, 600) }
    }

    private fun scene() {
        val scene = BitmapFactory.decodeResource(context.resources, R.drawable.gpu_scene, BitmapFactory.Options().apply { inScaled = false })
        val place = RectF(0f, 0f, W.toFloat(), 470f)
        val wide = minOf(scene.width.toFloat(), scene.height * place.width() / place.height())
        val tall = wide * place.height() / place.width()
        val x = ((scene.width - wide) / 2).toInt()
        val y = ((scene.height - tall) / 2).toInt()
        fill.color = -1
        canvas.drawBitmap(scene, Rect(x, y, x + wide.toInt(), y + tall.toInt()), place, fill)
        fill.shader = LinearGradient(0f, 0f, 0f, 470f, intArrayOf(0xD90E1014.toInt(), 0x4D0E1014, 0x000E1014, BACKGROUND), floatArrayOf(0f, 0.32f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, W.toFloat(), 471f, fill)
        fill.shader = null
    }

    private fun gpu(r: JSONObject) {
        write(n(r.getInt("gpu")), SIDE - 6, 546f, 176f, weight = 700, title = true, tight = -0.05f, room = 474f)
        write("points for classic 3D graphics", SIDE, 600f, 20f, 0xFFC9CBD0.toInt())
    }
}
