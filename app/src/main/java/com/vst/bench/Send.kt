package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

const val CASE = "case"
const val PLACE = "place"
const val SENT = "sent_at" // the time a result was sent through the helper
const val SENT_URL = "sent_url" // where it is on GitHub. Empty after sending from a test build

/** The two questions about a heat test: how an answer is saved, and what it says. */
val CASES = listOf("off" to "Off", "on" to "On")
val PLACES = listOf("table" to "On a table", "hand" to "In the hand", "holder" to "In a holder", "other" to "Somewhere else")

/** What a result says when it is sent, for both ways: through VST's helper, or with the user's own GitHub account. */
object Send {
    const val REPO = "https://github.com/VST007/vst-bench-phones"
    const val PROBLEM = "$REPO/issues/new?template=problem.yml"
    const val NAME_LENGTH = 40
    private const val LETTERS = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ" // none that look alike

    /** Why this result can't be sent, or null when it can. */
    fun problem(r: JSONObject): String? = when {
        r.optString("ended") != "complete" || summary(r).second == "–" -> "Only finished tests can be sent."
        oldCpu(r) -> "Results of the old CPU test can't be sent."
        Score.isHeat(r.optString("test")) && r.short() -> 
            "Only 20-minute heat tests can be sent. After ${long(r.planned())} the phone isn\u2019t fully hot yet, so it would look better than it is. " +
                "The 1-minute tests measure speed, not heat, so they can always be sent."
        Ready.missing(r) -> "This result is only for you. To send a heat test, take the case off, lay the phone flat on a table and unplug it, and tick both before the start."
        mode(r).let { it == null || it == Mode.UNSURE } -> "To send this result, set its power mode first."
        else -> null
    }

    /** A heat test also needs an answer about the case and the place. */
    fun asksPlace(r: JSONObject) = Score.isHeat(r.optString("test")) && (CASES.none { it.first == r.optString(CASE) } || PLACES.none { it.first == r.optString(PLACE) })

    /** 7K4M-92QX. Random, so it says nothing about the phone. */
    fun newNumber(random: java.util.Random = SecureRandom()) = List(8) { LETTERS[random.nextInt(LETTERS.length)] }.joinToString("").chunked(4).joinToString("-")

    private fun known(text: String?) = Info.known(text?.replace(Regex("\\s+"), " ")).replaceFirstChar { it.uppercase() }
    private fun n(v: Int) = "%,d".format(Locale.US, v)

    /** The average score of every minute of a heat test: 1084 1080 1012. Without the effect of the camera view in a GPU test. */
    private fun perMinute(r: JSONObject): String {
        val samples = r.optJSONArray("samples") ?: return "Not known"
        val last = r.planned() / 60 - 1
        return heatLine(r).withIndex().groupBy({ (i, _) -> ((samples.getJSONObject(i).optInt("t") - 1) / 60).coerceIn(0, last) }, { it.value })
            .toSortedMap().values.joinToString(" ") { "${it.average().roundToInt()}" }.ifEmpty { "Not known" }
    }

    /** Everything that is sent, in this order. [number]: the random number of this app. The last line is made from all the others. */
    fun rows(r: JSONObject, name: String, memoryGb: Double, number: String): List<Pair<String, String>> {
        val test = r.getString("test")
        val phone = r.optJSONObject("phone")
        val model = phone?.optString("model").orEmpty()
        val mode = mode(r)!!
        val heat = Score.isHeat(test)
        val end = r.optJSONObject("after_test")?.optDouble("battery_c")?.takeIf { it.isFinite() }
        fun answer(key: String, all: List<Pair<String, String>>) = all.firstOrNull { it.first == r.optString(key) }?.second ?: "Not known"
        val rows = listOfNotNull(
            "Phone" to name + if (model.isEmpty() || name.contains(model)) "" else " ($model)",
            "Android" to known(phone?.optString("android")),
            "System version" to known(phone?.optString("build")),
            "Security patch" to known(phone?.optString("patch")),
            "Chip" to known(phone?.optString("chip")?.replace("unknown", "", ignoreCase = true)),
            "Memory" to "%.1f GB".format(Locale.US, memoryGb),
            "Test" to testName(test) + if (heat) ", ${long(r.planned())}" else "",
        ) + when {
            heat -> listOf("Peak" to n(r.getInt("peak")), "After ${long(r.planned())}" to "${n(r.getInt("after"))}, keeps ${r.getInt("keeps")}%", "Score per minute" to perMinute(r))
            test == "cpu" -> listOf("One core" to n(r.getInt("one_core")), "All cores" to n(r.getInt("all_cores")))
            else -> listOf("Score" to n(r.getInt("gpu")), "Frames per second" to "%.1f".format(Locale.US, r.getDouble("fps")))
        } + coreSpeeds(r) + listOfNotNull(
            "Power mode" to mode.label + (nameOnPhone(brand(r), mode)?.let { " ($it)" } ?: ""),
            "Battery saver" to if (phone?.has("battery_saver") != true) "Not known" else if (phone.optBoolean("battery_saver")) "On" else "Off",
            batteryAtStart(r)?.let { "Battery at the start" to it },
            end?.let { "Battery at the end" to "%.1f °C".format(Locale.US, it) },
            heatWarning(r)?.let { "Heat warning from phone" to it },
            ("Case" to answer(CASE, CASES)).takeIf { heat },
            ("Place" to answer(PLACE, PLACES)).takeIf { heat },
            "App" to "VST Bench ${r.optString("app")}" + if (Score.isGpu(test)) "" else ", CPU test version ${r.optInt("jobs", 1)}",
            "App number" to number,
        )
        return rows + ("Check code" to code(rows))
    }

