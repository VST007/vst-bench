package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * The screen during a test. Dark, plain and still, and the same in every look, so it can't change a score:
 * no moving effects, no gradients, and nothing is drawn again unless a number changed.
 */
@SuppressLint("SetTextI18n") // a test app, in English only
class RunPage(private val activity: Activity) {
    private val side = activity.dp(24)
    private val name = activity.heading("", 22f)
    private val oneCore = Step("One core")
    private val allCores = Step("All cores")
    private val points = activity.number(60)
    private val other = activity.number(60)
    private val otherLabel = activity.words(15f, GREY)
    private val chart = ChartView(activity, plain = true)
    private val whenRead = activity.words(14f, GREY, text = "At the start of the test")
    private val battery = activity.words(18f, weight = 500)
    private val chip = activity.words(18f, weight = 500)
    private val gpu = activity.words(18f, weight = 500)
    private val warning = activity.words(15f, GREY)
    private val done = View(activity).apply { setBackgroundColor(DIM_AMBER) }
    private val rest = View(activity).apply { setBackgroundColor(LINE) }
    private val length = activity.words(15f, GREY)
    private val sofar = activity.words(15f, GREY)
    private var shown: Any? = null
    // Asked once, before any test: a sensor that the phone blocks stays blocked, one that sleeps doesn't count as blocked.
    private val hidden = mapOf(chip to !Phone.gives(gpu = false), gpu to !Phone.gives(gpu = true))

