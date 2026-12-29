package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/** Sending one result to VST through a public GitHub form. The app only opens the form, filled in. The user submits it. */
object Send {
    const val REPO = "https://github.com/VST007/vst-bench-phones"
    const val PROBLEM = "$REPO/issues/new?template=problem.yml"

    /** Why this result can't be sent, or null when it can. */
    fun problem(r: JSONObject): String? = when {
        r.optString("ended") != "complete" || summary(r).second == "–" -> "Only finished tests can be sent."
        oldCpu(r) -> "Results of the old CPU test can't be sent."
        Score.isHeat(r.optString("test")) && r.short() -> 
            "Only 20-minute heat tests can be sent. After ${long(r.planned())} the phone isn\u2019t fully hot yet, so it would look better than it is. " +
                "The 1-minute tests measure speed, not heat, so they can always be sent."
        mode(r).let { it == null || it == Mode.UNSURE } -> "To send this result, set its power mode first."
        else -> null
    }

    private fun known(text: String?) = Info.known(text).replaceFirstChar { it.uppercase() }
    private fun n(v: Int) = "%,d".format(Locale.US, v)

    /** Everything that is sent, in this order. Nothing in it identifies the phone. The last line is made from all the others. */
    fun rows(r: JSONObject, name: String, memoryGb: Double): List<Pair<String, String>> {
        val test = r.getString("test")
        val phone = r.optJSONObject("phone")
        val model = phone?.optString("model").orEmpty()
        val mode = mode(r)!!
        val heat = Score.isHeat(test)
        val rows = listOfNotNull(
            "Phone" to name + if (model.isEmpty() || name.contains(model)) "" else " ($model)",
            "Android" to known(phone?.optString("android")),
            "Chip" to known(phone?.optString("chip")?.replace("unknown", "", ignoreCase = true)),
            "Memory" to "%.1f GB".format(Locale.US, memoryGb),
            "Test" to testName(test) + if (heat) ", ${long(r.planned())}" else "",
        ) + when {
            heat -> listOf("Peak" to n(r.getInt("peak")), "After ${long(r.planned())}" to "${n(r.getInt("after"))}, keeps ${r.getInt("keeps")}%")
            test == "cpu" -> listOf("One core" to n(r.getInt("one_core")), "All cores" to n(r.getInt("all_cores")))
            else -> listOf("Score" to n(r.getInt("gpu")), "Frames per second" to "%.1f".format(Locale.US, r.getDouble("fps")))
        } + coreSpeeds(r) + listOfNotNull(
            "Power mode" to mode.label + (nameOnPhone(brand(r), mode)?.let { " ($it)" } ?: ""),
            batteryAtStart(r)?.let { "Battery at the start" to it },
            heatWarning(r)?.let { "Heat warning from phone" to it },
            "App" to "VST Bench ${r.optString("app")}" + if (Score.isGpu(test)) "" else ", CPU test version ${r.optInt("jobs", 1)}",
        )
        return rows + ("Check code" to code(rows))
    }

    fun text(rows: List<Pair<String, String>>) = rows.joinToString("\n") { (name, value) -> "$name: $value" }

    /** Changes when somebody changes a number in the form. Stops simple cheating, not an expert. ci/check_sent.py works it out again. */
    fun code(rows: List<Pair<String, String>>): String =
        MessageDigest.getInstance("SHA-256").digest(("VST Bench\n" + text(rows)).toByteArray())
            .take(4).joinToString("") { "%02X".format(it) }.chunked(4).joinToString("-")

    private fun url(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** The form with everything filled in. "result" is the id of its field, see result.yml in the public repo. */
    fun form(rows: List<Pair<String, String>>): String {
        fun value(name: String) = rows.first { it.first == name }.second
        return "$REPO/issues/new?template=result.yml&title=${url("${value("Phone")}, ${value("Test")}")}&result=${url(text(rows))}"
    }
}

/** Before a result is sent: what it takes, everything that is in it, and the button that opens the form. */
@SuppressLint("SetTextI18n") // a test app, in English only
class SendPage(private val activity: Activity, private val back: () -> Unit, private val go: (String) -> Unit, private val picture: (JSONObject) -> Unit) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, activity.dp(8), 0, activity.dp(24)) }
    var open = false; private set
    val view = ScrollView(activity).apply { visibility = View.GONE; setBackgroundColor(BACKGROUND); addView(body) }

    private fun dp(v: Int) = activity.dp(v)

    fun show(r: JSONObject, memoryGb: Double) {
        val rows = Send.rows(r, Phone.NAME, memoryGb)
        body.removeAllViews()
        fun add(v: View, top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = body.addView(v, wide(height, top = dp(top), side = dp(24)))
        fun grey(text: String) = activity.words(15f, GREY, text = text).apply { setLineSpacing(0f, 1.2f) }
        body.addView(activity.header("Send my result", back), wide(side = dp(14)))
        add(activity.heading("Before you send", 28f), top = 16)
        for ((title, about) in listOf(
            "You need a free GitHub account" to "The form opens in your browser.",
            "It will be public" to "Everyone can see your result and your GitHub name.",
            "VST decides what gets into the app" to "Every result is checked. Not every phone is added.",
        )) { add(activity.words(16f, weight = 600, text = title), top = 16); add(grey(about), top = 2) }
        add(activity.heading("Everything that is sent", 21f), top = 32)
        for ((name, value) in rows) add(LinearLayout(activity).apply {
            addView(context.words(16f, GREY, text = name), part())
            addView(context.words(16f, weight = 600, text = value).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginStart = dp(16) })
        }, top = 8)
        add(grey("The check code shows VST if a number was changed later."), top = 14)
        add(grey("No serial number, no location and nothing else that identifies your phone."), top = 10)
        add(activity.pill("Open the GitHub form", main = true) { go(Send.form(rows)) }, top = 28, height = dp(60))
        add(grey("Nothing is public until you submit the form.").apply { gravity = Gravity.CENTER }, top = 10)
        body.addView(View(activity).apply { setBackgroundColor(LINE) }, wide(dp(1), top = dp(28), side = dp(24)))
        add(activity.words(16f, weight = 600, text = "No GitHub account?"), top = 24)
        add(grey("Share a picture instead. It doesn't count for the app."), top = 2)
        add(activity.pill("Share a picture") { picture(r) }, top = 16, height = dp(56))
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
        open = true
    }

    fun hide() { open = false; view.visibility = View.GONE; body.removeAllViews() }
}
