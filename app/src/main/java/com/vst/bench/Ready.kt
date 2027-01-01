package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** What is asked and checked before a test starts. No Android in this object, so it can be tested on a computer. */
object Ready {
    const val CASE_OFF = "ready_case_off"
    const val ON_TABLE = "ready_table"

    /** Saved with a heat test. Both answers stay, and a tick also answers the question that Send asks. */
    fun answers(caseOff: Boolean, table: Boolean): Map<String, Any> = mapOf<String, Any>(CASE_OFF to caseOff, ON_TABLE to table) +
        (if (caseOff) mapOf(CASE to "off") else mapOf()) + (if (table) mapOf(PLACE to "table") else mapOf())

    /** A heat test that started without both ticks, or while charging. It can't be sent. Results from before 0.9.11 have no ticks, and Send asks. */
    fun missing(r: JSONObject) = r.has(CASE_OFF) && (!r.optBoolean(CASE_OFF) || !r.optBoolean(ON_TABLE) || r.optJSONObject("before")?.optBoolean("charging") == true)

    /** The cores with the highest top speed. None: all the same, or hidden. */
    fun fastCores(tops: List<Int?>): IntArray = if (null in tops || tops.distinct().size < 2) intArrayOf() else tops.indices.filter { tops[it] == tops.maxOf { t -> t!! } }.toIntArray()

    private const val LOOKS = 4 // fewer may only be a hop

    /**
     * The speed from a check. Only of the fastest cores, when it was seen there often enough: 3.6 of 4.4 GHz on a middle core says
     * little about them. Else by the same rule as in a result. [ran]: see Native.check. [tops]: the top speed of every core. Null: hidden.
     */
    fun speed(ran: IntArray, tops: List<Int?>): CoreSpeed? {
        val all = ran.toList().chunked(3)
        val fast = fastCores(tops).let { f -> all.filter { it[0] in f && it[2] > 0 } }
        return speed(if (fast.sumOf { it[1] } >= LOOKS) fast else all, tops)
    }

    private fun speed(ran: List<List<Int>>, tops: List<Int?>): CoreSpeed? = coreSpeed(JSONObject()
        .put("phone", JSONObject().put("max_mhz", JSONArray(tops.map { it ?: 0 })))
        .put("one_core_ran", JSONArray().put(JSONObject().put("cores", JSONArray(ran.map { (core, seen, mhz) -> JSONObject().put("core", core).put("seen", seen).put("mhz", mhz) })))))

    /** One screen of the speed check. [texts]: the first one is bright. [starts]: the test starts by itself. [again]: Check again instead of the settings. */
    data class Check(val title: String, val percent: Int, val ghz: String, val steps: List<String>, val texts: List<String>, val note: String?, val starts: Boolean = false, val again: Boolean = false)

    /** Two checks can differ by this much (in %) without any reason. */
    private const val SAME = 3

    /**
     * What the speed check says, or null when the test can start right away. [before]: the first check, if it was held back.
     * [known]: steps for this maker from phones.json.
     */
    fun check(now: CoreSpeed, before: Int?, brand: Brand, saver: Boolean, known: List<String>? = null): Check? {
        val percent = percent(now)
        val ghz = "${ghz(now.real)} of ${ghz(now.most)} GHz"
        if (!now.held) return before?.let {
            Check("Full speed", percent, ghz, listOf(), listOf("It was $it% before. The test starts now and takes about 1 minute.", "Keep VST Bench open and leave the phone alone."), null, starts = true)
        }
        val off = "Battery saver is on. Turn it off."
        val one = when (brand) {
            Brand.OPPO -> "Turn on High performance mode in Battery"
            Brand.XIAOMI -> "Turn on Ultimate mode in Battery"
            Brand.SAMSUNG -> "Choose Standard instead of Light in Settings > Device care > Performance"
            else -> null
        }.takeIf { known == null }
        val faster = before != null && percent >= before + SAME
        val steps = when {
            known != null -> listOfNotNull(off.takeIf { saver }) + known
            one != null -> if (saver) listOf(off, "$one.") else listOf("$one, then come back. VST Bench checks again by itself.")
            brand == Brand.PIXEL -> if (saver) listOf("$off Then come back. VST Bench checks again by itself.") else listOf()
            else -> listOfNotNull(off.takeIf { saver }, "Turn on your phone\u2019s fastest power mode, often in Battery.", "Still held back? Add VST Bench to your phone\u2019s game app, if it has one.")
        }
        // A setting that helps for sure and didn't change anything yet is worth saying again.
        if (steps.isNotEmpty() && (before == null || !faster && (one != null || saver))) return Check(
            if (before == null) "Your phone is holding back VST Bench" else "Still held back", percent, ghz, steps,
            if (before != null && !saver) listOf("Is it on already? Then this may be all your phone gives a normal app.") else listOf(),
            when {
                one == null || saver -> "VST Bench checks again when you come back."
                brand == Brand.SAMSUNG -> "A test in Light mode is fine too. It shows what your other apps get, but isn\u2019t ranked."
                else -> "A test in Balanced is fine too. It shows what your other apps get, and counts for Normal mode."
            },
        )
        return Check(
            if (before == null) "Your phone is holding back VST Bench" else if (faster) "Faster, but still held back" else "Still held back", percent, ghz, listOf(),
            listOf(
                (if (before != null && before != percent) "It was $before% before. " else "") + "This may be all your phone gives a normal app.",
                "You can test now. The one-core score is then marked \u201C$HELD\u201D, and it isn\u2019t ranked. All cores and GPU count as always.",
            ), null, again = true,
        )
    }

