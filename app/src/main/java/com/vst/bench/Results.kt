package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun n(v: Int) = "%,d".format(Locale.US, v)
private fun JSONObject.test() = getString("test")
private fun JSONObject.full() = getString("ended") == "complete"
fun JSONObject.planned() = optInt("seconds_planned", Runner.HEAT_SECONDS)
fun JSONObject.short() = planned() < Runner.HEAT_SECONDS
fun JSONObject.fullHeat() = Score.isHeat(test()) && full() && has("peak")
/** What 1,000 points are for this result. */
fun markOf(r: JSONObject) = if (Score.isGpu(r.test())) "Samsung ${Score.GPU_REFERENCE}" else "Samsung ${Score.PHONE}${if (Score.MARK_IS_FINAL || oldCpu(r)) "" else ", not final yet"}"
fun testName(test: String) = (if (Score.isGpu(test)) "GPU" else "CPU") + if (Score.isHeat(test)) " heat test" else " test"

/** How long the test takes: 1 min, or the chosen length of a heat test. */
fun testLength(r: JSONObject) = if (Score.isHeat(r.test())) minutes(r.planned()) else "1 min"

/** CPU heat test 20 min, with the length smaller and grey. */
fun Activity.testTitle(r: JSONObject): CharSequence {
    val name = testName(r.test())
    return SpannableStringBuilder("$name ${testLength(r)}").apply {
        for (span in listOf(RelativeSizeSpan(0.7f), ForegroundColorSpan(GREY), TypefaceSpan(resources.getFont(R.font.inter)))) setSpan(span, name.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
private fun minutes(seconds: Int) = if (seconds < 60) "$seconds s" else "${(seconds + 5) / 60} min"
fun long(seconds: Int) = if (seconds < 60) "$seconds seconds" else "${seconds / 60} minutes"

/** The speeds of a heat run for its thermal bars, without the effect of the camera view. */
fun heatLine(r: JSONObject): List<Double> {
    val samples = r.optJSONArray("samples") ?: JSONArray()
    if (samples.length() == 0) return listOf()
    return Score.line(List(samples.length()) { samples.getJSONObject(it).getDouble("score") }, Score.isGpu(r.test()))
}

/** A result in the list: what it says, and its big number. */
fun summary(r: JSONObject): Pair<String, String> {
    val test = r.test()
    return when {
        r.fullHeat() -> "${n(r.getInt("peak"))} peak, ${n(r.getInt("after"))} after" to "${r.getInt("keeps")}%"
        r.full() && test == "cpu" -> "All cores" to n(r.getInt("all_cores"))
        r.full() && test == "gpu" -> "%.1f frames per second".format(Locale.US, r.getDouble("fps")) to n(r.getInt("gpu"))
        r.full() -> "Too short for a result" to "–"
        Score.isHeat(test) -> "Stopped after ${minutes(r.optInt("seconds"))}" to "–"
        else -> "Stopped" to "–"
    }
}

/** 27 Dec, 22:02, Light, Before update */
fun details(r: JSONObject): String = listOfNotNull(
    SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date(r.getLong("time"))),
    mode(r)?.takeIf { it != Mode.UNSURE }?.label ?: "power mode not known".takeIf { summary(r).second != "–" },
    "old CPU test".takeIf { oldCpu(r) },
    r.optString(RUN_NAME).ifEmpty { null },
).joinToString(", ")

/** One line for every result, newest first. */
@SuppressLint("SetTextI18n") // a test app, in English only
class ResultList(private val activity: Activity, private val open: (JSONObject) -> Unit) {
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun show(all: List<JSONObject>) {
        view.removeAllViews()
        for (r in all.reversed()) { view.addView(row(r), wide()); view.addView(View(activity).apply { setBackgroundColor(LINE) }, wide(activity.dp(1))) }
    }

    private fun row(r: JSONObject): View {
        val (about, value) = summary(r)
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(86)
            background = touch(null)
            setPadding(0, dp(8), 0, dp(8))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.heading(activity.testTitle(r), 20f))
                addView(context.words(15f, GREY, text = about))
                addView(context.words(14f, GREY, text = details(r)))
            }, part().apply { marginEnd = dp(12) })
            addView(context.heading(value, 20f).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 38f)
                if (value == "–") setTextColor(GREY)
                maxLines = 1
            })
            asButton { open(r) }
        }
    }
}