    private val preview = SurfaceView(activity).apply {
        visibility = View.GONE
        contentDescription = "Live picture of the GPU test"
        holder.setFixedSize(1280, 720)
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) = Native.gpuPreview(h.surface)
            override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(h: SurfaceHolder) = Native.gpuPreview(null)
        })
    }
    private val steps = column(oneCore.view to wide(), allCores.view to wide(top = activity.dp(32)))
    private val numbers = line(
        column(points to wide(activity.dp(64)), activity.words(15f, GREY, text = "points now") to wide()),
        column(other to wide(activity.dp(64)), otherLabel to wide()),
    )

    val view = ScrollView(activity).apply {
        isFillViewport = true
        visibility = View.GONE
        setBackgroundColor(TEST_BACKGROUND)
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(24)) }
        fun gap() = body.addView(View(activity).apply { minimumHeight = dp(16) }, LinearLayout.LayoutParams(0, 0, 1f))
        body.addView(name, wide(side = side))
        gap()
        body.addView(steps, wide(side = side))
        body.addView(preview, wide(resources.displayMetrics.widthPixels * 9 / 16))
        gap()
        body.addView(numbers, wide(side = side))
        body.addView(chart, wide(dp(72), side = side, top = dp(20)))
        gap()
        body.addView(whenRead, wide(side = side, bottom = dp(8)))
        body.addView(line(sensor("Battery", battery), sensor("Chip", chip), sensor("GPU", gpu)), wide(side = side))
        body.addView(warning, wide(side = side, top = dp(12)))
        gap()
        body.addView(LinearLayout(activity).apply {
            addView(done, LinearLayout.LayoutParams(0, dp(6), 0f))
            addView(rest, LinearLayout.LayoutParams(0, dp(6), 1f))
        }, wide(side = side))
        body.addView(LinearLayout(activity).apply { addView(length, part()); addView(sofar) }, wide(side = side, top = dp(10)))
        gap()
        body.addView(activity.words(15f, GREY, text = "Keep the app open and don't touch the phone.").apply { gravity = android.view.Gravity.CENTER_HORIZONTAL }, wide(side = side, bottom = dp(16)))
        body.addView(activity.pill("Stop") { Runner.stop("stopped by you") }, wide(dp(60), side = side))
        addView(body)
    }

    private fun column(vararg views: Pair<View, LinearLayout.LayoutParams>) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        for ((v, place) in views) addView(v, place)
    }

    private fun line(vararg views: View) = LinearLayout(activity).apply {
        isBaselineAligned = false
        views.forEachIndexed { i, v -> addView(v, part().apply { if (i > 0) marginStart = dp(12) }) }
    }

    private fun sensor(label: String, value: TextView) = column(activity.words(14f, GREY, text = label) to wide(), value to wide())

    /** One half of the CPU test: a dot while it runs, a check mark after it. */
    private inner class Step(label: String) {
        private val dot = View(activity).apply { background = round(AMBER, dp(7).toFloat()) }
        private val check = activity.icon(R.drawable.ic_done, GREY)
        private val title = activity.heading(label, 30f)
        private val state = activity.words(15f, GREY)
        val view = LinearLayout(activity).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(FrameLayout(activity).apply {
                addView(dot, FrameLayout.LayoutParams(dp(14), dp(14), android.view.Gravity.CENTER))
                addView(check, FrameLayout.LayoutParams(dp(26), dp(26), android.view.Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(26), dp(26)))
            addView(LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(state) }, part().apply { marginStart = dp(16) })
        }

        fun set(text: String, running: Boolean, finished: Boolean) {
            dot.visibility = if (running) View.VISIBLE else View.GONE
            check.visibility = if (finished) View.VISIBLE else View.GONE
            title.setTextColor(if (running) TEXT else GREY)
            state.text = text
        }
    }

    fun show(on: Boolean) {
        shown = null
        if (on) {
            val test = Runner.test
            val heat = Score.isHeat(test)
            name.text = (if (Score.isGpu(test)) "GPU" else "CPU") + if (heat) " heat test" else " test"
            steps.visibility = visible(test == "cpu")
            whenRead.visibility = visible(test == "cpu")
            preview.visibility = visible(Score.isGpu(test))
            numbers.visibility = visible(test != "cpu")
            chart.visibility = visible(heat)
            otherLabel.text = if (heat) "of its peak" else "frames per second"
            chart.show(listOf(), 1, "")
            view.scrollTo(0, 0)
            view.visibility = View.VISIBLE
            update()
        } else {
            preview.visibility = View.GONE
            view.visibility = View.GONE
        }
    }

    private fun visible(on: Boolean) = if (on) View.VISIBLE else View.GONE

    fun update() {
        val samples = Runner.samples
        val reading = Runner.latest ?: Runner.before
        val progress = Runner.progress
        val planned = Runner.planned
        val now = listOf(Runner.test, samples.size, reading, progress, planned)
        if (now == shown) return
        shown = now

        temperature(battery, reading?.batteryC, reading != null)
        temperature(chip, reading?.chipC, reading != null)
        temperature(gpu, reading?.gpuC, reading != null)
        // From the same reading as the temperatures, so it costs the test nothing extra.
        val status = reading?.status ?: 0
        val text = "Heat warning from phone: ${if (reading == null) "–" else if (status == 0) "none given" else warningName(status)}"
        if (text != warning.text.toString()) { warning.text = text; warning.setTextColor(if (status > 0) AMBER else GREY) }
        (done.layoutParams as LinearLayout.LayoutParams).weight = progress
        (rest.layoutParams as LinearLayout.LayoutParams).weight = 1 - progress
        done.requestLayout()

        if (Runner.test == "cpu") {
            // Counts the eight jobs. A clock that ticks would make the phone draw during the one-core test.
            val job = (progress * 2 * Score.JOBS.size).toInt()
            val first = job < Score.JOBS.size
            oneCore.set(if (first) "One job at a time" else "Done", first, !first)
            allCores.set(if (first) "Next" else "All ${Phone.CORES} cores working together", !first, false)
            length.text = "About 1 minute"
            sofar.text = "Step ${job + 1} of ${2 * Score.JOBS.size}"
            return
        }
        val gpuTest = Score.isGpu(Runner.test)
        val heat = Score.isHeat(Runner.test)
        val line = Score.line(samples, gpuTest)
        // Both numbers of the 1-minute test are from the newest 10 seconds, so they always fit together.
        points.text = (if (heat) line else samples).lastOrNull()?.let { "%,d".format(Locale.US, it.toInt()) } ?: "–"
        // In a 1-minute test a share of the peak would only look like a result.
        other.text = if (line.isEmpty()) "–" else if (heat) "${Score.now(line)}%" else "%.1f".format(Locale.US, Runner.rate)
        if (heat) chart.show(line, Runner.slots, "")
        val seconds = (progress * planned).toInt()
        length.text = if (!heat) "About 1 minute" else if (planned < 60) "$planned seconds" else "${planned / 60} minutes"
        sofar.text = when {
            samples.isEmpty() -> "Starting"
            heat -> "%d:%02d".format(Locale.US, seconds / 60, seconds % 60)
            else -> "$seconds of $planned seconds"
        }
    }

    private fun temperature(view: TextView, celsius: Double?, known: Boolean) {
        // The OPPO's GPU sensor sleeps now and then, also at the start. That isn't hidden, there is only no value right now.
        view.text = if (celsius != null) "%.1f °C".format(Locale.US, celsius) else if (!known) "–" else if (hidden[view] == true) "Hidden by this phone" else "No reading right now"
        view.textSize = if (celsius == null && known) 14f else 18f
    }
}
