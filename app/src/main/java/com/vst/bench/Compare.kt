package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun n(v: Int) = "%,d".format(Locale.US, v)

/** What can be compared: the five tabs of the Compare screen and the five rows of two phones. */
enum class Kind(val tab: String, val title: String, val test: String) {
    ONE("One core", "One core", "cpu"), ALL("All cores", "All cores", "cpu"), GPU("GPU", "GPU", "gpu"),
    CPU_HEAT("CPU", "CPU heat", "heat"), GPU_HEAT("GPU", "GPU heat", "gpu_heat");

    val heat get() = Score.isHeat(test)
    // [fastest]: the list of fastest modes, else the one of normal modes. A score from the other list is never filled in.
    private fun speed(s: Scores) = when (this) { ONE -> s.one; ALL -> s.all; GPU -> s.gpu; else -> null }
    private fun kept(s: Scores) = when (this) { CPU_HEAT -> s.cpuHeat; GPU_HEAT -> s.gpuHeat; else -> null }
    fun speed(e: Entry, fastest: Boolean) = speed(e.scores(fastest))
    fun kept(e: Entry, fastest: Boolean) = kept(e.scores(fastest))
    fun speed(e: Entry, mode: Mode) = speed(e.scores(mode))
    fun kept(e: Entry, mode: Mode) = kept(e.scores(mode))
    fun has(e: Entry, mode: Mode) = speed(e, mode) != null || kept(e, mode) != null
    fun has(e: Entry, fastest: Boolean) = speed(e, fastest) != null || kept(e, fastest) != null
    /** Has a result in any mode. */
    fun hasAny(e: Entry) = has(e, false) || has(e, true) || has(e, Mode.LIGHT) || this in e.lightText || this in e.highText || this in e.unsure

    /** The lines under a normal score: the other power modes, each on its own. */
    fun others(e: Entry, fastest: Boolean): List<String> =
        // Everything that VST approved shows in both lists, so no phone looks empty.
        if (e.by == By.COMMUNITY) (listOf(Mode.LIGHT, Mode.NORMAL, Mode.HIGH) - if (fastest) e.brand.fastest else Mode.NORMAL).mapNotNull { m ->
            val s = speed(e, m)
            val h = kept(e, m)
            val text = if (s != null) n(s.best) + (s.core?.takeIf { this == ONE }?.let { ", core at $it%" } ?: "") + ". ${s.note.substringBefore(',')}"
                else if (h != null) "${h.keeps}%, ${n(h.peak)} peak, ${n(h.after!!)} after. ${h.note!!.substringBefore(',')}" else null
            text?.let { "${m.label} mode: $it" }
        } else if (fastest) listOf() else listOfNotNull(e.lightText[this]?.let { "Light mode: $it" }, e.highText[this]?.let { "High performance mode: $it" })

    companion object { fun of(test: String) = entries.first { it.test == test } }
}

const val NOT_TESTED = "Not tested in this mode"

/** Only for phones that have results of the old CPU test. New users never see it. */
const val OLD_CPU_NOTE = "The CPU test is new. Older CPU results aren't shown here."

/** A full result that can stand next to the others. Heat runs only count after 20 minutes, and old CPU tests never. */
fun comparable(r: JSONObject) = !oldCpu(r) &&
    if (Score.isHeat(r.optString("test"))) r.fullHeat() && !r.short() else r.optString("ended") == "complete" && (r.has("all_cores") || r.has("gpu"))

/**
 * This phone, from its own results. Every power mode has its own scores, and a run without a known mode counts for none of
 * them. With [run], that one result is shown instead of the best one of its mode.
 */
