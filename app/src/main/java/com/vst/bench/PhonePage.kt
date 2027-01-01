package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Locale

private fun n(v: Int) = "%,d".format(Locale.US, v)

/** One power mode of an opened phone. [about]: who sent it, when that is the same for all its [rows]: a name, a value, and what is under it. */
class ModePart(val title: String, val about: String, val rows: List<Triple<String, String, String?>>, val warning: String?)

/** Everything that people sent for a phone, each power mode on its own. No Android in here, so it can be tested on a computer. */
fun modeParts(e: Entry): List<ModePart> = listOf(Mode.NORMAL, Mode.HIGH, Mode.LIGHT).filter { m -> Kind.entries.any { it.has(e, m) } }.map { m ->
    val found = Kind.entries.filter { it.has(e, m) }
    fun note(k: Kind) = k.speed(e, m)?.note ?: k.kept(e, m)!!.note!!
    val same = found.map(::note).distinct().singleOrNull()
    val rows = found.map { k ->
        val h = k.kept(e, m)
        val more = listOfNotNull(h?.let { "${n(it.peak)} peak, ${n(it.after!!)} after" }, note(k).takeIf { same == null }).joinToString(". ").ifEmpty { null }
        Triple(k.title, h?.let { "${it.keeps}%" } ?: n(k.speed(e, m)!!.best), more)
    }.toMutableList()
    val one = e.scores(m).one
    if (one?.core != null) rows.add(minOf(rows.size, found.count { !it.heat && it != Kind.GPU }), Triple("Core speed, one core", one.ghz?.let { "$it (${one.core}%)" } ?: "${one.core}%", null))
    ModePart(
        m.label + (nameOnPhone(e.brand, m)?.let { " ($it)" } ?: ""),
        listOfNotNull(same, "Not ranked".takeIf { m == Mode.LIGHT }).joinToString(". ") + if (m == Mode.LIGHT) "." else "",
        rows,
        "Much slower than Light mode explains. Something else held this phone back too, so it can probably do more.".takeIf { m == Mode.LIGHT && (one?.core ?: 100) < LIGHT_EXPLAINS }
            ?: "$HELD: less than 80% of its top speed, even in its fastest mode. The one-core score isn\u2019t ranked.".takeIf { m == e.brand.fastest && held(e, Kind.ONE, true) },
    )
}

/** Normal mode, GPU, CPU heat, GPU heat. Empty: all tested. */
fun notTested(e: Entry) = listOfNotNull(
    "Normal mode".takeIf { Kind.entries.none { it.has(e, Mode.NORMAL) } },
) + listOf(Kind.ONE to "CPU", Kind.GPU to "GPU", Kind.CPU_HEAT to "CPU heat", Kind.GPU_HEAT to "GPU heat").filter { (k, _) -> Mode.entries.none { k.has(e, it) } }.map { it.second }

/** A phone from the community, opened from Compare. */
@SuppressLint("SetTextI18n") // a test app, in English only
class PhonePage(private val activity: Activity, private val back: () -> Unit) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, activity.dp(8), 0, activity.dp(24)) }
    var open = false; private set
    val view = ScrollView(activity).apply { visibility = View.GONE; setBackgroundColor(BACKGROUND); addView(body) }

    fun show(e: Entry) {
        body.removeAllViews()
        fun dp(v: Int) = activity.dp(v)
        fun add(v: View, top: Int = 0) = body.addView(v, wide(top = dp(top), side = dp(24)))
        fun grey(text: String) = activity.words(15f, GREY, text = text).apply { setLineSpacing(0f, 1.2f) }
        body.addView(activity.header(e.name, back), wide(side = dp(14)))
        add(grey(By.COMMUNITY.title), top = 4)
        for (p in modeParts(e)) {
            add(activity.heading(p.title, 21f), top = 30)
            if (p.about.isNotEmpty()) add(grey(p.about), top = 4)
            for ((name, value, more) in p.rows) {
                add(LinearLayout(activity).apply {
                    addView(context.words(16f, GREY, text = name), part())
                    addView(context.words(16f, weight = 600, text = value).apply { gravity = Gravity.END }, part().apply { marginStart = dp(16) })
                }, top = 10)
                if (more != null) add(activity.words(14f, GREY, text = more).apply { gravity = Gravity.END }, top = 2)
            }
            p.warning?.let { add(activity.words(15f, AMBER, text = it).apply { setLineSpacing(0f, 1.2f) }, top = 12) }
        }
        val missing = notTested(e)
        if (missing.isNotEmpty()) {
            add(activity.heading("Not tested yet", 21f), top = 30)
            add(grey(missing.joinToString(", ")), top = 4)
        }
        add(activity.words(16f, weight = 600, text = "Do you have this phone? Send your result!"), top = 24)
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
        open = true
    }

    fun hide() { open = false; view.visibility = View.GONE; body.removeAllViews() }
}
