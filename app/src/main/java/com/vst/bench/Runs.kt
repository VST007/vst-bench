package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun n(v: Int) = "%,d".format(Locale.US, v)

/** Runs with the same group can stand side by side: the same test, and for heat runs the same length. Null: no score. */
fun group(r: JSONObject): String? = when {
    summary(r).second == "–" -> null
    Score.isHeat(r.getString("test")) -> "${r.getString("test")} ${r.planned()}"
    else -> r.getString("test")
}?.let { if (oldCpu(r)) "$it, old" else it }

/** The main number of a run: how much a heat run keeps in %, else the score. */
private fun points(r: JSONObject) = r.getInt(when (r.getString("test")) { "cpu" -> "all_cores"; "gpu" -> "gpu"; else -> "keeps" })

/** 9% slower, or for a heat run: 7 points less. */
fun against(first: Int, now: Int, heat: Boolean): String {
    val change = if (heat) now - first else (100.0 * (now - first) / maxOf(1, first)).roundToInt()
    return when {
        change == 0 -> if (heat) "The same" else "Same speed"
        heat -> "${abs(change)} ${if (abs(change) == 1) "point" else "points"} ${if (change < 0) "less" else "more"}"
        else -> "${abs(change)}% ${if (change < 0) "slower" else "faster"}"
    }
}

/** The rows under the number of a run. [all]: every run on the screen. */
fun runRows(r: JSONObject, all: List<JSONObject>): List<Pair<String, String>> {
    val test = r.getString("test")
    val phone = r.optJSONObject("phone")
    val first = all.first()
    fun JSONObject.build() = optJSONObject("phone")?.optString("build").orEmpty()
    return listOfNotNull(
        if (test == "cpu") "One core" to n(r.getInt("one_core")) + (if (r === first) "" else ", " + against(first.getInt("one_core"), r.getInt("one_core"), false).lowercase()) else null,
        if (test == "gpu") "Frames per second" to "%.1f".format(Locale.US, r.getDouble("fps")) else null,
        if (Score.isHeat(test)) "Peak" to n(r.getInt("peak")) else null,
        if (Score.isHeat(test)) "After ${long(r.planned())}" to n(r.getInt("after")) else null,
        "Power mode" to (mode(r) ?: Mode.UNSURE).label,
        "Date" to SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date(r.getLong("time"))),
        phone?.optString("android")?.ifEmpty { null }?.let { "Android" to it },
        // An update can keep the Android version, and then only the build number tells the runs apart.
        r.build().ifEmpty { null }?.takeIf { all.map { it.build() }.distinct().size > 1 }?.let { "Build number" to it },
        batteryAtStart(r)?.let { "Battery at the start" to it },
    )
}

/** Picks the runs to compare: only runs of the same test can be chosen together. */
@SuppressLint("SetTextI18n") // a test app, in English only
class SelectPage(private val activity: Activity, private val back: () -> Unit, private val compare: (List<Long>) -> Unit) {
    private val chosen = mutableSetOf<Long>()
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(activity).apply { addView(list) }
    private val button = activity.pill("", main = true) { if (chosen.size >= 2) compare(chosen.toList()) }
    private val about = activity.words(15f, GREY).apply { setLineSpacing(0f, 1.2f) }
    private var all = listOf<JSONObject>()
    var open = false; private set

    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setBackgroundColor(BACKGROUND)
        addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.heading("Select runs", 32f), part())
            addView(activity.words(15f, weight = 600, text = "Cancel").apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(8), 0, dp(8), 0)
                background = touch(null, dp(12).toFloat())
                asButton(back)
            })
        }, wide(top = dp(8)).apply { marginStart = dp(24); marginEnd = dp(16) })
        addView(about, wide(side = dp(24), bottom = dp(8)))
        addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(button, wide(dp(60), side = dp(24), top = dp(16), bottom = dp(24)))
    }

    fun show(all: List<JSONObject>, picked: List<Long>) {
        this.all = all
        about.text = "Only runs of the same test can be compared." + if (all.any(::oldCpu)) " The CPU test is new since version 0.9.6." else ""
        chosen.clear()
        chosen += picked
        fill()
        if (!open) scroll.scrollTo(0, 0)
        view.visibility = View.VISIBLE
        open = true
    }

    fun hide() { open = false; view.visibility = View.GONE; list.removeAllViews() }

    private fun fill() {
        list.removeAllViews()
        val wanted = all.firstOrNull { it.getLong("time") in chosen }?.let(::group)
        for (r in all.reversed()) {
            list.addView(row(r, group(r).let { it != null && (wanted == null || it == wanted) }), wide(side = activity.dp(24)))
            list.addView(View(activity).apply { setBackgroundColor(LINE) }, wide(activity.dp(1), side = activity.dp(24)))
        }
        val ready = chosen.size >= 2
        button.text = if (ready) "Compare ${chosen.size} runs" else "Select at least 2 runs"
        button.isEnabled = ready
        button.alpha = if (ready) 1f else 0.38f
    }

    private fun row(r: JSONObject, free: Boolean): View {
        val time = r.getLong("time")
        val on = time in chosen
        val (about, value) = summary(r)
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(86)
            background = touch(null)
            setPadding(0, dp(8), 0, dp(8))
            alpha = if (free) 1f else 0.38f
            addView(FrameLayout(activity).apply {
                background = if (on) round(AMBER, dp(8).toFloat()) else round(0, dp(8).toFloat(), dp(2), 0xFF6B717C.toInt())
                if (on) addView(activity.icon(R.drawable.ic_done, ON_AMBER), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(16) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.heading(activity.testTitle(r), 20f))
                addView(activity.words(15f, GREY, text = about))
                addView(activity.words(14f, GREY, text = details(r)))
            }, part().apply { marginEnd = dp(12) })
            addView(activity.heading(value, 20f).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 38f)
                maxLines = 1
            })
            asButton { if (on) chosen -= time else chosen += time; fill() }
            isSelected = on
            isEnabled = free
        }
    }
}