/** The screen of one result. */
@SuppressLint("SetTextI18n")
class ResultPage(
    private val activity: Activity, private val back: () -> Unit, private val share: (JSONObject) -> Unit,
    private val askMode: (JSONObject) -> Unit, private val settings: () -> Unit, private val delete: (JSONObject) -> Unit, private val compare: (JSONObject) -> Unit,
    private val send: (JSONObject) -> Unit, private val picture: (JSONObject) -> Unit,
    private val again: () -> Unit, private val why: () -> Unit, private val all: () -> List<JSONObject>, private val web: (String) -> Unit,
) {
    private val side = dp(24)
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var statusBar = 0
    private var result: JSONObject? = null
    val view = ScrollView(activity).apply {
        isFillViewport = true
        visibility = View.GONE
        setBackgroundColor(BACKGROUND)
        addView(body)
    }
    val open get() = result != null

    private fun dp(v: Int) = activity.dp(v)

    /** The room that the status bar and the navigation bar take. */
    fun insets(left: Int, top: Int, right: Int, bottom: Int) {
        view.setPadding(left, view.paddingTop, right, bottom)
        if (top != statusBar) { statusBar = top; result?.let(::fill) }
    }

    fun show(r: JSONObject) {
        result = r
        fill(r)
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
    }

    /** Something in the open result changed. Stays where it was scrolled to. */
    fun update(r: JSONObject) { result = r; fill(r) }

    fun hide() {
        result = null
        view.visibility = View.GONE
        body.removeAllViews()
    }

    private fun fill(r: JSONObject) {
        body.removeAllViews()
        body.setPadding(0, 0, 0, dp(24))
        val picture = r.test() == "gpu" && r.full()
        view.setPadding(view.paddingLeft, if (picture) 0 else statusBar, view.paddingRight, view.paddingBottom) // the picture goes up behind the status bar
        if (picture) gpu(r) else {
            body.addView(header(r, GREY), wide(top = dp(8), side = dp(14)))
            gap(16)
            when {
                Score.isHeat(r.test()) -> heat(r)
                r.full() -> cpu(r)
                else -> stopped(r)
            }
        }
        hood(r)
        var top = 28
        fun button(label: String, main: Boolean = false, click: () -> Unit) { add(activity.pill(label, main, click), top = top, height = dp(60)); top = 12 }
        val problem = Send.problem(r)
        val sent = sentOn(r)
        if (sent != null) {
            val url = r.optString(SENT_URL)
            add(activity.words(16f, weight = 600, text = sent + if (url.isEmpty()) " as a test" else ""), top = 28)
            add(note(if (url.isEmpty()) "Nothing is public." else "VST checks every result."), top = 2)
            top = 16
            if (url.isNotEmpty()) button("See it on GitHub") { web(url) }
        } else if (problem == null) button("Send my result", main = true) { send(r) }
        if (Picture.has(r)) {
            if (problem != null) { add(note(problem), top = top); top = 12 }
            button("Share a picture") { picture(r) }
        }
        if (comparable(r)) button("Compare with other phones") { compare(r) }
        add(activity.words(16f, GREY, 600, "Delete this result").apply {
            gravity = Gravity.CENTER
            background = touch(null, dp(24).toFloat())
            asButton { delete(r) }
        }, top = top, height = dp(48))
    }

    // ---- The parts ----

    private fun add(v: View, top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = body.addView(v, wide(height, top = dp(top), side = side))

    /** Free room between the parts: more of it on a tall screen. */
    private fun gap(least: Int) = body.addView(View(activity).apply { minimumHeight = dp(least) }, LinearLayout.LayoutParams(0, 0, 1f))

    private fun note(text: String, color: Int = GREY) = activity.words(15f, color, text = text).apply { setLineSpacing(0f, 1.2f) }

    private fun row(label: String, value: String) = add(LinearLayout(activity).apply {
        addView(context.words(16f, GREY, text = label))
        addView(context.words(16f, weight = 600, text = value).apply { gravity = Gravity.END }, part().apply { marginStart = dp(16) })
    }, top = 8)

    private fun header(r: JSONObject, color: Int) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(context.iconButton(R.drawable.ic_back, "Back", back), LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.heading(activity.testTitle(r), 22f))
            addView(context.words(14f, color, text = Phone.NAME))
        }, part().apply { marginStart = dp(8); marginEnd = dp(8) })
        addView(context.iconButton(R.drawable.ic_share, "Share this result") { share(r) }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    private fun old(r: JSONObject) { if (oldCpu(r)) add(note("Made with the old CPU test. It isn't compared with new results: its Encrypt job was unfair to some chips.", AMBER), top = 8) }

    /** How the test started and how warm the phone got. */
    private fun conditions(r: JSONObject) {
        val mode = mode(r)?.label ?: "Not sure"
        add(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            background = touch(null)
            addView(context.words(16f, GREY, text = "Power mode"))
            addView(context.words(16f, AMBER, 600, mode).apply { gravity = Gravity.END }, part().apply { marginStart = dp(16) })
            addView(context.icon(R.drawable.ic_next, AMBER), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(6) })
            contentDescription = "Power mode: $mode, change"
            asButton { askMode(r) }
        })
        batteryAtStart(r)?.let { row("Battery at the start", it) }
        heatWarning(r)?.let {
            // Many phones slow down without ever telling Android, so this says both.
            if (it == "None given" && r.fullHeat() && r.getInt("keeps") < 90) add(note("Slowed to ${r.getInt("keeps")}%. The phone gave no heat warning."), top = 8)
            else row("Heat warning from phone", it)
        }
        val warm = warmth(r)
        if (warm.isEmpty()) return
        add(note("From the start to the warmest moment"), top = 24)
        for ((name, value) in warm) row(name, value)
    }

    /** What most benchmark apps don't show. */
    private fun hood(r: JSONObject) {
        val hood = underTheHood(r)
        if (hood.rows.isEmpty() && hood.jobs.isEmpty()) return
        add(activity.heading("Under the hood", 21f), top = 32)
        for ((name, value) in hood.rows) row(name, value)
        if (hood.rows.any { it.first in CORE_GROUPS }) add(note("Core speed at the start → at the end, measured while the cores worked."), top = 8)
        hood.rows.firstOrNull { it.first == "Heat limit" }?.let { add(note(heatLimitNote(it.second)), top = 8) }
        if (Score.isGpu(r.test())) add(note("Core speeds: only in the CPU tests."), top = 8)
        if (hood.jobs.isEmpty()) return
        fun line(a: String, b: String, c: String, head: Boolean) = add(LinearLayout(activity).apply {
            val size = if (head) 14f else 16f
            addView(context.words(size, GREY, text = a), part())
            for (v in listOf(b, c)) addView(context.words(size, if (head) GREY else TEXT, if (head) 400 else 600, v).apply { gravity = Gravity.END }, part().apply { marginStart = dp(8) })
        }, top = if (head) 20 else 8)
        line("Score per job", hood.heads.first, hood.heads.second, true)
        for ((job, first, second) in hood.jobs) line(job, first, second, false)
    }

    // ---- One screen for every kind of result ----

    /** Above the scores of a CPU test: that a core was held back and what to check, and after such a run, how the next one went. */
    private fun speedPanel(r: JSONObject) {
        val slow = slow(r)?.takeIf { !it.byPhone } // that one has its label under the score
        val change = slowBefore(r, all())?.let { difference(it, r) }
        val light = slow == null && mode(r) == Mode.LIGHT
        if (slow == null && change == null && !light) return
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = round(CARD, dp(18).toFloat())
            setPadding(dp(16), dp(18), dp(16), dp(18))
        }
        fun put(v: View, top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = panel.addView(v, wide(height, top = dp(top)))
        fun text(text: String, color: Int = TEXT) = activity.words(15f, color, text = text).apply { setLineSpacing(0f, 1.2f) }
        put(activity.heading(change?.title ?: slow?.title ?: "Made in Light mode", 23f).apply { setTextColor(AMBER) })
        change?.let { c ->
            c.about?.let { put(text(it), top = 6) }
            fun line(cells: List<String>, head: Boolean, top: Int) = put(LinearLayout(activity).apply {
                fun cell(text: String, color: Int, weight: Int = 400) = context.words(if (head) 14f else 15f, color, weight, text)
                fun share(part: Float) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, part)
                addView(cell(cells[0], GREY), share(1.3f))
                addView(cell(cells[1], GREY), share(1f).apply { marginStart = dp(6) })
                addView(LinearLayout(context).apply { // how much faster stands under the new number
                    orientation = LinearLayout.VERTICAL
                    addView(cell(cells[2], if (head) GREY else TEXT, if (head) 400 else 600))
                    if (cells[3].isNotEmpty()) addView(cell(cells[3], AMBER, 600))
                }, share(1.4f).apply { marginStart = dp(6) })
            }, top)
            line(listOf("", "Before", "Now", ""), true, 12)
            for (row in c.rows) line(row, false, 8)
        }
        (slow?.about ?: if (light) lightIsSlower(brand(r)) else null)?.let { put(text(it), top = if (change != null) 14 else 6) }
        for ((name, help) in slow?.checks ?: listOf()) {
            put(activity.words(15f, weight = 600, text = name), top = 12)
            put(text(help, GREY))
        }
        if (slow != null || light) {
            put(activity.pill("Test again", main = true, click = again), top = 18, height = dp(56))
            if (slow?.settings != false) put(activity.pill(settingsLabel(brand(r)), click = settings), top = 12, height = dp(52))
        }
        body.addView(panel, wide(side = dp(16), bottom = dp(26)))
    }

    /** The phone itself held back the one-core score: what that means, and why. */
    private fun held(slow: Slow) = add(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = round(CARD, dp(16).toFloat())
        setPadding(dp(16), dp(16), dp(16), dp(4))
        addView(activity.words(16f, AMBER, 600, HELD))
        addView(activity.words(15f, text = slow.about).apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(4)))
        addView(activity.words(15f, AMBER, 600, "Why?").apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            background = touch(null)
            asButton(why)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }, top = 4).also { add(View(activity), height = dp(12)) }

    private fun cpu(r: JSONObject) {
        val one = r.getInt("one_core")
        val all = r.getInt("all_cores")
        val end = barEnd(maxOf(one, all))
        speedPanel(r)
        fun score(label: String, score: Int, about: String, under: () -> Unit = {}) {
            add(activity.heading(label, 22f, 500))
            add(BigText(activity, 100, 700).apply { show(n(score)) }, top = 8)
            body.addView(ScoreBar(activity).apply { show(score, end) }, wide(dp(36), top = dp(4), bottom = dp(10)))
            under()
            add(note(about))
        }
        val held = slow(r)?.takeIf { it.byPhone }
        score("One core", one, "One job at a time. Matters for opening apps and scrolling.") { if (held != null) held(held) }
        ranOn(r)?.split("\n")?.let { lines ->
            add(activity.words(16f, weight = 600, text = lines.joinToString("\n")).apply { setLineSpacing(0f, 1.2f) }, top = 6)
        }
        gap(28)
        val cores = r.optJSONObject("phone")?.optInt("cores") ?: 0
        score("All cores", all, "All ${if (cores > 0) "$cores " else ""}cores together. Matters for heavy work, such as exporting a video.")
        if (held != null) add(note(fasterThanMark(r) ?: "Ranked as always"), top = 4)
        gap(16)
        row("White line", "1,000 = ${markOf(r)}")
        old(r)
        conditions(r)
    }

    private fun gpu(r: JSONObject) {
        val tall = minOf(dp(430), activity.resources.displayMetrics.heightPixels * 47 / 100)
        body.addView(FrameLayout(activity).apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.gpu_scene)
                scaleType = ImageView.ScaleType.CENTER_CROP
            })
            addView(View(context).apply {
                background = GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    setColors(intArrayOf(0xD10E1014.toInt(), 0x400E1014, 0x000E1014, BACKGROUND), floatArrayOf(0f, 0.32f, 0.55f, 1f))
                }
            })
            addView(header(r, TEXT), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(14), statusBar + dp(8), dp(14), 0) })
        }, wide(tall))
        add(BigText(activity, 136, 700).apply { show(n(r.getInt("gpu"))) }, top = -72)
        add(activity.heading("%.1f frames per second".format(Locale.US, r.getDouble("fps")), 24f, 500))
        gap(16)
        add(note("How fast the graphics chip draws our own 3D scene. Matters for games."))
        gap(16)
        row("1,000 points", "= Samsung ${Score.GPU_REFERENCE}")
        conditions(r)
    }

    private fun heat(r: JSONObject) {
        val full = r.fullHeat()
        val planned = r.planned()
        val line = heatLine(r)
        if (full) {
            add(BigText(activity, 176, 700).apply { show("${r.getInt("keeps")}%") })
            add(activity.number(21, smallest = 14).apply { text = "of its speed kept after ${long(planned)}"; letterSpacing = 0f }, top = 14, height = dp(30)) // always on one line
        } else {
            add(BigText(activity, 62, 700).apply { show(if (r.full()) "Too short\nfor a result" else "Stopped\nafter ${minutes(r.optInt("seconds"))}") })
            if (!r.full()) add(activity.heading(reason(r), 21f, 500), top = 12)
        }
        gap(28)
        add(LinearLayout(activity).apply {
            fun side(label: String, value: String, end: Boolean) = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.words(15f, GREY, text = label).apply { if (end) gravity = Gravity.END }, wide(bottom = dp(8)))
                addView(BigText(activity, if (full) 40 else 34, 600, end).apply { show(value) }, wide())
            }
            addView(side("Peak", if (r.has("peak")) n(r.getInt("peak")) else "–", false), part())
            addView(side("After ${long(planned)}", if (full) n(r.getInt("after")) else "No result", true), part().apply { marginStart = dp(16) })
        })
        if (line.isNotEmpty()) {
            val warned = firstWarning(r)
            val slots = planned * 1000 / maxOf(1, r.optInt("sample_ms", Runner.SAMPLE_MS))
            body.addView(BarsView(activity).apply {
                show(line, if (r.has("peak")) r.getInt("peak").toDouble() else line.max(), if (r.full()) 1f else line.size.toFloat() / maxOf(slots, line.size),
                    warned?.let { (it.first + 0.5f) / (if (r.full()) line.size else maxOf(slots, line.size)) to it.second })
                contentDescription = if (full) "Speed over ${long(planned)}, from ${n(r.getInt("peak"))} to ${n(r.getInt("after"))}" else "Speed until the test stopped"
                warned?.let { contentDescription = "$contentDescription. First heat warning: ${it.second}" }
            }, wide(minOf(dp(270), activity.resources.displayMetrics.heightPixels * 29 / 100), top = dp(10)))
            body.addView(AxisView(activity, marks(planned)), wide(dp(28)))
        }
        gap(16)
        when {
            !full -> add(note("Not a full result. How much it keeps only counts after the full ${long(planned)}."))
            r.has("lowest") -> row("Throttles after", if (r.has("throttles_after")) r.getInt("throttles_after").let { "%d:%02d minutes".format(Locale.US, it / 60, it % 60) } else "Didn't throttle")
        }
        if (full) {
            if (r.has("average")) row("Average", "${n(r.getInt("average"))}, ${(100.0 * r.getInt("average") / maxOf(1, r.getInt("peak"))).roundToInt()}% of the peak")
            if (r.has("lowest")) row("Lowest 30 seconds", "${r.getInt("lowest")}% of the peak")
            else add(note("Too short or uneven to work out the lowest speed and the throttling."), top = 8)
            if (r.short()) add(note("Short run: don't compare it with 20-minute runs."), top = 8)
        }
        row("1,000 points", "= ${markOf(r)}")
        old(r)
        conditions(r)
    }

    /** A 1-minute test that didn't finish. */
    private fun stopped(r: JSONObject) {
        add(BigText(activity, 62, 700).apply { show("Stopped") })
        add(activity.heading(reason(r), 21f, 500), top = 12)
        gap(28)
        add(note("Not a full result, so there is no score. Run the test again."))
        gap(16)
        conditions(r)
    }

    private fun reason(r: JSONObject) = r.getString("ended").replaceFirstChar { it.uppercase() }.removeSuffix(".") + "."
}