    /** 26 °C, cool. A phone that is still [warm] inside isn't called cool, only because its battery is. */
    fun battery(celsius: Double, warm: Boolean) = "${celsius.roundToInt()} °C" + if (celsius >= WARM) ", warm" else if (cold(celsius)) ", cold" else if (warm) "" else ", cool"

    /** Outside at 16 °C the OPPO gave full speed in Balanced (1,242 for one core), and at 24 °C only 54% (743). 0: the phone doesn't say. */
    fun cold(celsius: Double) = celsius < 20 && celsius != 0.0
}

/** The plain frame of both pages: a name, Cancel, a big title, and buttons at the bottom. */
@SuppressLint("SetTextI18n") // a test app, in English only
abstract class ReadyPage(protected val activity: Activity, private val cancel: () -> Unit) {
    protected val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.dp(24), activity.dp(8), activity.dp(24), activity.dp(24)) }
    var open = false; private set
    val view = ScrollView(activity).apply { isFillViewport = true; visibility = View.GONE; setBackgroundColor(BACKGROUND); addView(body) }

    protected fun dp(v: Int) = activity.dp(v)
    protected fun add(v: View, top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = body.addView(v, wide(height, top = dp(top)))
    protected fun text(text: CharSequence, color: Int = TEXT, size: Float = 16f, weight: Int = 400) = activity.words(size, color, weight, text).apply { setLineSpacing(0f, 1.2f) }

    protected fun begin(name: String, title: String) {
        body.removeAllViews()
        add(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.heading(name, 21f), part())
            addView(activity.words(15f, AMBER, 600, "Cancel").apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(12), 0, dp(12), 0)
                background = touch(null, dp(12).toFloat())
                asButton(cancel)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = -dp(12) })
        })
        add(activity.heading(title, 30f).apply { letterSpacing = -0.01f }, top = 20)
    }

    protected fun room() = body.addView(View(activity).apply { minimumHeight = dp(28) }, LinearLayout.LayoutParams(0, 0, 1f))

    protected fun reveal() {
        if (!open) view.scrollTo(0, 0)
        open = true
        view.visibility = View.VISIBLE
    }

    open fun hide() { open = false; view.visibility = View.GONE; body.removeAllViews() }
}

/** Before the 1-minute CPU test, when the phone holds back the app: how much, and what helps. */
class SpeedPage(activity: Activity, cancel: () -> Unit, private val settings: Pair<String, () -> Unit>, private val test: () -> Unit, private val again: () -> Unit) : ReadyPage(activity, cancel) {
    /** What the page shows now. Null while it measures. */
    var shown: Ready.Check? = null; private set

    fun measuring() {
        shown = null
        begin("CPU test", "Checking the speed")
        add(text("This takes a second.", GREY), top = 12)
        reveal()
    }