fun own(name: String, all: List<JSONObject>, run: JSONObject? = null, maker: Brand = all.lastOrNull()?.let { brand(it) } ?: Brand.OTHER): Entry {
    val runs = all.filter(::comparable)
    fun score(r: JSONObject, k: Kind) = r.getInt(when (k) { Kind.ONE -> "one_core"; Kind.ALL -> "all_cores"; else -> "gpu" })
    fun text(r: JSONObject, k: Kind) = if (k.heat) "${r.getInt("keeps")}%, ${n(r.getInt("peak"))} peak, ${n(r.getInt("after"))} after" else n(score(r, k))
    fun range(v: List<Int>) = if (v.min() == v.max()) n(v.min()) else "${n(v.min())} to ${n(v.max())}"
    fun of(k: Kind, m: Mode) = runs.filter { it.getString("test") == k.test && mode(it) == m }
    fun picked(k: Kind) = run?.takeIf { it.optString("test") == k.test }
    fun coolest(v: List<JSONObject>) = v.minByOrNull { it.optJSONObject("before")?.optDouble("battery_c", 99.0) ?: 99.0 }
    val yours = run?.let { "your run of " + SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date(it.getLong("time"))) }

    fun held(r: JSONObject, k: Kind) = if (k == Kind.ONE) heldByPhone(r) else null
    fun speed(k: Kind, m: Mode): Speed? {
        picked(k)?.takeIf { mode(it) == m }?.let { return Speed(score(it, k), yours!!.replaceFirstChar(Char::uppercase), held = held(it, k)) }
        val some = of(k, m).ifEmpty { return null }
        val scores = some.map { score(it, k) }
        return Speed(scores.max(), if (scores.size == 1) "1 run" else "${scores.size} runs, ${range(scores)}", held = held(some.maxBy { score(it, k) }, k))
    }
    fun kept(k: Kind, m: Mode): Kept? {
        val r = picked(k)?.takeIf { mode(it) == m } ?: coolest(of(k, m)) ?: return null
        return Kept(r.getInt("peak"), r.getInt("after"), r.getInt("keeps"))
    }
    fun lines(m: Mode) = Kind.entries.mapNotNull { k ->
        val one = picked(k)?.takeIf { mode(it) == m }
        val some = of(k, m)
        val line = if (one != null) "${text(one, k)}, $yours" else if (some.isEmpty()) null else if (k.heat) text(coolest(some)!!, k) else range(some.map { score(it, k) })
        line?.let { k to it }
    }.toMap()
    val unsure = Kind.entries.mapNotNull { k ->
        fun unknown(r: JSONObject) = mode(r).let { it == null || it == Mode.UNSURE }
        val count = runs.count { it.getString("test") == k.test && unknown(it) }
        when {
            picked(k)?.let(::unknown) == true -> k to "Not compared: ${text(picked(k)!!, k)}, $yours. Its power mode isn't known. You can set it in Results."
            count == 0 -> null
            else -> k to (if (count == 1) "1 run isn't counted: its power mode isn't known. You can set it in Results."
                else "$count runs aren't counted: their power mode isn't known. You can set it in Results.")
        }
    }.toMap()
    fun scores(m: Mode) = Scores(speed(Kind.ONE, m), speed(Kind.ALL, m), speed(Kind.GPU, m), kept(Kind.CPU_HEAT, m), kept(Kind.GPU_HEAT, m))
    return Entry(name, By.YOU, maker, scores(Mode.NORMAL), scores(Mode.HIGH), lightText = lines(Mode.LIGHT), highText = lines(Mode.HIGH), unsure = unsure, oldCpu = all.any(::oldCpu))
}

/** Says which modes the list is about, and nothing that isn't true for the user's own phone. */
fun modeNote(you: Entry, kind: Kind, fastest: Boolean) = listOfNotNull(
    if (fastest) "Every phone in its fastest power mode. On a Samsung that is Standard, and a Pixel has only one mode."
    else if (!kind.has(you, false) && kind.hasAny(you)) "Tested phones in their normal power mode. Your phone has no result in that mode yet."
    else "All phones in their normal power mode. Other modes are on their own lines.",
    OLD_CPU_NOTE.takeIf { you.oldCpu && !Score.isGpu(kind.test) },
).joinToString("\n")

/** Is this score confirmed? Null: there is none in this mode. */
fun confirmed(e: Entry, kind: Kind, fastest: Boolean) = kind.speed(e, fastest)?.confirmed ?: kind.kept(e, fastest)?.confirmed

/** Confirmed scores first, best first. Then a phone without a full heat run, those not confirmed yet, and those that weren't tested in this mode. */
fun ranked(phones: List<Entry>, kind: Kind, fastest: Boolean) =
    phones.sortedWith(compareByDescending<Entry> { when (confirmed(it, kind, fastest)) { true -> 2; false -> 1; null -> 0 } }.thenByDescending { kind.speed(it, fastest)?.best ?: kind.kept(it, fastest)?.let { k -> k.keeps ?: -1 } ?: -2 })

