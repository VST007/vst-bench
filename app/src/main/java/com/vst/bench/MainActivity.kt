package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.util.Locale

@SuppressLint("SetTextI18n") // a test app, in English only
class MainActivity : Activity() {
    private enum class Tab(val label: String, val icon: Int) {
        TESTS("Tests", R.drawable.ic_tests), RESULTS("Results", R.drawable.ic_results),
        COMPARE("Compare", R.drawable.ic_compare), INFO("Phone info", R.drawable.ic_phone)
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var phone: Phone
    private lateinit var info: InfoPage
    private lateinit var run: RunPage
    private lateinit var shell: LinearLayout
    private lateinit var sheet: FrameLayout
    private lateinit var pages: Map<Tab, View>
    private lateinit var tabs: Map<Tab, LinearLayout>
    private var tab = Tab.TESTS

    // Home
    private lateinit var question: TextView
    private lateinit var kept: LinearLayout
    private lateinit var keeps: TextView
    private lateinit var keepsMore: TextView
    private lateinit var bars: BarsView
    private lateinit var lengths: List<Pair<Int, TextView>>
    private lateinit var heatTimes: List<TextView>
    private lateinit var heatAbout: TextView
    private var heatMinutes = Runner.HEAT_SECONDS / 60 // always starts at 20, so nobody makes a short run by accident

    // Updates
    private lateinit var newer: TextView // the line at the top of the home screen
    private lateinit var look: TextView // the button "Check for updates"
    private var updateSheet: TextView? = null // the text in the open panel about an update
    private var updateStep: Updater.State? = null

    // Results
    private lateinit var list: ResultList
    private lateinit var notice: TextView // instead of a list, or when saving failed
    private lateinit var share: View
    private lateinit var clear: View
    private lateinit var detail: ResultPage
    private var saved = listOf<JSONObject>()

    // Own runs side by side
    private lateinit var several: View // the button on Results
    private lateinit var unmarked: TextView // sets the power mode of every result that has none
    private lateinit var select: SelectPage
    private lateinit var runs: RunsPage

    // Pages that cover the tabs or a result
    private lateinit var about: AboutPage
    private lateinit var send: SendPage
    private lateinit var community: PhonePage // one phone of other people
    private val covers get() = listOf(shell, detail.view, versus.view, select.view, runs.view, about.view, send.view, community.view, speed.view, heat.view)

    // Before a test
    private lateinit var speed: SpeedPage // the speed check before the 1-minute CPU test
    private lateinit var heat: HeatPage
    private var speedTurn = 0 // a check from an earlier turn is no longer wanted
    private var speedBefore: Int? = null // the first check that was held back, in %
    private var unfocused = false // something like the quick settings covered the speed check

    // Compare
    private lateinit var compare: ComparePage
    private lateinit var versus: VersusPage
    private var compared: JSONObject? = null // the result that "Compare with other phones" was tapped on
    private var shownAtHome: JSONObject? = null
    private var count = 0