/** The chosen runs under each other, oldest first. Every other run is measured against that first one. */
@SuppressLint("SetTextI18n")
class RunsPage(private val activity: Activity, private val back: () -> Unit, private val rename: (JSONObject) -> Unit) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    var times = listOf<Long>(); private set
    val open get() = times.isNotEmpty()
    val view = ScrollView(activity).apply {
        visibility = View.GONE
        setBackgroundColor(BACKGROUND)
        addView(body)
    }

    private fun dp(v: Int) = activity.dp(v)

    fun show(all: List<JSONObject>, times: List<Long>) {
        this.times = times
        update(all)
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
    }

    fun hide() { times = listOf(); view.visibility = View.GONE; body.removeAllViews() }

    fun update(all: List<JSONObject>) {
        val runs = all.filter { it.getLong("time") in times }.sortedBy { it.getLong("time") }
        body.removeAllViews()
        body.setPadding(0, dp(8), 0, dp(24))
        val first = runs.firstOrNull() ?: return
        val test = first.getString("test")
        val heat = Score.isHeat(test)
        body.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.iconButton(R.drawable.ic_back, "Back", back), LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.heading("Your runs", 22f))
                addView(activity.words(14f, GREY, text = "${testName(test)} ${testLength(first)}, ${Phone.NAME}"))
            }, part().apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(activity.iconButton(R.drawable.ic_share, "Share as text") { share(runs) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }, wide(side = dp(14)))
        val end = barEnd(runs.maxOf { if (heat) it.getInt("peak") else points(it) })
        for (r in runs) {
            val name = r.optString(RUN_NAME)
            body.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                background = touch(null)
                addView(activity.icon(R.drawable.ic_edit, AMBER), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
                addView(activity.words(16f, AMBER, 600, name.ifEmpty { "Add a name" }), part())
                if (name.isNotEmpty()) contentDescription = "$name, change the name"
                asButton { rename(r) }
            }, wide(side = dp(24), top = dp(20)))
            body.addView(LinearLayout(activity).apply {
                gravity = Gravity.BOTTOM
                isBaselineAligned = false
                addView(BigText(activity, 88, 700).apply { show(if (heat) "${points(r)}%" else n(points(r))) }, part().apply { marginEnd = dp(12) })
                val text = if (r === first) "First run" else against(points(first), points(r), heat)
                addView(activity.heading(text, 22f).apply { if (r !== first && points(r) < points(first)) setTextColor(AMBER) })
            }, wide(side = dp(24), top = dp(4)))
            body.addView(FrameLayout(activity).apply {
                setBackgroundColor(0xFF16181E.toInt())
                addView(CompareBar(activity).apply { if (heat) show(r.getInt("peak"), r.getInt("after"), end) else show(points(r), points(r), end) })
            }, wide(dp(26), top = dp(12), bottom = dp(10)))
            for ((label, value) in runRows(r, runs)) body.addView(LinearLayout(activity).apply {
                addView(activity.words(16f, GREY, text = label))
                addView(activity.words(16f, weight = 600, text = value).apply { gravity = Gravity.END }, part().apply { marginStart = dp(16) })
            }, wide(side = dp(24), top = dp(4)))
        }
        val notes = notes(runs)
        if (notes.isNotEmpty()) body.addView(activity.words(15f, GREY, text = notes.joinToString("\n")).apply { setLineSpacing(0f, 1.2f) }, wide(side = dp(24), top = dp(24)))
        body.addView(activity.pill("Add another run", click = back), wide(dp(60), side = dp(24), top = dp(28)))
    }

    private fun notes(runs: List<JSONObject>) = listOfNotNull(
        "The big number is all cores together.".takeIf { runs[0].getString("test") == "cpu" },
        "These runs are from different power modes.".takeIf { runs.map { mode(it) ?: Mode.UNSURE }.distinct().size > 1 },
    )

    private fun share(runs: List<JSONObject>) {
        val first = runs.first()
        val heat = Score.isHeat(first.getString("test"))
        val text = listOf("VST Bench: ${testName(first.getString("test"))} ${testLength(first)}, ${Phone.NAME}") + runs.mapIndexed { i, r ->
            val score = if (heat) "${points(r)}% kept" else n(points(r))
            "\n${r.optString(RUN_NAME).ifEmpty { "Run ${i + 1}" }}: $score" + (if (i == 0) "" else ", ${against(points(first), points(r), heat).lowercase()}") +
                runRows(r, runs).joinToString("") { (label, value) -> "\n$label: $value" }
        } + notes(runs).map { "\n$it" }
        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.joinToString("\n")), null))
    }
}