/**
 * Is this one-core score held back by the phone? Then it isn't ranked. Only in the list of fastest modes: in their normal mode many
 * phones are capped. A phone from the community is, when its core stayed under 80%. For the user's own phone its result decides (heldByPhone).
 */
fun held(e: Entry, kind: Kind, fastest: Boolean) = heldPercent(e, kind, fastest) != null
fun heldPercent(e: Entry, kind: Kind, fastest: Boolean): Int? = if (kind != Kind.ONE || !fastest) null
    else kind.speed(e, true)?.let { s -> s.held ?: s.core?.takeIf { e.by == By.COMMUNITY && it < 80 } }

/** "8% faster than the Samsung S25 Ultra", for the all-cores score next to the one in Compare. Null: not faster. Under 2% two runs of one phone differ too. */
fun fasterThanMark(r: JSONObject): String? {
    val mark = Phones.TESTED.first { it.name == "Samsung ${Score.PHONE}" }
    val best = mark.normal.all!!.best
    val score = r.optInt("all_cores")
    if (oldCpu(r) || score < 1.02 * best) return null
    return "${Math.round(100.0 * (score - best) / best)}% faster than the ${mark.name}"
}

/** When the list of phones came, for people: today, 02:40. */
fun listTime(at: Long, now: Long): String {
    fun day(t: Long, back: Int = 0) = Calendar.getInstance().apply { timeInMillis = t; add(Calendar.DAY_OF_YEAR, -back) }.let { it[Calendar.YEAR] to it[Calendar.DAY_OF_YEAR] }
    val day = when (day(at)) { day(now) -> "today"; day(now, 1) -> "yesterday"; else -> SimpleDateFormat("d MMM", Locale.US).format(Date(at)) }
    return "$day, " + SimpleDateFormat("HH:mm", Locale.US).format(Date(at))
}

/** Which of two phones is clearly better: 0, 1 or null. Differences this small also happen between two runs of one phone. */
fun better(a: Entry, b: Entry, kind: Kind, fastest: Boolean): Int? {
    if (held(a, kind, fastest) || held(b, kind, fastest)) return null // not ranked
    if (kind.heat) {
        val x = kind.kept(a, fastest)?.keeps ?: return null
        val y = kind.kept(b, fastest)?.keeps ?: return null
        return if (kotlin.math.abs(x - y) < 2) null else if (x > y) 0 else 1
    }
    val x = kind.speed(a, fastest)?.best ?: return null
    val y = kind.speed(b, fastest)?.best ?: return null
    return if (maxOf(x, y) < 1.02 * minOf(x, y)) null else if (x > y) 0 else 1
}

private fun peakAndAfter(k: Kept, between: String) = "${n(k.peak)} peak$between${k.after?.let { "${n(it)} after" } ?: k.stopped}"

/** One line of choices. With large text the label goes above them, else they don't fit. [options]: what it shows and its full name. */
class Choice(activity: Activity, label: String, options: List<Pair<String, String>>, pick: (Int) -> Unit) {
    private val big = activity.resources.configuration.fontScale > 1.1f
    private val radius = activity.dp(22).toFloat()
    private val buttons = options.mapIndexed { i, (text, name) ->
        activity.words(15f, weight = 500, text = text).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, minOf(textSize, dp(20).toFloat()))
            gravity = Gravity.CENTER
            maxLines = 1
            minWidth = dp(64)
            if (!big) setPadding(dp(14), 0, dp(14), 0)
            contentDescription = name
            asButton { pick(i) }
        }
    }
    val view = LinearLayout(activity).apply {
        orientation = if (big) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(activity.words(15f, GREY, text = label), if (big) wide(bottom = dp(6)) else part())
        addView(LinearLayout(activity).apply {
            background = round(CARD, dp(24).toFloat())
            setPadding(dp(2), dp(2), dp(2), dp(2))
            for (b in buttons) addView(b, if (big) part(dp(44)) else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)))
        }, if (big) wide() else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** -1: none of them. */
    fun mark(chosen: Int) {
        for ((i, b) in buttons.withIndex()) {
            b.isSelected = i == chosen
            b.background = touch(if (i == chosen) round(TEXT, radius) else null, radius)
            b.setTextColor(if (i == chosen) BACKGROUND else TEXT)
        }
    }
}

