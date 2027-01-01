package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

const val YOUTUBE = "https://www.youtube.com/@velianspeakstech"
const val TELEGRAM = "https://t.me/VSTchat"

/** The versions that have notes in the app, newest first: 0.10.0 comes before 0.9.8. */
fun versions(files: List<String>): List<String> = files.filter { Regex("""\d+(\.\d+)*\.md""").matches(it) }.map { it.removeSuffix(".md") }
    .sortedWith { a, b ->
        val x = a.split(".").map(String::toInt)
        val y = b.split(".").map(String::toInt)
        (0 until maxOf(x.size, y.size)).map { (y.getOrNull(it) ?: 0).compareTo(x.getOrNull(it) ?: 0) }.firstOrNull { it != 0 } ?: 0
    }

/** What the app is, how it works, updates and links. [updates] is the part with the button to look for a newer version. */
@SuppressLint("SetTextI18n") // a test app, in English only
class AboutPage(private val activity: Activity, back: () -> Unit, updates: View, private val web: (String) -> Unit) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, activity.dp(8), 0, activity.dp(24)) }
    var open = false; private set
    val view = ScrollView(activity).apply { visibility = View.GONE; setBackgroundColor(BACKGROUND); addView(body) }

    private fun dp(v: Int) = activity.dp(v)
    private fun add(v: View, top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = body.addView(v, wide(height, top = dp(top), side = dp(24)))
    private fun grey(text: CharSequence) = activity.words(15f, GREY, text = text).apply { setLineSpacing(0f, 1.2f) }
    private fun title(text: String) = add(activity.heading(text, 24f), top = 36)
    private fun line() = add(View(activity).apply { setBackgroundColor(LINE) }, height = dp(1))
    private fun point(title: String, about: String, top: Int = 14) { add(activity.words(16f, weight = 600, text = title), top = top); add(grey(about), top = 2) }
    private fun asset(name: String) = runCatching { activity.assets.open(name).use { it.readBytes().decodeToString() } }.getOrDefault("")

    init {
        body.addView(activity.header("About", back), wide(side = dp(14)))
        add(activity.heading("VST Bench", 20f, 700).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 46f)
            letterSpacing = -0.03f
            includeFontPadding = false
        }, top = 12)
        add(grey("Version ${BuildConfig.VERSION_NAME}, by VelianSpeaksTech"), top = 8)
        add(updates, top = 20)

        val now = BuildConfig.VERSION_NAME.substringBefore('-')
        title("What's new in $now")
        for ((name, about) in Releases.highlights(asset("$now.md"))) point(name, about)
        val earlier = versions(activity.assets.list("")!!.toList()).filter { it != now }
        if (earlier.isNotEmpty()) fold("Earlier versions", top = 16) {
            for (v in earlier) {
                it.addView(activity.heading(v, 18f), wide(top = dp(12)))
                for ((name, about) in Releases.highlights(asset("$v.md"))) {
                    it.addView(activity.words(16f, weight = 600, text = name), wide(top = dp(10)))
                    it.addView(grey(about), wide(top = dp(2)))
                }
            }
        }

        title("How it works")
        point("Fast is one thing, staying fast is another", "The short tests show the top speed. The heat tests run for 20 minutes and show how much the phone throttles.")
        point("1,000 points = Samsung ${Score.PHONE}", "2,000 points would be twice as fast. Every phone does exactly the same work.")
        point("Power modes stay apart", "Fastest shows what the phone can do in its highest mode. Normal shows everyday speed. VST Bench shows how fast your phone can be, and how fast it lets you be.")
        point(HELD, "Even in its fastest mode, the phone gave VST Bench less than 80% of its top speed. The chip can do more, so this one-core score isn\u2019t ranked.")
        point("The GPU test is classic 3D", "Our own scene with lights, shadows and light beams, drawn at the same size on every phone. It doesn't use ray tracing.")

        title("Send your result")
        add(grey("Open a result and tap \u201CSend my result\u201D. You see every line first. You don\u2019t need an account."), top = 12)
        for ((i, text) in listOf(
            "It goes through a small helper that VST runs on Cloudflare to GitHub, and is public there.",
            "VST checks the result and decides what gets into the app. Not every phone is added.",
            "One result can show up in Compare under \u201C${By.COMMUNITY.title}\u201D, as \u201Cnot confirmed yet\u201D. A similar result from a second person confirms it.",
        ).withIndex()) add(LinearLayout(activity).apply {
            addView(activity.heading("${i + 1}", 18f, 700).apply { setTextColor(AMBER) }, LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(activity.words(15f, text = text).apply { setLineSpacing(0f, 1.2f) }, part())
        }, top = 14)
        add(grey("You can also send it with your own GitHub account. Pictures don\u2019t count for the app."), top = 14)

        title("Privacy")
        add(grey("No ads, no accounts, no tracking. Your results stay on your phone until you tap Send or share them. Otherwise the app only goes online for updates and the list of phones."), top = 12)

        body.addView(View(activity), wide(dp(28)))
        line()
        for ((name, address) in listOf("VelianSpeaksTech on YouTube" to YOUTUBE, "VST chat on Telegram" to TELEGRAM, "Report a problem on GitHub" to Send.PROBLEM, "Source code on GitHub" to Releases.REPO)) {
            add(row(name) { web(address) })
            line()
        }
        fold("Licences", top = 0, first = false) {
            it.addView(grey("VST Bench: GNU General Public License 3.0, at the end of this list.\nKotlin and AndroidX: Apache License 2.0.\nFonts: Inter and Space Grotesk, under the licences below."), wide(top = dp(4)))
            for (font in listOf("Inter", "SpaceGrotesk")) it.addView(activity.words(12f, GREY, text = asset("licenses/$font-OFL.txt")), wide(top = dp(16)))
            it.addView(activity.words(12f, GREY, text = asset("licenses/GPL-3.0.txt")), wide(top = dp(16)))
        }
    }

    private fun row(name: String, click: () -> Unit) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        background = touch(null)
        addView(activity.words(16f, text = name), part())
        addView(activity.icon(R.drawable.ic_next, AMBER), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
        asButton(click)
    }

    /** A line that opens more text under it, and closes it again. The text is made when it is opened for the first time. */
    private fun fold(name: String, top: Int, first: Boolean = true, fill: (LinearLayout) -> Unit) {
        val inside = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, 0, 0, dp(16)) }
        lateinit var button: LinearLayout
        button = row(name) {
            if (inside.childCount == 0) fill(inside)
            val open = inside.visibility != View.VISIBLE
            inside.visibility = if (open) View.VISIBLE else View.GONE
            button.getChildAt(1).rotation = if (open) 90f else 0f
            button.stateDescription = if (open) "open" else "closed"
        }
        if (first) { body.addView(View(activity), wide(dp(top))); line() }
        add(button)
        add(inside)
        line()
    }

    fun show() { if (!open) view.scrollTo(0, 0); open = true; view.visibility = View.VISIBLE }
    fun hide() { open = false; view.visibility = View.GONE }
}