    fun show(c: Ready.Check) {
        shown = c
        begin("CPU test", c.title)
        add(LinearLayout(activity).apply {
            gravity = Gravity.BOTTOM
            isBaselineAligned = false
            addView(activity.heading("${c.percent}%", 20f, 700).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 72f)
                letterSpacing = -0.03f
                includeFontPadding = false
            })
            addView(text("of its top speed\n${c.ghz}", GREY, 15f), part().apply { marginStart = dp(14); bottomMargin = dp(8) })
        }, top = 24)
        add(CompareBar(activity).apply { show(100, c.percent, 100) }, top = 16, height = dp(16))
        if (c.steps.isNotEmpty()) add(text("For the full score", weight = 600), top = 30)
        if (c.steps.size == 1) add(text(marked(c.steps[0])), top = 6)
        else c.steps.forEachIndexed { i, step ->
            add(LinearLayout(activity).apply {
                addView(activity.heading("${i + 1}", 16f).apply { setTextColor(AMBER) }, LinearLayout.LayoutParams(dp(26), LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(text(marked(step)), part())
            }, top = if (i == 0) 10 else 12)
        }
        c.texts.forEachIndexed { i, t -> add(text(t, if (i == 0) TEXT else GREY), top = if (i > 0) 10 else if (c.steps.isEmpty()) 30 else 14) }
        room()
        if (!c.starts) {
            if (c.again) {
                add(activity.pill("Start the test", main = true, click = test), height = dp(56))
                add(activity.pill("Check again", click = again), top = 12, height = dp(56))
            } else {
                add(activity.pill(settings.first, main = true, click = settings.second), height = dp(56))
                add(activity.pill("Test anyway", click = test), top = 12, height = dp(56))
            }
            c.note?.let { add(text(it, GREY, 14f).apply { gravity = Gravity.CENTER }, top = 14) }
        }
        reveal()
    }

    /** The name of the mode stands out. */
    private fun marked(step: String): CharSequence = SpannableString(step).apply {
        for (name in listOf("High performance mode", "Ultimate mode", "Standard")) step.indexOf(name).takeIf { it >= 0 }?.let { setSpan(ForegroundColorSpan(AMBER), it, it + name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    override fun hide() { super.hide(); shown = null }
}

/** Before every heat test: the case, the table, and what else would make it unfair. It can always start, but then it may be only for the user. */
@SuppressLint("SetTextI18n")
class HeatPage(activity: Activity, cancel: () -> Unit, private val start: (gpu: Boolean, answers: Map<String, Any>) -> Unit) : ReadyPage(activity, cancel) {
    var gpu = false; private set
    var caseOff = false; private set
    var table = false; private set
    private var minutes = 20
    private var shown: Any? = null

    fun show(gpu: Boolean, minutes: Int, caseOff: Boolean = false, table: Boolean = false) {
        this.gpu = gpu; this.minutes = minutes; this.caseOff = caseOff; this.table = table
        shown = null
        reveal()
    }

    /** Every second. Only draws when something changed. [doubts]: what else makes a result unfair, and why. */
    fun update(batteryC: Double, warm: Boolean, charging: Boolean, doubts: List<Pair<String, String>>) {
        val battery = Ready.battery(batteryC, warm)
        val now = listOf(gpu, minutes, caseOff, table, battery, charging, doubts)
        if (!open || now == shown) return
        shown = now
        fun redraw() = update(batteryC, warm, charging, doubts)
        begin("${if (gpu) "GPU" else "CPU"} heat test, $minutes min", "Ready for a fair heat test?")
        add(tick("The case is off", "A case keeps the heat in", caseOff) { caseOff = !caseOff; redraw() }, top = 24)
        add(tick("It lies flat on a table", "Not in your hand, on a bed or in the sun", table) { table = !table; redraw() }, top = 12)
        add(View(activity), height = dp(12))
        fun line(name: String, value: String, color: Int) {
            add(View(activity).apply { setBackgroundColor(LINE) }, top = 16, height = dp(1))
            add(LinearLayout(activity).apply {
                addView(text(name, GREY))
                addView(text(value, color, weight = 600).apply { gravity = Gravity.END }, part().apply { marginStart = dp(16) })
            }, top = 16)
        }
        line("Battery temperature", battery, if (batteryC >= WARM) AMBER else TEXT)
        if (charging) line("Charging now", "Unplug your phone", AMBER)
        for ((what, why) in doubts) add(activity.doubt(what, why), top = 20)
        room()
        add(activity.pill("Start", main = true) { start(gpu, Ready.answers(caseOff, table)) }, height = dp(56))
        add(text("You can start anyway. The result is then only for you, and can\u2019t go into the public list.", GREY, 14f).apply {
            gravity = Gravity.CENTER
            if (caseOff && table && !charging) visibility = View.INVISIBLE // keeps its room, so Start doesn't jump
        }, top = 14)
    }

    private fun tick(title: String, about: String, on: Boolean, click: () -> Unit) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(76)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = touch(round(if (on) CARD else 0, dp(16).toFloat(), dp(1), if (on) AMBER else OUTLINE), dp(16).toFloat())
        addView(activity.icon(R.drawable.ic_done, if (on) ON_AMBER else 0).apply {
            background = if (on) round(AMBER, dp(14).toFloat()) else round(0, dp(14).toFloat(), dp(2), GREY)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(16) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, weight = 600))
            addView(text(about, GREY, 14f))
        }, part())
        isClickable = true
        isFocusable = true
        setOnClickListener { click() }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = CheckBox::class.java.name
                info.isCheckable = true
                @Suppress("DEPRECATION") // the new one needs Android 16
                info.isChecked = on
            }
        }
    }

    override fun hide() { super.hide(); shown = null }
}

/** Something that makes a result unfair, and why. */
fun Activity.doubt(what: String, why: String) = LinearLayout(this).apply {
    addView(icon(R.drawable.ic_warning, AMBER), LinearLayout.LayoutParams(dp(24), dp(24)))
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(words(17f, weight = 600, text = what))
        addView(words(15f, GREY, text = why).apply { setLineSpacing(0f, 1.15f) })
    }, part().apply { marginStart = dp(14) })
}