private fun modeChoice(activity: Activity, pick: (Boolean) -> Unit) =
    Choice(activity, "Power mode", listOf("Fastest" to "Fastest power mode", "Normal" to "Normal power mode")) { pick(it == 0) }

/** This phone's own results next to the tested phones. */
@SuppressLint("SetTextI18n") // a test app, in English only
class ComparePage(private val activity: Activity, private val two: () -> Unit, private val phone: (Entry) -> Unit) {
    private val side = activity.dp(24)
    private val caption = activity.words(15f, GREY).apply { setLineSpacing(0f, 1.2f) }
    private val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val speeds = Kind.entries.filter { !it.heat }
    private val heats = Kind.entries.filter { it.heat }
    private val speedChoice = Choice(activity, "Speed", speeds.map { it.tab to it.title }) { pick(speeds[it]) }
    private val heatChoice = Choice(activity, "Heat, 20 min", heats.map { it.tab to it.title }) { pick(heats[it]) }
    private val modes = modeChoice(activity) { fastest = it; pick(kind) }
    private var you = Entry("", By.YOU, Brand.OTHER)
    private var kind = Kind.GPU_HEAT
    var fastest = true; private set // until the user changes it
    private var drawn: Any? = null

    val view = ScrollView(activity).apply {
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, dp(8), side, dp(24))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(activity.heading("Compare", 32f), part())
                addView(activity.words(15f, AMBER, 600, "Two phones").apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setPadding(dp(8), 0, dp(8), 0)
                    background = touch(null, dp(12).toFloat())
                    asButton(two)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = -dp(8) })
            }, wide())
            for (c in listOf(speedChoice, heatChoice, modes)) addView(c.view, wide(top = dp(10)))
            addView(caption, wide(top = dp(14)))
            addView(rows, wide())
        })
    }

    /** [run]: the one result this is about. Its mode is then the one that shows. */
    fun show(you: Entry, kind: Kind? = null, run: JSONObject? = null) {
        this.you = you
        if (kind != null && run != null) fastest = mode(run) == you.brand.fastest
        pick(kind ?: this.kind)
        if (kind != null) view.scrollTo(0, 0)
    }

    private fun pick(k: Kind) {
        kind = k
        speedChoice.mark(speeds.indexOf(k))
        heatChoice.mark(heats.indexOf(k))
        modes.mark(if (fastest) 0 else 1)
        drawn = Updater.refresh to Community.phones
        caption.text = if (k.heat) "How much speed is left after 20 minutes. The dark part of the bar is lost to heat."
            else "Best score with a cool phone${if (fastest) ", in its fastest power mode" else ""}. 1,000 points = ${mark(k)}."
        rows.removeAllViews()
        val end = barEnd((Phones.all + you).mapNotNull { k.speed(it, fastest)?.best ?: k.kept(it, fastest)?.peak }.maxOrNull() ?: 1000)
        rows.addView(row(you, end), wide(top = activity.dp(12)))
        fun group(title: String, about: String?, phones: List<Entry>, more: View? = null) {
            rows.addView(activity.heading(title, 21f), wide(top = activity.dp(30)))
            if (about != null) rows.addView(activity.words(15f, GREY, text = about).apply { setLineSpacing(0f, 1.2f) }, wide(top = activity.dp(4)))
            if (more != null) rows.addView(more, wide(top = activity.dp(8)))
            for (e in ranked(phones, k, fastest)) rows.addView(row(e, end), wide(top = activity.dp(14)))
        }
        val (held, others) = Phones.all.partition { held(it, k, fastest) }
        group(By.VST.title, null, others.filter { it.by == By.VST })
        group(By.COMMUNITY.title, "Sent by other people and checked by VST.", others.filter { it.by == By.COMMUNITY }, refresh())
        if (held.isNotEmpty()) group(HELD, "These phones gave VST Bench less than 80% of their top speed, even in their fastest mode. Their chips can do more, so they aren\u2019t ranked.", held)
        if (Community.phones.isNotEmpty()) rows.addView(activity.words(16f, weight = 600, text = "Do you have one of these phones? Send your result!"), wide(top = activity.dp(20)))
        rows.addView(activity.words(15f, GREY, text = modeNote(you, k, fastest)).apply { setLineSpacing(0f, 1.2f) }, wide(top = activity.dp(24)))
    }

    /** The updater has a new list, or couldn't get one. */
    fun changed() { if (drawn != null && drawn != Updater.refresh to Community.phones) pick(kind) }

    /** How old the list of phones is, and the button to get it again. */
    private fun refresh() = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        val time = Community.updated?.let { listTime(it, System.currentTimeMillis()) }
        val old = if (time == null) "" else " This is still the list from $time."
        addView(activity.words(14f, if (Updater.refresh == Updater.Refresh.NONE || Updater.refresh == Updater.Refresh.RUNNING) GREY else AMBER, text = when (Updater.refresh) {
            Updater.Refresh.NO_INTERNET -> "No internet.$old"
            Updater.Refresh.FAILED -> "Couldn\u2019t get the list.$old"
            else -> if (time == null) "No list yet" else "List updated $time"
        }), part().apply { marginEnd = dp(12) })
        addView(LinearLayout(activity).apply {
            val on = Updater.refresh != Updater.Refresh.RUNNING
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            background = touch(round(0, dp(22).toFloat(), dp(1), OUTLINE), dp(22).toFloat())
            addView(activity.icon(R.drawable.ic_refresh, if (on) AMBER else GREY), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            addView(activity.words(15f, if (on) AMBER else GREY, 600, if (on) "Refresh" else "Refreshing"))
            asButton { Updater.refreshPhones() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)))
    }

    private fun row(e: Entry, end: Int): View {
        val speed = kind.speed(e, fastest)
        val kept = kind.kept(e, fastest)
        val value = speed?.let { n(it.best) } ?: kept?.let { k -> k.keeps?.let { "$it%" } ?: "Stopped" } ?: "–"
        val held = heldPercent(e, kind, fastest)
        val about = when {
            held != null && e.by != By.YOU -> "$held% of its top speed. ${speed!!.note}"
            speed != null -> speed.note + (speed.core?.takeIf { kind == Kind.ONE && e.by == By.COMMUNITY }?.let { ". Core at $it% of its speed" } ?: "")
            kept != null -> peakAndAfter(kept, ", ") + (kept.note?.let { ". $it" } ?: "")
            e.by != By.YOU || kind.hasAny(e) -> NOT_TESTED
            else -> "No result yet. Run the ${if (Score.isGpu(kind.test)) "GPU" else "CPU"} ${if (kind.heat) "heat test for 20 minutes" else "test"} to see your phone here."
        } + (e.about?.let { ". $it" } ?: "")
        val name = fastestName(e.brand).takeIf { fastest && kind.has(e, true) }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val sure = confirmed(e, kind, fastest) != false && (held == null || e.by == By.YOU)
            if (e.by == By.YOU) addView(activity.words(14f, AMBER, 500, By.YOU.title))
            if (e.by == By.COMMUNITY) { background = touch(null); contentDescription = null; asButton { phone(e) } }
            addView(LinearLayout(activity).apply {
                gravity = Gravity.BOTTOM
                isBaselineAligned = false
                addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(activity.words(16f, weight = 600, text = e.name), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    if (e.by == By.COMMUNITY) addView(activity.icon(R.drawable.ic_next, AMBER), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(4) })
                }, part().apply { marginEnd = dp(8) })
                addView(activity.heading(value, 20f, 700).apply {
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 30f)
                    includeFontPadding = false
                    maxLines = 1
                    if (value == "–" || !sure) setTextColor(GREY)
                })
            })
            if (speed != null || kept != null) addView(CompareBar(activity).apply {
                if (speed != null) show(speed.best, speed.best, end, !sure) else show(kept!!.peak, kept.after, end, !sure)
            }, wide(dp(16), top = dp(6), bottom = dp(6)))
            addView(activity.words(14f, GREY, text = about).apply { setLineSpacing(0f, 1.1f) })
            if (held != null && e.by == By.YOU) addView(activity.words(14f, AMBER, 600, "$HELD: $held% of its top speed. Not ranked."))
            for (line in listOfNotNull(name) + kind.others(e, fastest)) addView(activity.words(14f, AMBER, text = line))
            e.unsure[kind]?.let { addView(activity.words(14f, GREY, text = it).apply { setLineSpacing(0f, 1.1f) }) }
        }
    }
}