    private val thisBrand = brandOf(Build.MANUFACTURER, Build.MODEL)
    private var wasRunning: Boolean? = null
    private var watched = false // a test ran on this screen, so its result opens when it ends
    private var headroom: Double? = null // the last one Android gave: it skips some when asked too often
    private val back = OnBackInvokedCallback { 
        val from = compared
        when {
            sheet.visibility == View.VISIBLE -> closeSheet()
            speed.open -> closeSpeed()
            heat.open -> closeHeat()
            about.open -> closeAbout()
            send.open -> closeSend()
            versus.open -> closeVersus()
            community.open -> closeCommunity()
            runs.open -> closeRuns()
            select.open -> closeSelect()
            detail.open -> closeResult()
            tab == Tab.COMPARE && from != null -> { compared = null; open(Tab.RESULTS); openResult(from) }
            else -> open(Tab.TESTS)
        }
    }
    private var backOn = false
    private companion object { const val ALLOW = 1; const val CHARGING = "The phone is charging"; const val STILL_WARM = "The phone is still warm"; var pretended = 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        phone = Phone(this)
        val size = Runner.results(this).length()
        Runner.recover(this)
        if (Runner.results(this).length() > size) watched = true // the phone cut a test off: show what is left of it

        window.isNavigationBarContrastEnforced = false
        info = InfoPage(this, ::askToShareInfo)
        run = RunPage(this)
        detail = ResultPage(this, back = { closeResult() }, share = ::askHowToShare, askMode = ::askMode, settings = ::openSettings, delete = ::askToDelete,
            compare = { r -> compared = r; closeResult(); open(Tab.COMPARE, Kind.of(r.getString("test"))) }, send = ::openSend, picture = ::sharePicture,
            again = { closeResult(); open(Tab.TESTS); testCpu() }, why = ::explainHeld, all = { saved }, web = ::openWeb)
        compare = ComparePage(this, { versus.show(own(Phone.NAME, saved, compared, thisBrand), compare.fastest); showShell(); catchBack() }) { community.show(it); showShell(); catchBack() }
        community = PhonePage(this) { closeCommunity() }
        versus = VersusPage(this, back = { closeVersus() }, choose = ::choosePhone)
        select = SelectPage(this, back = { closeSelect() }) { times -> runs.show(saved, times); showShell(); catchBack() }
        runs = RunsPage(this, back = { closeRuns() }, rename = ::askName)
        send = SendPage(this, back = { closeSend() }, send = ::sendNow, github = ::openWeb, place = ::askPlace)
        about = AboutPage(this, back = { closeAbout() }, updates = updates(), web = ::openWeb)
        speed = SpeedPage(this, { closeSpeed() }, settingsLabel(thisBrand) to ::openSettings, test = { startCpu() }, again = { checkSpeed(0) })
        heat = HeatPage(this, { closeHeat() }, ::startHeat)
        Community.open(this)
        val home = home()
        pages = mapOf(Tab.TESTS to home, Tab.RESULTS to results(), Tab.COMPARE to compare.view, Tab.INFO to info.view)
        val bar = bar()
        shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(FrameLayout(context).apply { pages.values.forEach { addView(it) } }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(View(context).apply { setBackgroundColor(CARD) }, wide(dp(1)))
            addView(bar)
        }
        sheet = FrameLayout(this).apply { setBackgroundColor(0xC2060709.toInt()); visibility = View.GONE; setOnClickListener { closeSheet() } }
        val root = FrameLayout(this).apply { addView(shell); addView(detail.view); addView(versus.view); addView(select.view); addView(runs.view); addView(about.view); addView(send.view); addView(community.view); addView(speed.view); addView(heat.view); addView(run.view); addView(sheet) }
        root.setOnApplyWindowInsetsListener { _, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            shell.setPadding(b.left, b.top, b.right, 0)
            bar.setPadding(dp(8), 0, dp(8), b.bottom)
            detail.insets(b.left, b.top, b.right, b.bottom)
            run.view.setPadding(b.left, b.top, b.right, b.bottom)
            for (v in listOf(versus.view, select.view, runs.view, about.view, community.view, speed.view, heat.view)) v.setPadding(b.left, b.top, b.right, b.bottom)
            val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
            send.view.setPadding(b.left, b.top, b.right, maxOf(b.bottom, keyboard))
            if (keyboard > b.bottom && send.open && sheet.visibility != View.VISIBLE) send.aboveKeyboard()
            sheet.setPadding(b.left, b.top, b.right, insets.getInsets(WindowInsets.Type.ime()).bottom) // the keyboard, for the name of a run
            if (sheet.tag != b.bottom) {
                sheet.tag = b.bottom
                if (updateSheet != null) { updateStep = null; openUpdate() } // it opened before the size of the navigation bar was known
            }
            insets
        }
        // The same dark screen on every phone. The phone's own colors (a bright yellow on the Pixel) would add heat.
        root.setBackgroundColor(BACKGROUND)
        setContentView(root)
        open(tab)
        Updater.open(this)
        Updater.changed = ::showUpdates
        Sender.changed = ::showSent
        showUpdates()
        // Android can build the screen again at any time, for example after a change of the language.
        if (savedInstanceState?.getBoolean("about") == true) openAbout()
        if (savedInstanceState?.getBoolean("update") == true) openUpdate()
        savedInstanceState?.getBooleanArray("heat")?.let { (gpu, caseOff, table) -> heatMinutes = savedInstanceState.getInt("minutes", heatMinutes); length(heatMinutes); openHeat(gpu, caseOff, table) }
        if (savedInstanceState?.getBoolean("speed") == true) { // onStart checks again
            speedBefore = savedInstanceState.getInt("speed_before").takeIf { it > 0 }
            speed.measuring()
            showShell()
        }
        if (Sender.outcome != null) main.post(::showSent)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("update", updateSheet != null)
        out.putBoolean("about", about.open)
        out.putBoolean("speed", speed.open)
        out.putInt("speed_before", speedBefore ?: 0)
        if (heat.open) { out.putBooleanArray("heat", booleanArrayOf(heat.gpu, heat.caseOff, heat.table)); out.putInt("minutes", heatMinutes) }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) { Updater.changed = {}; Sender.changed = {} }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); Updater.phonesUrl = intent.getStringExtra("phones_url") }

    override fun onStart() {
        super.onStart()
        wasRunning = null
        tick.run()
        if (tab == Tab.INFO) info.show()
        Updater.phonesUrl = intent.getStringExtra("phones_url")
        Updater.checkOnceADay()
        if (speed.open) checkSpeed(800) // back from the settings. The phone first finishes its own animation
    }

    /** The quick settings can change the power mode too, without leaving the app. */
    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (!focus) unfocused = true
        else if (unfocused) { unfocused = false; if (speed.shown?.starts == false) checkSpeed(800) }
    }

    override fun onStop() {
        super.onStop()
        main.removeCallbacks(tick)
        info.hide()
        if (speed.open) { speedTurn++; Native.cancel(true) }
        // Android slows down apps in the background, so the rest of the run would be wrong.
        Runner.stop("stopped because the app left the screen")
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            if (Sender.outcome != null && sheet.visibility != View.VISIBLE) showSent() // it came while a test ran
            main.postDelayed(this, 1000)
        }
    }

    // ---- The screens ----

    private fun page(vararg views: Pair<View, LinearLayout.LayoutParams>) = ScrollView(this).apply {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
            for ((view, place) in views) addView(view, place)
        })
    }

    private fun testCpu() = begin(::beginCpu)

    private fun home(): View {
        question = heading("How much speed does your phone keep when it gets hot?", 38f).apply { letterSpacing = -0.013f }
        keeps = heading("", 20f, 700).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 84f)
            letterSpacing = -0.036f
            includeFontPadding = false
        }
        keepsMore = words(15f, 0xFFC9CBD0.toInt()).apply { setLineSpacing(0f, 1.15f) }
        kept = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            isBaselineAligned = false
            background = touch(null)
            addView(keeps)
            addView(keepsMore, part().apply { marginStart = dp(16); bottomMargin = dp(10) })
            asButton { shownAtHome?.let(::openResult) }
        }
        bars = BarsView(this)
        newer = words(15f, AMBER, 600).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            background = touch(null)
            visibility = View.GONE
            asButton { openUpdate() }
        }
        heatAbout = words(15f, GREY).apply { setLineSpacing(0f, 1.2f) }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(280)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(heading("VST Bench", 22f), part())
                addView(words(15f, AMBER, 600, "About").apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    minWidth = dp(48)
                    setPadding(dp(12), 0, dp(12), 0)
                    background = touch(null, dp(12).toFloat())
                    asButton { openAbout() }
                })
            }, wide().apply { marginStart = dp(24); marginEnd = dp(12) })
            addView(newer, wide(side = dp(24)))
            addView(question, wide(side = dp(24), top = dp(16)))
            addView(kept, wide(side = dp(24), top = dp(8)))
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(bars, wide(dp(150), top = dp(12)))
        }
        val (cpu, _) = row("CPU test", "1 minute") { testCpu() }
        val (gpu, _) = row("GPU test", "1 minute") {
            begin { Runner.gpu(this, false, intent.getIntExtra("gpu_seconds", Runner.GPU_SECONDS), intent.getIntExtra("sample_ms", Runner.SAMPLE_MS), intent.getIntExtra("gpu_width", Runner.GPU_WIDTH)) }
        }
        val (cpuHeat, cpuTime) = row("CPU heat test", "") {
            openHeat(gpu = false)
        }
        val (gpuHeat, gpuTime) = row("GPU heat test", "") {
            openHeat(gpu = true)
        }
        heatTimes = listOf(cpuTime, gpuTime)
        lengths = Runner.HEAT_MINUTES.sortedDescending().map { m ->
            m to words(15f, text = if (m == Runner.HEAT_SECONDS / 60) "$m min" else "$m").apply {
                gravity = Gravity.CENTER
                minWidth = dp(44)
                setPadding(dp(15), 0, dp(15), 0)
                contentDescription = "$m minutes"
                asButton { length(m) }
            }
        }
        val picker = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(words(15f, GREY, text = "Heat test length"), part().apply { marginEnd = dp(8) })
            addView(LinearLayout(context).apply {
                background = round(CARD, dp(24).toFloat())
                setPadding(dp(2), dp(2), dp(2), dp(2))
                for ((i, l) in lengths.withIndex()) addView(l.second, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).apply { if (i > 0) marginStart = dp(4) })
            })
        }
        length(heatMinutes)
        val side = dp(24)
        return page(
            top to wide(), cpu to wide(side = side, top = dp(10)), gpu to wide(side = side),
            picker to wide(side = side, top = dp(20), bottom = dp(6)), cpuHeat to wide(side = side), gpuHeat to wide(side = side),
            heatAbout to wide(side = side, top = dp(12)),
            words(15f, GREY, text = "For a fair result: phone cool, unplugged, case off, on a bare table. A mouse mat or cloth holds heat in.").apply { setLineSpacing(0f, 1.2f) } to wide(side = side, top = dp(20)),
            tip() to wide(side = side, top = dp(20)),
        )
    }

    /** On the About page: the button to look for a newer version, and the switch for the automatic check. */
    private fun updates() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        look = pill("Check for updates") { Updater.check() }
        val switch = Switch(this@MainActivity).apply {
            isChecked = Updater.automatic(context)
            thumbTintList = android.content.res.ColorStateList.valueOf(TEXT)
            trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(AMBER, OUTLINE))
            contentDescription = "Automatic check"
            setOnCheckedChangeListener { _, on -> Updater.setAutomatic(context, on) }
        }
        addView(look, wide(dp(52)))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(words(16f, text = "Check automatically"))
                addView(words(14f, GREY, text = "Once a day, when the app opens. Also gets new phones for Compare. Never during a test.").apply { setLineSpacing(0f, 1.2f) })
            }, part().apply { marginEnd = dp(12) })
            addView(switch)
            setOnClickListener { switch.toggle() }
        }, wide(top = dp(12)))
    }

    // ---- Updates ----

    /** Something changed in the updater. */
    private fun showUpdates() {
        if (!Runner.running) compare.changed()
        val state = Updater.state
        val found = state as? Updater.Found
        newer.visibility = if (found == null) View.GONE else View.VISIBLE
        if (found != null) newer.text = "Version ${found.release.versionName} is here. " + when (state) {
            is Updater.Downloading -> state.percent?.let { "Downloading, $it%" } ?: "Downloading"
            is Updater.Installing -> "Installing"
            else -> "Update"
        }
        look.text = when (Updater.answer) {
            Updater.Answer.CHECKING -> "Checking"
            Updater.Answer.NEWEST -> "You\u2019re up to date"
            Updater.Answer.FAILED -> "Couldn\u2019t check, try again"
            else -> "Check for updates"
        }
        if (Runner.running) return
        if (updateSheet != null) return openUpdate()
        // Opens by itself once for every new version, and always after a tap on the button. Never over something else.
        val asked = Updater.answer == Updater.Answer.FOUND
        if (state !is Updater.Available || sheet.visibility == View.VISIBLE || !about.open && (shell.visibility != View.VISIBLE || tab != Tab.TESTS)) return
        if (asked || Updater.isUnseen(state.release)) openUpdate()
    }

    /** What is new, and the whole way to installing it. */
    private fun openUpdate() {
        val state = Updater.state as? Updater.Found ?: return if (updateSheet != null) closeSheet() else Unit
        val text = when (state) {
            is Updater.Downloading -> state.percent?.let { "Downloading, $it%" } ?: "Downloading"
            is Updater.Installing -> "Installing. The app closes when it\u2019s done, then just open it again. If Android asks, confirm the update."
            is Updater.Failed -> state.why
            else -> if (!BuildConfig.IN_APP_UPDATE) "Your results stay. Your browser downloads the new version: open the file, then tap Update or Install."
            else "Your results stay. The app closes to update, then just open it again." +
                if (packageManager.canRequestPackageInstalls()) "" else " Android first asks you to allow updates from VST Bench. That\u2019s only needed once."
        }
        updateSheet?.takeIf { updateStep?.javaClass == state.javaClass }?.let { it.text = text; return } // only the percentage changed
        val action = when (state) { is Updater.Available -> "Update"; is Updater.Downloading -> null; else -> "Try again" }
        val note = words(15f, GREY, text = text).apply { setLineSpacing(0f, 1.2f) }
        sheet("Version ${state.release.versionName} is here", action, ::startUpdate, main = true, no = if (state is Updater.Available) "Later" else "Hide") {
            if (state is Updater.Available) for ((title, about) in Releases.highlights(state.release.notes)) {
                addView(words(16f, weight = 600, text = title), wide(top = dp(14)))
                addView(words(15f, GREY, text = about).apply { setLineSpacing(0f, 1.2f) })
            }
            addView(note, wide(top = dp(16)))
            if (state is Updater.Failed && state.release.page.isNotEmpty()) addView(pill("Open the download page") {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(state.release.page))) }
            }, wide(dp(52), top = dp(16)))
        }
        updateSheet = note
        updateStep = state
        Updater.seen(state.release)
    }

    private fun startUpdate() {
        if (!BuildConfig.IN_APP_UPDATE) { // asking for canRequestPackageInstalls without its permission would crash
            val release = (Updater.state as? Updater.Found)?.release ?: return
            closeSheet()
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.apk))) }
                .onFailure { Toast.makeText(this, "No browser found", Toast.LENGTH_LONG).show() }
            return
        }
        if (packageManager.canRequestPackageInstalls()) return Updater.update()
        // Android's switch "Allow from this source". The update goes on as soon as it is on. Without that page, the installer asks.
        runCatching { startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")), ALLOW) }
            .onFailure { Updater.update() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == ALLOW && packageManager.canRequestPackageInstalls()) Updater.update()
    }

    /** How to get the highest score on this phone. Nothing on a Pixel, which has no power modes. */
    private fun tip(): View {
        val brand = brandOf(Build.MANUFACTURER, Build.MODEL)
        val text = tip(brand) ?: return View(this).apply { visibility = View.GONE }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(words(16f, weight = 500, text = text).apply { setLineSpacing(0f, 1.2f) })
            addView(pill(settingsLabel(brand)) { openSettings() }, wide(dp(52), top = dp(12)))
            addView(words(14f, GREY, text = "Normal mode shows everyday speed. The app keeps the two scores apart.").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(12)))
        }
    }

    /** The battery screen, where most phones keep their power modes. Samsung has them in Device care, which has no address of its own. */
    private fun openSettings() {
        val battery = if (brandOf(Build.MANUFACTURER, Build.MODEL) == Brand.SAMSUNG) listOf() else listOf(Intent.ACTION_POWER_USAGE_SUMMARY, Settings.ACTION_BATTERY_SAVER_SETTINGS)
        for (action in battery + Settings.ACTION_SETTINGS) if (runCatching { startActivity(Intent(action)) }.isSuccess) return
        Toast.makeText(this, "Open the settings of your phone yourself.", Toast.LENGTH_LONG).show()
    }

    /** A test on the home screen, and the text with its length. */
    private fun row(name: String, time: String, click: () -> Unit): Pair<View, TextView> {
        val length = words(15f, GREY, text = time)
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(74)
            background = touch(null)
            addView(heading(name, 23f), part())
            addView(length)
            addView(icon(R.drawable.ic_next, AMBER), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(10) })
            asButton(click)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(line)
            addView(View(context).apply { setBackgroundColor(LINE) }, wide(dp(1)))
        } to length
    }

    private fun length(m: Int) {
        heatMinutes = m
        for ((minutes, view) in lengths) {
            val on = minutes == m
            view.isSelected = on
            view.background = touch(if (on) round(TEXT, dp(22).toFloat()) else null, dp(22).toFloat())
            view.setTextColor(if (on) BACKGROUND else TEXT)
            view.fontVariationSettings = if (on) "'wght' 600" else "'wght' 400"
        }
        for (t in heatTimes) t.text = "$m minutes"
        heatAbout.text = "$m minutes at full load. Shows how much the phone throttles."
    }

    private fun results(): View {
        list = ResultList(this, ::openResult)
        notice = words(15f, GREY).apply { setLineSpacing(0f, 1.2f) }
        share = iconButton(R.drawable.ic_share, "Share all results") { share(null) }
        clear = iconButton(R.drawable.ic_clear, "Clear all results") { askToClear() }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            addView(heading("Results", 32f), part())
            addView(share, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(clear, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        return page(
            top to wide().apply { setMargins(dp(24), 0, dp(14), 0) },
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(words(15f, GREY, text = Phone.NAME), part())
                several = words(15f, AMBER, 600, "Compare runs").apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setPadding(dp(8), 0, dp(8), 0)
                    background = touch(null, dp(12).toFloat())
                    asButton { select.show(saved, listOf()); showShell(); catchBack() }
                }
                addView(several)
            } to wide().apply { setMargins(dp(24), 0, dp(16), dp(8)) },
            words(15f, AMBER, 600).apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                background = touch(null)
                asButton { askAllModes() }
            }.also { unmarked = it } to wide(side = dp(24)),
            notice to wide(side = dp(24), top = dp(12)),
            list.view to wide(side = dp(24)),
        )
    }

    private fun bar(): LinearLayout {
        tabs = Tab.entries.associateWith { t ->
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = touch(null)
                addView(icon(t.icon, GREY), LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(words(13f, GREY, 500, t.label).apply { maxLines = 1; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13f) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                asButton { compared = null; open(t) }
            }
        }
        return LinearLayout(this).apply { for (v in tabs.values) addView(v, part(dp(72))) }
    }

    private fun open(to: Tab, kind: Kind? = null) {
        tab = to
        for ((t, v) in pages) v.visibility = if (t == to) View.VISIBLE else View.GONE
        for ((t, v) in tabs) {
            val color = if (t == to) AMBER else GREY
            v.isSelected = t == to
            (v.getChildAt(0) as ImageView).imageTintList = android.content.res.ColorStateList.valueOf(color)
            (v.getChildAt(1) as TextView).setTextColor(color)
        }
        if (to == Tab.INFO) info.show() else info.hide()
        if (to == Tab.COMPARE) compare.show(own(Phone.NAME, saved, compared, thisBrand), kind, compared)
        catchBack()
    }

    /** Back closes the warning or goes to Tests. On Tests, and during a test, it leaves the app as always. */
    private fun catchBack() {
        val wanted = !Runner.running && (tab != Tab.TESTS || detail.open || versus.open || select.open || runs.open || about.open || send.open || community.open || speed.open || heat.open || sheet.visibility == View.VISIBLE)
        if (wanted == backOn) return
        backOn = wanted
        if (wanted) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
    }

    // ---- Before a test ----

    /** What makes a result unfair right now, and why. */
    private fun doubts(r: Phone.Reading): List<Pair<String, String>> {
        headroom = r.headroom ?: headroom
        val inside = Temperature.stillWarm(r.headroom ?: headroom, r.status)
        val warm = listOfNotNull("Battery %.1f °C.".format(Locale.US, r.batteryC).takeIf { r.batteryC >= WARM },
            inside?.substringAfter("(")?.removeSuffix(")")?.replaceFirstChar { it.uppercase() }?.plus("."))
        return listOfNotNull(
            (CHARGING to "Unplug it. Charging warms the phone.").takeIf { r.charging },
            ("Battery saver is on" to "Turn it off. It slows the phone down.").takeIf { phone.batterySaver() },
            ("The battery is under 50%" to "Some phones slow down on a low battery.").takeIf { r.level < 50 },
            (STILL_WARM to "Let it cool down first. A warm phone can start slower.\n${warm.joinToString(" ")}").takeIf { warm.isNotEmpty() },
            ("Your phone is very cold" to "It can score higher than usual.").takeIf { Ready.cold(r.batteryC) },
        )
    }

    /** Warns about things that make a result unfair, then starts. The heat tests have a page for that. */
    private fun begin(start: () -> Unit) {
        if (Runner.running) return
        val doubts = doubts(phone.read())
        val go = { closeSheet(); start(); wasRunning = null; refresh() }
        if (doubts.isEmpty()) go() else warn(doubts, go)
    }

    // The speed check before the 1-minute CPU test.

    /** Made up speeds for the emulated phone, which hides its own: "2450/4551,4250/4551", one for every check. */
    private fun pretend() = intent.getStringExtra("check_mhz")?.takeIf { BuildConfig.DEBUG }?.split(",")

    /** A phone that hides its speeds starts right away. */
    private fun beginCpu() {
        pretended = 0
        speedBefore = null
        if (pretend() == null && Phone.topSpeeds().any { it == null }) startCpu() else checkSpeed(0)
    }

    private fun checkSpeed(wait: Long) {
        val mine = ++speedTurn
        speed.measuring()
        showShell()
        catchBack()
        main.postDelayed({
            if (mine != speedTurn) return@postDelayed
            Native.cancel(false)
            val first = phone.read() // the check heats the chip
            kotlin.concurrent.thread(name = "speed check") {
                val tops = Phone.topSpeeds()
                val ran = Native.check(1000, 300, Ready.fastCores(tops), 3000) // the first reading is often from a smaller core
                main.post { if (mine == speedTurn) checked(Ready.speed(ran, tops), first) }
            }
        }, wait)
    }

    private fun checked(real: CoreSpeed?, first: Phone.Reading) {
        val now = pretend()?.let { all -> all[minOf(pretended++, all.lastIndex)].split("/").map(String::toDouble).let { (mhz, top) -> CoreSpeed(mhz, top) } } ?: real
        val screen = now?.let { Ready.check(it, speedBefore, thisBrand, phone.batterySaver(), Community.steps[Build.MANUFACTURER.lowercase(Locale.US)]) } ?: return startCpu(first)
        if (now.held && speedBefore == null) speedBefore = screen.percent
        speed.show(screen)
        val mine = speedTurn
        if (screen.starts) main.postDelayed({ if (mine == speedTurn) startCpu(first) }, 3000)
    }

    /** [first]: after Test anyway the chip has cooled down again, so then it is read at the start. */
    private fun startCpu(first: Phone.Reading? = null) {
        speedTurn++
        speed.hide()
        Runner.cpu(this, intent.getIntExtra("job_ms", 5000), first)
        wasRunning = null
        refresh()
    }

    private fun closeSpeed() {
        speedTurn++
        Native.cancel(true)
        speed.hide()
        showShell()
        catchBack()
    }

    // The page before a heat test.

    private fun openHeat(gpu: Boolean, caseOff: Boolean = false, table: Boolean = false) {
        if (Runner.running) return
        heat.show(gpu, heatMinutes, caseOff, table)
        showHeat(phone.read())
        showShell()
        catchBack()
    }

    /** Charging has its own line there. */
    private fun showHeat(r: Phone.Reading) = doubts(r).let { all -> heat.update(r.batteryC, all.any { it.first == STILL_WARM }, r.charging, all.filter { it.first != CHARGING }) }

    private fun startHeat(gpu: Boolean, answers: Map<String, Any>) {
        val seconds = intent.getIntExtra("heat_seconds", heatMinutes * 60)
        val sample = intent.getIntExtra("sample_ms", Runner.SAMPLE_MS)
        heat.hide()
        if (gpu) Runner.gpu(this, true, seconds, sample, intent.getIntExtra("gpu_width", Runner.GPU_WIDTH), answers) else Runner.heat(this, seconds, sample, answers)
        wasRunning = null
        refresh()
    }

    private fun closeHeat() { heat.hide(); showShell(); catchBack() }

    /** Behind "Why?" on a result. Names no brand and no other app. */
    private fun explainHeld() = sheet("Why is it held back?", null, {}, no = "Got it", gold = true) {
        for (text in listOf(
            "Nothing is wrong with your phone. Each brand decides how much speed an app gets. This can save battery and keep the phone cool.",
            "Some phones give well-known benchmark apps more speed than other apps, so your score there can be higher.",
            "VST Bench shows what it got under its own name.",
        )) addView(words(16f, text = text).apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(14)))
    }

    private fun warn(doubts: List<Pair<String, String>>, go: () -> Unit) = sheet("This result may not be fair", "Start anyway", go) {
        for ((what, why) in doubts) addView(doubt(what, why), wide(top = dp(20)))
    }

    private fun askToClear() = sheet("Delete all results?", "Delete", { closeSheet(); Runner.results(this).delete(); showResults() }) {
        addView(words(16f, GREY, text = "This can't be undone. Share them first if you want to keep a copy.").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(16)))
    }

    private fun askToDelete(r: JSONObject) = sheet("Delete this result?", "Delete", {
        closeSheet()
        runCatching { Runner.delete(this, r.getLong("time")) }.onFailure { Toast.makeText(this, "Couldn't delete it: $it", Toast.LENGTH_LONG).show() }.onSuccess {
            compared = null
            showResults()
            closeResult()
        }
    }) {
        addView(words(16f, weight = 600, text = "${testName(r.getString("test"))} ${testLength(r)}, ${details(r)}").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(16)))
        addView(words(16f, GREY, text = "All other results stay. This can't be undone.").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(8)))
    }

    /** A panel from the bottom with a question. Cancel ([no]) is the main button, unless [main] makes it the action. [gold]: the only button is amber. */
    private fun sheet(title: String, action: String?, go: () -> Unit, main: Boolean = false, no: String? = "Cancel", gold: Boolean = false, fill: LinearLayout.() -> Unit) {
        updateSheet = null
        val r = dp(28).toFloat()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(CARD, 0f).apply { cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(dp(24), dp(32), dp(24), dp(28) + (sheet.tag as? Int ?: 0))
            isClickable = true // a tap next to a button doesn't close it
            addView(number(27, smallest = 16).apply { text = title }, wide(dp(36))) // always on one line
            fill()
            if (no != null) addView(LinearLayout(context).apply {
                if (main && action != null) {
                    addView(pill(no) { closeSheet() }, part(dp(60)).apply { marginEnd = dp(12) })
                    return@apply addView(pill(action, main = true) { go() }, part(dp(60)))
                }
                if (action != null) addView(pill(action) { go() }, part(dp(60)).apply { marginEnd = dp(12) })
                addView(pill(no, main = action != null || gold) { closeSheet() }, part(dp(60)))
            }, wide(top = dp(28)))
        }
        sheet.removeAllViews()
        sheet.addView(ScrollView(this).apply { addView(panel) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        sheet.visibility = View.VISIBLE
        for (v in covers) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        catchBack()
    }

    private fun closeSheet() {
        updateSheet = null
        sheet.visibility = View.GONE
        sheet.removeAllViews()
        for (v in covers) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        catchBack()
    }

    /** The phones to pick from on the screen with two phones. */
    private fun choosePhone(names: List<String>, chosen: (Int) -> Unit) = sheet("Choose a phone", null, {}) {
        for ((i, name) in names.withIndex()) addView(words(17f, weight = 500, text = name).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(56)
            background = touch(null)
            asButton { closeSheet(); chosen(i) }
        }, wide(top = if (i == 0) dp(12) else 0))
    }

    /** Asks which power mode a run was made in. Nothing is saved without a tap on an answer. */
    private fun askMode(r: JSONObject) = sheet("Which power mode was on?", null, {}) {
        val brand = brand(r)
        val now = mode(r)
        val hint = suggest(r)
        val last = Mode.of(getPreferences(0).getString(POWER_MODE, null))
        val marked = now ?: hint ?: last
        addView(words(15f, GREY, text = "Scores from different power modes are never mixed.").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(8), bottom = dp(8)))
        for (m in Mode.entries) {
            val about = listOfNotNull(
                nameOnPhone(brand, m)?.let { "$it on this phone" },
                "saved now".takeIf { m == now },
                "suggested by the core speed".takeIf { m == hint },
                "your last answer".takeIf { m == last && m != now },
            ).joinToString(", ").replaceFirstChar { it.uppercase() }
            addView(answer(m.label, about, m == marked) {
                // Only for the newest run: correcting an old one says nothing about the mode that is on now.
                if (r.getLong("time") == saved.lastOrNull()?.getLong("time")) getPreferences(0).edit().putString(POWER_MODE, m.key).apply()
                closeSheet()
                save(setOf(r.getLong("time")), POWER_MODE, m.key)
            }, wide())
        }
    }

    /** One answer in a panel: a round mark, the answer, and a line about it. */
    private fun answer(label: String, about: String, marked: Boolean, click: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(60)
        background = touch(null)
        addView(View(context).apply {
            background = if (marked) round(AMBER, dp(11).toFloat()) else round(0, dp(11).toFloat(), dp(2), 0xFF6B717C.toInt())
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(16) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(words(17f, weight = 600, text = label))
            if (about.isNotEmpty()) addView(words(14f, GREY, text = about))
        }, part())
        asButton(click)
    }

    /** One power mode for every result that has none. Results with an answer, also Not sure, stay as they are. */
    private fun askAllModes() {
        val open = saved.filter { mode(it) == null }
        if (open.isEmpty()) return
        sheet("One mode for ${open.size} results", null, {}) {
            addView(words(15f, GREY, text = "Were some of them made in another mode? Tap Cancel and set those first, each on its own page. Results that already have a mode don't change.").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(8), bottom = dp(8)))
            for (m in Mode.entries - Mode.UNSURE) addView(answer(m.label, nameOnPhone(brand(open.last()), m)?.let { "$it on this phone" } ?: "", false) {
                closeSheet()
                save(open.map { it.getLong("time") }.toSet(), POWER_MODE, m.key)
            }, wide())
        }
    }

    /** A short name for a run, to tell runs apart. An empty one takes the name away. */
    private fun askName(r: JSONObject) {
        val field = EditText(this).apply {
            setText(r.optString(RUN_NAME))
            hint = "Type a name"
            contentDescription = "Short name"
            setHintTextColor(GREY)
            setTextColor(TEXT)
            textSize = 17f
            typeface = words(17f).typeface
            background = round(0xFF12141A.toInt(), dp(14).toFloat(), dp(3) / 2, 0xFF6B717C.toInt())
            setPadding(dp(16), 0, dp(16), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(30))
            setSelection(text.length)
        }
        val done = {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
            closeSheet()
            save(setOf(r.getLong("time")), RUN_NAME, field.text.toString().trim().ifEmpty { null })
        }
        field.setOnEditorActionListener { _, _, _ -> done(); true }
        sheet("Name this run", "Save", done, main = true) {
            addView(words(15f, GREY, text = "Short name"), wide(top = dp(16), bottom = dp(8)))
            addView(field, wide(dp(56)))
            for ((i, two) in listOf("Before update", "After update", "With case", "No case").chunked(2).withIndex()) addView(LinearLayout(context).apply {
                for (name in two) addView(words(15f, text = name).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(44)
                    setPadding(dp(16), 0, dp(16), 0)
                    background = touch(round(0, dp(22).toFloat(), dp(1), 0xFF4A505C.toInt()), dp(22).toFloat())
                    asButton { field.setText(name); field.setSelection(name.length) }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            }, wide(top = dp(if (i == 0) 20 else 8)))
        }
    }

    /** Saves an answer in the results that were made at [times], and shows it everywhere. */
    private fun save(times: Set<Long>, key: String, value: String?) {
        runCatching { Runner.change(this, times, key, value) }.onFailure { Toast.makeText(this, "Couldn't save it: $it", Toast.LENGTH_LONG).show() }
        val all = showResults()
        if (detail.open) all.firstOrNull { it.getLong("time") in times }?.let(detail::update)
        if (runs.open) runs.update(all)
        if (select.open) select.show(all, runs.times)
    }

    private fun closeRuns() { runs.hide(); showShell(); catchBack() }

    private fun closeSelect() { select.hide(); showShell(); catchBack() }

    private fun closeCommunity() { community.hide(); showShell(); catchBack() }

    private fun closeVersus() { versus.hide(); showShell(); catchBack() }

    // ---- One result ----

    private fun openResult(r: JSONObject) { detail.show(r); showShell(); catchBack() }

    /** The icon at the top of a result. Without a score there is nothing for a picture, so it shares the file. */
    private fun askHowToShare(r: JSONObject) {
        if (!Picture.has(r)) return share(r.getLong("time"))
        sheet("Share this result", null, {}) {
            for ((i, way) in listOf(
                Triple("As a picture", "For chats and social media") { sharePicture(r) },
                Triple("As a file", "All the measurements, as text") { share(r.getLong("time")) },
            ).withIndex()) {
                if (i > 0) addView(View(context).apply { setBackgroundColor(OUTLINE) }, wide(dp(1)))
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(72)
                    background = touch(null)
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(words(17f, weight = 600, text = way.first))
                        addView(words(15f, GREY, text = way.second))
                    }, part())
                    addView(icon(R.drawable.ic_next, AMBER), LinearLayout.LayoutParams(dp(22), dp(22)))
                    asButton { closeSheet(); way.third() }
                }, wide(top = if (i == 0) dp(8) else 0))
            }
        }
    }

    // ---- Sending a result, and the About page ----

    /** Phone info is easily taken for a result, so this says that it isn't one. */
    private fun askToShareInfo() = sheet("Share phone info", "Share", {
        closeSheet()
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, info.describe()), null))
    }, main = true) {
        addView(words(16f, GREY, text = "This has no scores. To send a score, open it in Results.").apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(16)))
    }

    /** The two questions about a heat test, before it is sent. Nothing is saved before both have an answer. */
    private fun askPlace(r: JSONObject) {
        val answers = mutableMapOf(CASE to r.optString(CASE), PLACE to r.optString(PLACE))
        val questions = listOf(Triple(CASE, "Case on or off?", CASES), Triple(PLACE, "Where was the phone?", PLACES))
        fun ask(): Unit = sheet("Before you send", "Continue", {
            if (questions.all { (key, _, all) -> all.any { it.first == answers[key] } }) {
                closeSheet()
                for ((key, value) in answers) save(setOf(r.getLong("time")), key, value)
                saved.firstOrNull { it.getLong("time") == r.getLong("time") }?.let(::openSend)
            } else Toast.makeText(this, "Answer both questions first.", Toast.LENGTH_SHORT).show()
        }, main = true) {
            addView(words(15f, GREY, text = "Both change how hot a phone gets."), wide(top = dp(8)))
            for ((key, question, all) in questions) {
                addView(words(16f, weight = 600, text = question), wide(top = dp(18)))
                for ((value, label) in all) addView(answer(label, "", answers[key] == value) { answers[key] = value; ask() }.apply { minimumHeight = dp(48); isSelected = answers[key] == value }, wide())
            }
        }
        ask()
    }

    /** Test builds send to the test address of the helper, which never makes anything public. On the emulated phone it is a copy of the helper. */
    private fun sendNow(r: JSONObject, body: String) {
        if (Sender.sending != null) return showSending()
        Sender.send(this, intent.getStringExtra("send_url")?.takeIf { BuildConfig.DEBUG } ?: BuildConfig.SEND_URL, r.getLong("time"), body)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(send.view.windowToken, 0)
        showSending()
    }

    private fun showSending() = sheet("Sending", null, {}, no = null) {
        addView(words(16f, GREY, text = "This takes a few seconds."), wide(top = dp(12)))
    }

    /** How sending went. Waits while a test runs or the screen is off. */
    private fun showSent() {
        val (time, outcome) = Sender.outcome ?: return
        if (Runner.running) return
        Sender.outcome = null
        val all = showResults()
        val r = all.firstOrNull { it.getLong("time") == time }
        if (outcome.end == Send.End.SENT) {
            if (send.open) closeSend()
            if (detail.open && r != null) detail.update(r)
        }
        val (title, text) = when (outcome.end) {
            Send.End.SENT -> if (outcome.url.isEmpty()) "Sent as a test" to "The helper checked it. Nothing is public."
                else "Sent. Thank you!" to "VST checks it next. If it\u2019s approved, your phone appears in Compare under \u201C${By.COMMUNITY.title}\u201D."
            Send.End.NO_INTERNET -> "No internet" to "Nothing was sent. Connect to the internet and try again."
            Send.End.UNSURE -> "It didn\u2019t work" to "The helper didn\u2019t confirm it, so it may or may not have arrived. Just try again: the same result is never added twice."
            Send.End.LIMIT -> "Enough for today" to "There is a daily limit against spam. Try again tomorrow."
            Send.End.REFUSED -> "It wasn\u2019t accepted" to "The helper can\u2019t read this result. Check for an update of the app, then try again."
        }
        val fine = outcome.end == Send.End.SENT
        val again = outcome.end == Send.End.NO_INTERNET || outcome.end == Send.End.UNSURE
        sheet(title, if (again) "Try again" else null, { closeSheet(); if (r != null) openSend(r) }, main = true, no = if (fine) "Done" else if (again) "Close" else "OK") {
            addView(words(16f, GREY, text = text).apply { setLineSpacing(0f, 1.2f) }, wide(top = dp(12)))
            fun link(label: String, click: () -> Unit) = addView(words(16f, AMBER, 600, label).apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                background = touch(null)
                asButton { closeSheet(); click() }
            }, wide(top = dp(8)))
            if (fine && outcome.url.isNotEmpty()) link("See it on GitHub") { openWeb(outcome.url) }
            if (!fine && outcome.end != Send.End.NO_INTERNET && r != null) link("Send with my GitHub account") { openWeb(Send.form(rows(r), Sender.contact(this@MainActivity))) }
        }
    }

    private fun memoryGb() = ActivityManager.MemoryInfo().also(getSystemService(ActivityManager::class.java)::getMemoryInfo).totalMem / 1073741824.0
    private fun rows(r: JSONObject) = Send.rows(r, Phone.NAME, memoryGb(), Sender.number(this))

    private fun openSend(r: JSONObject) {
        if (Send.asksPlace(r)) return askPlace(r)
        send.show(r, memoryGb())
        showShell()
        catchBack()
    }

    private fun closeSend() { send.hide(); showShell(); catchBack() }

    private fun openAbout() { about.show(); showShell(); catchBack() }

    private fun closeAbout() { about.hide(); showShell(); catchBack() }

    /** In the browser. An app like that of GitHub could take the link too, and it doesn't know a form that is filled in. */
    private fun openWeb(address: String) {
        val uri = Uri.parse(address)
        val browser = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER).setData(uri)
        val links = if (address.startsWith("https://github.com/")) listOf(browser, Intent(Intent.ACTION_VIEW, uri)) else listOf(Intent(Intent.ACTION_VIEW, uri), browser)
        if (links.none { runCatching { startActivity(it) }.isSuccess }) Toast.makeText(this, "No browser found on this phone.", Toast.LENGTH_LONG).show()
    }

    private fun closeResult() { detail.hide(); showShell(); catchBack() }

    /** Home, the list and the bottom bar are hidden behind a test or a result, and stay where they were scrolled to. */
    private fun showShell() {
        shell.visibility = if (Runner.running || detail.open || versus.open || select.open || about.open || community.open || speed.open || heat.open) View.GONE else View.VISIBLE
        if (detail.open) detail.view.visibility = if (send.open) View.GONE else View.VISIBLE
    }

    // ---- Every second ----

    private fun refresh() {
        val running = Runner.running
        // Reading the sensors while a test runs would cost it a little speed.
        if (running) { watched = true; run.update() } else phone.read().let { headroom = it.headroom ?: headroom; if (heat.open) showHeat(it) }
        if (running == wasRunning) return
        wasRunning = running
        run.show(running)
        showShell()
        if (running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // The same screen brightness in every test, as the screen warms the phone too.
        window.attributes = window.attributes.apply { screenBrightness = if (running) 0.5f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        if (running) { info.hide(); catchBack(); return }
        val before = count
        val all = showResults()
        if (watched) {
            watched = false
            pages.values.forEach { it.scrollTo(0, 0) }
            open(Tab.RESULTS)
            if (all.size > before) all.last().let {
                openResult(it)
                if (it.optString("ended") == "complete" && mode(it) == null) askMode(it)
            } // else it couldn't be saved, and the list says so
        }
        catchBack()
    }

    private fun showResults(): List<JSONObject> {
        val file = Runner.results(this)
        val all = if (file.exists()) file.readLines().mapNotNull { runCatching { rescore(JSONObject(it)) }.getOrNull() } else listOf()
        count = all.size
        saved = all
        showKept(all)
        list.show(all)
        for (v in listOf(share, clear)) v.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        several.visibility = if (all.mapNotNull(::group).groupingBy { it }.eachCount().any { it.value > 1 }) View.VISIBLE else View.GONE
        val open = all.count { mode(it) == null }
        unmarked.text = "$open results have no power mode. Set them all"
        unmarked.visibility = if (open > 1) View.VISIBLE else View.GONE // a single one is quicker on its own page
        val lost = Runner.problem?.takeIf { it.startsWith("couldn't save") }?.replaceFirstChar { it.uppercase() }
        notice.text = lost ?: "No results yet. Start with a test on the Tests screen."
        notice.visibility = if (lost == null && all.isNotEmpty()) View.GONE else View.VISIBLE
        return all
    }

    /** The top of the home screen: the newest full heat run. One of 20 minutes goes before a shorter one. */
    private fun showKept(all: List<JSONObject>) {
        val full = all.filter { it.fullHeat() }
        val best = full.lastOrNull { !it.short() } ?: full.lastOrNull()
        shownAtHome = best
        question.visibility = if (best == null) View.VISIBLE else View.GONE
        kept.visibility = if (best == null) View.GONE else View.VISIBLE
        bars.layoutParams = bars.layoutParams.apply { height = dp(if (best == null) 16 else 150) }
        if (best == null) return bars.show(listOf(), 0.0)
        val gpu = Score.isGpu(best.getString("test"))
        keeps.text = "${best.getInt("keeps")}%"
        keepsMore.text = "of its ${if (gpu) "GPU" else "CPU"} speed kept\n%,d peak\n%,d after ${minutes(best.getInt("seconds"))}".format(Locale.US, best.getInt("peak"), best.getInt("after"))
        bars.show(heatLine(best), best.getInt("peak").toDouble())
    }

    private fun minutes(seconds: Int) = if (seconds < 60) "$seconds s" else "${(seconds + 5) / 60} min"

    /** An empty folder for a file to share. */
    private fun exports() = File(cacheDir, "export").apply { deleteRecursively(); mkdirs() }

    private fun send(file: File, type: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        startActivity(Intent.createChooser(send, null))
    }

    private val modelName get() = Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "-")

    private fun sharePicture(r: JSONObject) {
        try {
            val file = File(exports(), "vst-bench-${r.getString("test").replace('_', '-')}_$modelName.png")
            file.outputStream().use { Picture(this).draw(r).compress(Bitmap.CompressFormat.PNG, 100, it) }
            send(file, "image/png")
        } catch (e: Exception) {
            Toast.makeText(this, "Sharing failed: $e", Toast.LENGTH_LONG).show()
        }
    }

    /** All results, or only the one that was made at [time]. */
    private fun share(time: Long?) {
        try {
            val file = File(exports(), "vst-bench-${if (time == null) "results" else "result"}_$modelName.txt")
            Runner.results(this).useLines { lines ->
                val wanted = lines.filter { time == null || runCatching { JSONObject(it).getLong("time") }.getOrNull() == time }
                file.writeText(wanted.joinToString("") { slim(it) + "\n" })
            }
            send(file, "text/plain")
        } catch (e: Exception) {
            Toast.makeText(this, "Sharing failed: $e", Toast.LENGTH_LONG).show()
        }
    }
}
