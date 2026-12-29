package com.vst.bench

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.usage.StorageStatsManager
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What this phone is made of. Leaves out everything that identifies one phone, like serial numbers. */
@SuppressLint("SetTextI18n") // a test app, in English only
class InfoPage(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())
    private val gpu by lazy { runCatching { gpuName() }.getOrNull() }

    /** One part of the page. [all]: a long list that only opens when asked for, under the button [more]. */
    private class Part(val title: String, val rows: List<Pair<String, String>>, val more: String? = null, val all: List<String> = listOf())

    private val parts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var layout: Any? = null // which rows are on screen
    private var values = listOf<TextView>()
    private var lists = listOf<TextView>()
    private val opened = mutableSetOf<String>()

    val view = ScrollView(activity).apply {
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(activity.words(15f, GREY, text = "Phone info"), part())
                addView(activity.iconButton(R.drawable.ic_share, "Share as text") {
                    activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, describe()), null))
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }, wide().apply { setMargins(dp(24), 0, dp(14), 0) })
            addView(activity.heading(Phone.NAME, 20f, 700).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 50f)
                letterSpacing = -0.03f
                setLineSpacing(0f, 0.9f)
                includeFontPadding = false
            }, wide(side = dp(24)))
            addView(activity.words(15f, GREY, text = MODEL), wide(side = dp(24), top = dp(6)))
            addView(View(activity).apply {
                background = GradientDrawable().apply { orientation = GradientDrawable.Orientation.LEFT_RIGHT; setColors(THERMAL, THERMAL_AT) }
            }, wide(dp(10), top = dp(20)))
            addView(parts, wide(side = dp(24)))
        })
    }

    fun show() { hide(); tick.run() }
    fun hide() = main.removeCallbacks(tick)

    private val tick = object : Runnable { // battery and temperatures move
        override fun run() {
            val now = all()
            val shape = now.map { p -> Triple(p.title, p.rows.map { it.first }, p.more) }
            if (shape != layout) { build(now); layout = shape }
            values.zip(now.flatMap { it.rows }).forEach { (view, row) -> put(view, row.first, row.second) }
            lists.zip(now.filter { it.more != null }).forEach { (view, part) -> part.all.joinToString("\n").let { if (it != view.text.toString()) view.text = it } }
            main.postDelayed(this, 3000)
        }
    }

    private fun put(view: TextView, name: String, value: String) {
        val none = value == Info.HIDDEN || value == ASLEEP || value == Info.GPU_ASLEEP
        // Names and numbers from the phone itself stay exactly as the phone writes them.
        val text = if (name in EXACT && !none) value else value.replaceFirstChar { it.uppercase() }
        if (text == view.text.toString()) return
        view.text = text
        view.setTextColor(if (none) GREY else TEXT)
        view.fontVariationSettings = if (none) "'wght' 400" else "'wght' 600"
    }

    private fun build(now: List<Part>) {
        parts.removeAllViews()
        val texts = mutableListOf<TextView>()
        val long = mutableListOf<TextView>()
        fun dp(v: Int) = activity.dp(v)
        for (p in now) {
            parts.addView(activity.heading(p.title, 21f), wide(top = dp(30)))
            for ((name, _) in p.rows) parts.addView(LinearLayout(activity).apply {
                addView(activity.words(16f, GREY, text = name), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(activity.words(16f, weight = 600).apply { gravity = Gravity.END; texts += this }, part().apply { marginStart = dp(16) })
            }, wide(top = dp(8)))
            if (p.more == null) continue
            val list = activity.words(14f, GREY).apply { setLineSpacing(0f, 1.25f); long += this }
            val button = activity.words(15f, AMBER, 600)
            fun update() {
                list.visibility = if (p.title in opened) View.VISIBLE else View.GONE
                button.text = (if (p.title in opened) "Hide " else "Show ") + p.more
            }
            button.apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                background = touch(null)
                asButton { if (!opened.remove(p.title)) opened += p.title; update() }
            }
            update()
            parts.addView(button, wide(top = dp(4)))
            parts.addView(list, wide())
        }
        values = texts
        lists = long
    }

    private fun all() = listOf(chip(), android(), screen(), battery(), temperatures(), sensors(), closed())

    private fun describe(): String =
        (listOf("${Phone.NAME}\n$MODEL") + all().map { p -> (listOf(p.title) + p.rows.map { (name, value) -> if (name.isEmpty()) value else "$name: $value" } + p.all).joinToString("\n") }).joinToString("\n\n")

    /** One line. A phone that throws an error instead of an answer hides it too. */
    private fun line(name: String, value: () -> String?) = name to (runCatching(value).getOrNull() ?: Info.HIDDEN)

    private fun chip() = Part("Chip and memory", listOf(
        line("Chip") {
            Info.known(Build.SOC_MODEL).let { if (it == Info.HIDDEN) it else listOf(Build.SOC_MANUFACTURER, it).filter { p -> Info.known(p) != Info.HIDDEN }.joinToString(" ") }
        },
        line("CPU cores") { Info.cores(Phone.topSpeeds()) },
        line("GPU") { Info.known(gpu) },
        line("Memory") {
            val m = ActivityManager.MemoryInfo().also(activity.getSystemService(ActivityManager::class.java)::getMemoryInfo)
            "%.1f GB for Android and apps (the box says a bit more)".format(Locale.US, m.totalMem / 1073741824.0)
        },
        line("Storage") {
            val s = activity.getSystemService(StorageStatsManager::class.java)
            "%.0f GB, %.0f GB free".format(Locale.US, s.getTotalBytes(StorageManager.UUID_DEFAULT) / 1e9, s.getFreeBytes(StorageManager.UUID_DEFAULT) / 1e9)
        },
    ))

    private fun android() = Part("Android", listOf(
        line("Version") { "${Build.VERSION.RELEASE_OR_CODENAME} (API ${Build.VERSION.SDK_INT})" },
        line("Security patch") { Info.known(Build.VERSION.SECURITY_PATCH) },
        line("Build number") { Info.known(Build.DISPLAY) },
    ))

    @Suppress("DEPRECATION") // the old HDR question is the only one Android 13 knows
    private fun screen(): Part {
        val display = activity.display
        return Part("Screen", listOf(
            line("Size") {
                fun Display.Mode.size() = "${minOf(physicalWidth, physicalHeight)} x ${maxOf(physicalWidth, physicalHeight)} pixels"
                val now = display!!.mode
                val top = display.supportedModes.maxBy { it.physicalWidth.toLong() * it.physicalHeight }
                if (top.size() == now.size()) now.size() else "${now.size()} now, up to ${top.size()}"
            },
            line("Refresh rates") { Info.rates(display!!.supportedModes.flatMap { listOf(it.refreshRate) + it.alternativeRefreshRates.toList() }) },
            line("HDR") {
                val types = if (Build.VERSION.SDK_INT >= 34) display!!.supportedModes.flatMap { it.supportedHdrTypes.toList() }
                else display!!.hdrCapabilities!!.supportedHdrTypes.toList()
                types.distinct().sorted().joinToString(", ") { HDR[it] ?: "type $it" }.ifEmpty { "none reported" }
            },
        ))
    }

    private fun battery(): Part {
        val b = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun int(key: String) = if (b != null && b.hasExtra(key)) b.getIntExtra(key, -1) else null
        return Part("Battery", listOf(
            line("Level") { int(BatteryManager.EXTRA_LEVEL)?.let { "${100 * it / int(BatteryManager.EXTRA_SCALE)!!}%" } },
            line("Temperature") { int(BatteryManager.EXTRA_TEMPERATURE)?.let { "%.1f °C".format(Locale.US, it / 10.0) } },
            line("Voltage") { int(BatteryManager.EXTRA_VOLTAGE)?.let(Info::volts) },
            line("Health") { HEALTH[int(BatteryManager.EXTRA_HEALTH)] },
            line("Charge cycles") { int(CYCLES)?.let(Info::cycles) },
        ))
    }

    private fun temperatures(): Part {
        val zones = Phone.zones()
        fun hottest(name: String, gpu: Boolean) = name to run {
            val wanted: (String) -> Boolean = if (gpu) Temperature::isGpu else Temperature::isCpu
            val raw = zones.filter { wanted(it.first) }.mapNotNull { it.second }
            raw.mapNotNull(Temperature::celsius).maxOrNull()?.let { "%.1f °C".format(Locale.US, it) }
                ?: if (!Phone.gives(gpu)) Info.HIDDEN else if (gpu && raw.any(Temperature::sleeping)) Info.GPU_ASLEEP else ASLEEP
        }
        return Part("Temperature sensors", listOf(hottest("Chip", false), hottest("GPU", true)),
            "all temperature sensors (${zones.size})".takeIf { zones.isNotEmpty() }, zones.map { (name, raw) -> "$name: ${Info.temperature(name, raw)}" })
    }

    private fun sensors(): Part {
        val manager = activity.getSystemService(SensorManager::class.java)
        val names = manager.getSensorList(Sensor.TYPE_ALL).map { it.name }.let(Info::sensors)
        fun has(type: Int) = manager.getDefaultSensor(type) != null
        fun row(name: String, answer: String) = name to if (names.isEmpty()) Info.HIDDEN else answer
        fun yes(type: Int) = if (has(type)) "yes" else "no"
        val light = has(Sensor.TYPE_LIGHT)
        val near = has(Sensor.TYPE_PROXIMITY)
        return Part("Sensors", listOf(
            row("Accelerometer", yes(Sensor.TYPE_ACCELEROMETER)), row("Gyroscope", yes(Sensor.TYPE_GYROSCOPE)),
            row("Compass", yes(Sensor.TYPE_MAGNETIC_FIELD)), row("Barometer", yes(Sensor.TYPE_PRESSURE)),
            row("Light and proximity", if (light && near) "yes" else if (light) "only light" else if (near) "only proximity" else "no"),
        ), "all sensors (${names.size})".takeIf { names.isNotEmpty() }, names)
    }

    /** Helps to find out why a phone cut a test off. */
    private fun closed(): Part {
        val time = SimpleDateFormat("d MMM HH:mm", Locale.US)
        val lines = runCatching { Runner.exits(activity).take(5).map { time.format(Date(it.timestamp)) to "${EXIT[it.reason] ?: "reason ${it.reason}"}${it.description?.let { d -> " ($d)" } ?: ""}" } }
        return Part("How VST Bench was last closed", (lines.getOrNull() ?: listOf("Reason" to Info.HIDDEN)).ifEmpty { listOf("Reason" to "nothing recorded") })
    }

    /** The GPU only tells its name to someone who can draw, so this opens a 1 x 1 picture for a moment. */
    private fun gpuName(): String? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        val configs = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
        if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0) || configs[0] == null) return null
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        try {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            return GLES20.glGetString(GLES20.GL_RENDERER)
        } finally {
            // Not eglTerminate: Android draws this screen through the same display.
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }

    private companion object {
        val EXACT = setOf("Chip", "GPU", "Build number")
        const val ASLEEP = "no reading right now"
        val MODEL = "${Build.MANUFACTURER} ${Build.MODEL}"
        const val CYCLES = "android.os.extra.CYCLE_COUNT" // Android 14 and later
        val EXIT = mapOf(
            ApplicationExitInfo.REASON_CRASH to "crash", ApplicationExitInfo.REASON_CRASH_NATIVE to "crash in the C++ part",
            16 to "app update", // REASON_PACKAGE_UPDATED, Android 14 and later
            ApplicationExitInfo.REASON_ANR to "didn't answer", ApplicationExitInfo.REASON_LOW_MEMORY to "low memory",
            ApplicationExitInfo.REASON_SIGNALED to "closed by the system", ApplicationExitInfo.REASON_OTHER to "closed by the system, other reason",
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "used too much", ApplicationExitInfo.REASON_USER_REQUESTED to "closed by the user or an update",
        )
        val HDR = mapOf(1 to "Dolby Vision", 2 to "HDR10", 3 to "HLG", 4 to "HDR10+")
        val HEALTH = mapOf(
            BatteryManager.BATTERY_HEALTH_GOOD to "good", BatteryManager.BATTERY_HEALTH_OVERHEAT to "too hot",
            BatteryManager.BATTERY_HEALTH_DEAD to "dead", BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE to "voltage too high",
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE to "failure", BatteryManager.BATTERY_HEALTH_COLD to "too cold",
        )
    }
}