/** The peak as a dark bar, and what is left of it on top. Grey when the run was cut off, or when the score isn't confirmed. */
class CompareBar(context: Context) : View(context) {
    private val paint = Paint()
    private var peak = 0
    private var rest: Int? = null
    private var end = 1
    private var grey = false

    fun show(peak: Int, rest: Int?, end: Int, grey: Boolean = false) { this.grey = grey; this.peak = peak; this.rest = rest; this.end = end; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        paint.shader = null
        paint.color = if (rest == null) OUTLINE else if (grey) CARD else 0xFF3A2028.toInt()
        canvas.drawRect(0f, 0f, w * peak / end, height.toFloat(), paint)
        paint.color = if (grey) 0xFF6B717C.toInt() else -1
        if (!grey) paint.shader = LinearGradient(0f, 0f, w, 0f, THERMAL, THERMAL_AT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w * (rest ?: 0) / end, height.toFloat(), paint)
    }
}

/** What 1,000 points are in the lists. */
private fun mark(k: Kind) = "Samsung " + if (Score.isGpu(k.test)) Score.GPU_REFERENCE else Score.PHONE + if (Score.MARK_IS_FINAL) "" else " (not final yet)"

private fun big(fastest: Boolean) = "The big numbers are all from ${if (fastest) "the fastest power mode of each phone" else "normal power mode"}."