    fun text(rows: List<Pair<String, String>>) = rows.joinToString("\n") { (name, value) -> "$name: $value" }

    /** Changes when somebody changes a number. Stops simple cheating, not an expert. ci/check_sent.py and helper/worker.js work it out again. */
    fun code(rows: List<Pair<String, String>>): String =
        MessageDigest.getInstance("SHA-256").digest(("VST Bench\n" + text(rows)).toByteArray())
            .take(4).joinToString("") { "%02X".format(it) }.chunked(4).joinToString("-")

    private fun url(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** The form with everything filled in. "result" and "contact" are the ids of its fields, see result.yml in the public repo. */
    fun form(rows: List<Pair<String, String>>, contact: String): String {
        fun value(name: String) = rows.first { it.first == name }.second
        return "$REPO/issues/new?template=result.yml&title=${url("${value("Phone")}, ${value("Test")}")}&result=${url(text(rows))}" +
            if (contact.isEmpty()) "" else "&contact=${url(contact)}"
    }

    /** What goes to the helper. */
    fun body(rows: List<Pair<String, String>>, contact: String): String = JSONObject().put("result", text(rows)).put("contact", contact).toString()

    enum class End { SENT, NO_INTERNET, UNSURE, LIMIT, REFUSED }

    /** How it went, from the answer of the helper. [url]: where the result is now. */
    data class Outcome(val end: End, val url: String = "")

    fun outcome(status: Int, answer: String): Outcome {
        val a = runCatching { JSONObject(answer) }.getOrNull()
        return when {
            status == 200 && a?.optBoolean("ok") == true -> Outcome(End.SENT, a.optString("url").takeIf { it.startsWith("$REPO/issues/") } ?: "")
            status == 429 && a != null -> Outcome(End.LIMIT)
            status == 400 && a != null -> Outcome(End.REFUSED)
            else -> Outcome(End.UNSURE)
        }
    }

    fun post(address: String, body: String): Outcome = try {
        val bytes = body.toByteArray()
        val c = URL(address).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", "VST Bench Android")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val status = c.responseCode
            outcome(status, (if (status < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: "")
        } finally { c.disconnect() }
    } catch (e: UnknownHostException) { Outcome(End.NO_INTERNET) } catch (e: Exception) { Outcome(End.UNSURE) }
}

/**
 * Sends one result through VST's helper on Cloudflare, only after a tap. It goes on when Android builds the screen again, and a
 * result that was sent says so in its own line, so it can't be sent a second time. Called on the main thread.
 */
@SuppressLint("StaticFieldLeak") // the context of the whole app
object Sender {
    var sending: Long? = null; private set // the time of the result on its way
    /** What happened, until the screen has shown it. */
    var outcome: Pair<Long, Send.Outcome>? = null
    var changed: () -> Unit = {}
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(context: Context) = context.getSharedPreferences("send", 0)

    /** The random number of this installed app. Made when it is needed for the first time, and gone with the app. */
    fun number(context: Context): String = prefs(context).getString("number", null) ?: Send.newNumber().also { prefs(context).edit().putString("number", it).apply() }
    fun contact(context: Context): String = prefs(context).getString("contact", null) ?: ""
    fun keepContact(context: Context, name: String) = prefs(context).edit().putString("contact", name).apply()

    fun send(context: Context, address: String, time: Long, body: String) {
        if (sending != null || Runner.running) return
        val app = context.applicationContext
        sending = time
        outcome = null
        thread(name = "send") {
            val end = Send.post(address, body)
            fun done() {
                if (Runner.running) { main.postDelayed(::done, 1000); return } // the file with the results belongs to the test now
                if (end.end == Send.End.SENT) runCatching {
                    Runner.change(app, setOf(time), SENT_URL, end.url)
                    Runner.change(app, setOf(time), SENT, "${System.currentTimeMillis()}")
                }
                sending = null
                outcome = time to end
                changed()
            }
            main.post(::done)
        }
    }
}

/** Sent on 31 Dec, or null when it wasn't sent through the helper. */
fun sentOn(r: JSONObject): String? = r.optString(SENT).toLongOrNull()?.let { "Sent on " + SimpleDateFormat("d MMM", Locale.US).format(Date(it)) }

/** Before a result is sent: everything that is in it, and the two ways to send it. */
@SuppressLint("SetTextI18n") // a test app, in English only
class SendPage(
    private val activity: Activity, private val back: () -> Unit, private val send: (JSONObject, String) -> Unit, private val github: (String) -> Unit,
    private val place: (JSONObject) -> Unit,
) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, activity.dp(8), 0, activity.dp(24)) }
    var open = false; private set
    private var button: View? = null
    val view = ScrollView(activity).apply { visibility = View.GONE; setBackgroundColor(BACKGROUND); addView(body) }

    private fun dp(v: Int) = activity.dp(v)

    fun show(r: JSONObject, memoryGb: Double) {
        val rows = Send.rows(r, Phone.NAME, memoryGb, Sender.number(activity))
        body.removeAllViews()
        fun add(v: View, top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) = body.addView(v, wide(height, top = dp(top), side = dp(24)))
        fun grey(text: String) = activity.words(15f, GREY, text = text).apply { setLineSpacing(0f, 1.2f) }
        fun link(text: String, click: () -> Unit) = activity.words(16f, AMBER, 600, text).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = touch(null, dp(24).toFloat())
            asButton(click)
        }
        body.addView(activity.header("Send my result", back), wide(side = dp(14)))
        add(activity.heading("Before you send", 28f), top = 16)
        for ((title, about) in listOf(
            "It will be public" to "Everyone can see it on GitHub. You don\u2019t need an account.",
            "VST decides what gets into the app" to "Every result is checked. Not every phone is added.",
        )) { add(activity.words(16f, weight = 600, text = title), top = 16); add(grey(about), top = 2) }
        add(activity.heading("Everything that is sent", 21f), top = 32)
        for ((name, value) in rows) add(LinearLayout(activity).apply {
            addView(context.words(16f, GREY, text = name), part())
            addView(context.words(16f, weight = 600, text = value).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginStart = dp(16) })
        }, top = 8)
        if (Score.isHeat(r.getString("test"))) add(link("Change case and place") { place(r) }.apply { gravity = Gravity.CENTER_VERTICAL }, top = 6)
        add(grey("The app number is random. It only shows VST which results come from the same phone. The check code shows if a line was changed later."), top = 14)
        add(grey("No serial number and no location."), top = 10)

        add(activity.words(16f, weight = 600, text = "Your Telegram or YouTube name"), top = 24)
        add(grey("Optional, if VST may ask you something. This is public too."), top = 2)
        val field = EditText(activity).apply {
            setText(Sender.contact(context))
            hint = "Name"
            contentDescription = "Your Telegram or YouTube name, optional"
            setHintTextColor(GREY)
            setTextColor(TEXT)
            textSize = 17f
            typeface = activity.words(17f).typeface
            background = round(0xFF12141A.toInt(), dp(14).toFloat(), dp(3) / 2, 0xFF6B717C.toInt())
            setPadding(dp(16), 0, dp(16), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(Send.NAME_LENGTH))
        }
        add(field, top = 10, height = dp(56))
        fun name() = field.text.toString().trim().also { Sender.keepContact(activity, it) }
        add(activity.pill("Send", main = true) { send(r, Send.body(rows, name())) }.also { button = it }, top = 24, height = dp(60))
        add(grey("Goes through VST\u2019s helper on Cloudflare to GitHub. Nothing is sent before you tap.").apply { gravity = Gravity.CENTER }, top = 10)
        if (BuildConfig.DEBUG) add(activity.words(15f, AMBER, text = "This is a test build: the helper checks the result, but doesn\u2019t make it public.").apply { gravity = Gravity.CENTER }, top = 10)
        add(link("Send with my GitHub account") { github(Send.form(rows, name())) }, top = 14)
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
        open = true
    }

    /** The keyboard is there: keeps the name and the button Send above it. */
    fun aboveKeyboard() {
        val b = button ?: return
        view.post { if (open && b.parent === body) view.smoothScrollTo(0, b.bottom + dp(12) - (view.height - view.paddingTop - view.paddingBottom)) }
    }

    fun hide() { open = false; button = null; view.visibility = View.GONE; body.removeAllViews() }
}