/** Two phones side by side. [choose] asks which phone to show: the names, and what to do with the answer. */
@SuppressLint("SetTextI18n")
class VersusPage(private val activity: Activity, private val back: () -> Unit, private val choose: (List<String>, (Int) -> Unit) -> Unit) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var phones = listOf<Entry>()
    private var fastest = true
    private var oldCpu = false
    private var left = 0
    private var right = 1
    var open = false; private set
    val view = ScrollView(activity).apply {
        isFillViewport = true
        visibility = View.GONE
        setBackgroundColor(BACKGROUND)
        addView(body)
    }

    private fun dp(v: Int) = activity.dp(v)
    private fun label(e: Entry) = if (e.by == By.YOU) "${e.name} (your phone)" else e.name

    fun show(you: Entry, fastest: Boolean) {
        this.fastest = fastest
        oldCpu = you.oldCpu
        val known = Kind.entries.any { it.hasAny(you) }
        phones = (if (known) listOf(you) else listOf()) + Phones.all
        left = 0
        right = (1..phones.lastIndex).first { phones[it].name != phones[0].name }
        fill()
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
        open = true
    }

    fun hide() { open = false; view.visibility = View.GONE; body.removeAllViews() }

    private fun fill() {
        val a = phones[left]
        val b = phones[right]
        body.removeAllViews()
        body.setPadding(0, dp(8), 0, dp(24))
        body.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.iconButton(R.drawable.ic_back, "Back", back), LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.heading("Two phones", 22f))
                addView(activity.words(14f, GREY, text = "Tap a name to change it"))
            }, part().apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(activity.iconButton(R.drawable.ic_share, "Share as text") { share(a, b) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }, wide(side = dp(14)))
        body.addView(modeChoice(activity) { fastest = it; fill() }.apply { mark(if (fastest) 0 else 1) }.view, wide(side = dp(24), top = dp(12)))
        line(top = 20, first = null, cells = listOf(name(a) { change(true) }, name(b) { change(false) }), color = OUTLINE)
        for (k in Kind.entries) {
            val best = better(a, b, k, fastest)
            line(top = 14, first = k.title, cells = listOf(cell(a, k, best == 0), cell(b, k, best == 1)), color = LINE)
        }
        val about = listOf(a, b).mapNotNull { e -> e.about?.let { "${e.name}: ${it.replaceFirstChar(Char::lowercase)}." } }
        val notes = listOfNotNull("Yellow: clearly better.", big(fastest), OLD_CPU_NOTE.takeIf { oldCpu }) + about + "For a fair comparison: CPU test first, both phones cool, unplugged and on the same bare table."
        body.addView(activity.words(15f, GREY, text = notes.joinToString("\n")).apply { setLineSpacing(0f, 1.2f) }, wide(side = dp(24), top = dp(20)))
    }

    private fun line(top: Int, first: String?, cells: List<View>, color: Int) {
        body.addView(LinearLayout(activity).apply {
            isBaselineAligned = false
            if (first == null) gravity = Gravity.BOTTOM
            fun share(part: Float) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, part)
            addView(activity.words(15f, GREY, text = first ?: ""), share(24f))
            for (c in cells) addView(c, share(38f).apply { marginStart = dp(10) })
        }, wide(side = dp(24), top = dp(top), bottom = dp(top)))
        body.addView(View(activity).apply { setBackgroundColor(color) }, wide(dp(1), side = dp(24)))
    }

    private fun name(e: Entry, click: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = dp(48)
        gravity = Gravity.BOTTOM
        background = touch(null, dp(8).toFloat())
        addView(activity.words(14f, if (e.by == By.YOU) AMBER else GREY, 500, e.by.title))
        addView(activity.words(16f, weight = 600, text = e.name))
        if (fastest) addView(activity.words(14f, GREY, text = fastestName(e.brand)))
        contentDescription = "${label(e)}, change"
        asButton(click)
    }

    private fun cell(e: Entry, k: Kind, best: Boolean) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val speed = k.speed(e, fastest)
        val kept = k.kept(e, fastest)
        val value = speed?.let { n(it.best) } ?: kept?.let { h -> h.keeps?.let { "$it%" } ?: "Stopped" } ?: "–"
        addView(activity.heading(value, 20f, if (k.heat) 700 else 600).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, if (kept?.keeps != null) 32f else 22f)
            includeFontPadding = false
            maxLines = 1
            setTextColor(if (best) AMBER else if (value == "–") GREY else TEXT)
        })
        val about = speed?.note ?: kept?.let { h -> peakAndAfter(h, "\n") + (h.note?.let { "\n$it" } ?: "") } ?: if (e.by != By.YOU || k.hasAny(e)) NOT_TESTED else "No result yet"
        addView(activity.words(14f, GREY, text = about), wide(top = dp(4)))
        heldPercent(e, k, fastest)?.let { addView(activity.words(14f, AMBER, text = "$HELD: $it% of its top speed"), wide(top = dp(4))) }
        for (line in k.others(e, fastest)) addView(activity.words(14f, GREY, text = line), wide(top = dp(4)))
    }

    private fun change(first: Boolean) {
        val other = if (first) right else left
        val free = phones.indices.filter { it != other }
        choose(free.map { label(phones[it]) }) { i -> if (first) left = free[i] else right = free[i]; fill() }
    }

    private fun share(a: Entry, b: Entry) {
        fun main(e: Entry, k: Kind) = k.speed(e, fastest)?.let { n(it.best) }
            ?: k.kept(e, fastest)?.let { h -> (h.keeps?.let { "$it% (" } ?: "Stopped (") + peakAndAfter(h, ", ") + ")" } ?: "not tested in this mode"
        fun say(e: Entry, k: Kind) = main(e, k) + (if (confirmed(e, k, fastest) == false) " (not confirmed yet)" else "") + (heldPercent(e, k, fastest)?.let { " (held back by the phone: $it% of its top speed)" } ?: "") + k.others(e, fastest).joinToString("") { " ($it)" }
        val text = (listOf("VST Bench: ${label(a)} / ${label(b)}") + Kind.entries.map { "${it.title}: ${say(a, it)} / ${say(b, it)}" } +
            listOf(if (fastest) "Fastest power mode: " + listOf(a, b).joinToString(" / ") { fastestName(it.brand) } + "." else "Normal power mode, unless it says another one.") + listOf(a, b).mapNotNull { e -> e.about?.let { "${e.name}: $it." } } + "1,000 points = ${mark(Kind.ALL)}.").joinToString("\n")
        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }
}
