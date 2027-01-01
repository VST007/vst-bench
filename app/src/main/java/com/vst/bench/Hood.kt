package com.vst.bench

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** Power modes, and what else a result knows about how it was made. No Android in here, so it can be tested on a computer. */
enum class Mode(val key: String, val label: String) {
    LIGHT("light", "Light"), NORMAL("normal", "Normal"), HIGH("high", "High performance"), UNSURE("not_sure", "Not sure");

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

const val POWER_MODE = "power_mode"
const val RUN_NAME = "run_name"

/** PIXEL: these phones have no power modes at all. */
enum class Brand { SAMSUNG, OPPO, XIAOMI, PIXEL, OTHER }

/** Redmi and POCO phones say Xiaomi as their maker. */
fun brandOf(maker: String?, model: String?) = when (maker?.lowercase(Locale.US)) {
    "samsung" -> Brand.SAMSUNG
    "oppo" -> Brand.OPPO
    "xiaomi", "redmi" -> Brand.XIAOMI
    "google" -> if (model.orEmpty().startsWith("Pixel")) Brand.PIXEL else Brand.OTHER
    else -> Brand.OTHER
}

fun brand(r: JSONObject) = r.optJSONObject("phone").let { brandOf(it?.optString("brand"), it?.optString("model")) }

/**
 * The power mode that the user picked, or one that is known without asking: an old run in Phones.kt, or a Pixel, which has
 * only one mode. Null: never answered, which counts like Not sure.
 */
fun mode(r: JSONObject): Mode? = Mode.of(r.optString(POWER_MODE)) ?: Phones.oldMode(r)
    ?: Mode.NORMAL.takeIf { brand(r) == Brand.PIXEL && r.optJSONObject("phone")?.optBoolean("battery_saver") == false }

/** What the phone itself calls a mode, where that is another word. */
fun nameOnPhone(brand: Brand, mode: Mode): String? = when {
    mode == Mode.NORMAL && brand == Brand.SAMSUNG -> "Standard"
    mode == Mode.NORMAL && (brand == Brand.OPPO || brand == Brand.XIAOMI) -> "Balanced"
    mode == Mode.HIGH && brand == Brand.XIAOMI -> "Ultimate mode"
    else -> null
}

/** The fastest mode a phone has. A Pixel has only one, and nothing on a Samsung is faster than Standard. */
val Brand.fastest get() = if (this == Brand.SAMSUNG || this == Brand.PIXEL) Mode.NORMAL else Mode.HIGH

/** Under a phone in the Fastest list. */
fun fastestName(brand: Brand) = when (brand) {
    Brand.SAMSUNG -> "Standard mode, its fastest"
    Brand.PIXEL -> "Its only mode"
    Brand.XIAOMI -> "Ultimate mode"
    else -> "High performance mode"
}

/** A guess from the measured core speed. Only a hint next to the question, never saved by itself. */
fun suggest(r: JSONObject): Mode? {
    val speed = coreSpeed(r) ?: return null
    val held = speed.held
    if (held && saver(r)) return null
    return when (brand(r)) {
        // Battery saver, or a core far slower than Light mode explains, says nothing about the mode.
        Brand.SAMSUNG -> if (!held) Mode.NORMAL else Mode.LIGHT.takeIf { percent(speed) >= LIGHT_EXPLAINS }
        Brand.OPPO, Brand.XIAOMI -> if (held) Mode.NORMAL else Mode.HIGH
        else -> null
    }
}

/**
 * Light mode alone doesn't bring the core under this share of its top speed, in %. We know two phones: a Galaxy S25 at 79%, where
 * only Light mode was on, and a Galaxy A24 at 41%, where something else must have helped.
 */
const val LIGHT_EXPLAINS = 60

/**
 * What to do about a slow run. [percent]: of the top speed of its core. [checks]: what may have caused it, and what helps.
 * [settings]: a setting can help. [byPhone]: nothing is left to check, so the phone itself holds the app back (HELD).
 */
class Slow(val percent: Int, val about: String, val checks: List<Pair<String, String>>, val settings: Boolean, val byPhone: Boolean = false) {
    val title get() = "Your phone ran at $percent% of its speed"
}

private fun saver(r: JSONObject) = r.optJSONObject("phone")?.optBoolean("battery_saver") == true
fun percent(s: CoreSpeed) = (100 * s.real / s.most).roundToInt().coerceAtMost(if (s.held) 79 else 100)

fun lightIsSlower(brand: Brand) = "Light mode is slower. Test in ${nameOnPhone(brand, Mode.NORMAL) ?: "Normal"} mode for the ranking."

/** Null: the core of the CPU test wasn't held back, or the phone hides its speed. Only names what fits this run, and heat only when the phone was warm. */
fun slow(r: JSONObject): Slow? {
    val speed = coreSpeed(r)?.takeIf { it.held } ?: return null
    val percent = percent(speed)
    val brand = brand(r)
    val mode = mode(r)
    if (mode == Mode.LIGHT && percent >= LIGHT_EXPLAINS && !saver(r)) return Slow(percent, lightIsSlower(brand), listOf(), true)

    val start = r.optJSONObject("before")
    val battery = start?.optDouble("battery_c")?.takeIf { it.isFinite() }
    val warned = listOfNotNull(start, r.optJSONObject("after_test")).any { it.optInt("thermal_status") > 0 }
    val powerMode = when {
        mode == brand.fastest || brand == Brand.PIXEL -> null
        brand == Brand.SAMSUNG -> "Choose Standard instead of Light in Settings > Device care > Performance, then tap Test again."
        brand == Brand.OPPO -> "Turn on High performance mode in Battery, then tap Test again."
        brand == Brand.XIAOMI -> "Turn on Ultimate mode in Battery, then tap Test again."
        else -> "Choose the fastest one, if your phone has more than one."
    }
    val checks = listOfNotNull(
        ("Battery saver" to "It was on. Turn it off.").takeIf { saver(r) },
        powerMode?.let { "Power mode" to it },
        when {
            battery != null && battery >= WARM -> "Heat" to "It started warm (%.1f °C). Let it cool down first.".format(Locale.US, battery)
            warned -> "Heat" to "The phone gave a heat warning. Let it cool down first."
            else -> null
        },
        start?.takeIf { it.has("level") && it.getInt("level") < 50 }?.let { "Battery" to "It was at ${it.getInt("level")}%. Some phones slow down under 50%." },
    )
    val ran = "One core ran at ${ghz(speed.real)} of ${ghz(speed.most)} GHz."
    if (checks.isNotEmpty()) return Slow(percent, ran + (if (mode == Mode.LIGHT) " That is much slower than Light mode explains." else "") + " What to check:", checks, saver(r) || powerMode != null)
    if (battery == null) return Slow(percent, "$ran Close other apps, wait a few minutes and test again.", checks, false)
    val gave = "our phone gave VST Bench only ${ghz(speed.real)} of ${ghz(speed.most)} GHz, $percent% of its top speed. The chip can do more, so this score isn\u2019t ranked."
    return Slow(percent, if (brand == Brand.PIXEL) "Y$gave" else "Even in its fastest mode, y$gave", checks, false, byPhone = true)
}

/** The label of such a score, also in Compare. */
const val HELD = "Held back by the phone"

/** The phone itself held back the one-core score, and by how much: 71 (%). Null: it didn't, or something else may have. */
fun heldByPhone(r: JSONObject): Int? = slow(r)?.takeIf { it.byPhone }?.percent

/** From this battery temperature on, a phone counts as warm before a test. */
const val WARM = 33.0

/** A run next to the slow one before it: a name, before, now, and how much faster it got. */
class Difference(val title: String, val about: String?, val rows: List<List<String>>)

/** The CPU test before this one, but only if a core was held back in it, or if it was made in Light mode: those ask to test again. */
fun slowBefore(r: JSONObject, all: List<JSONObject>): JSONObject? {
    fun full(x: JSONObject) = x.optString("test") == "cpu" && x.optString("ended") == "complete" && !oldCpu(x)
    if (!full(r)) return null
    return all.filter { full(it) && it.optLong("time") < r.optLong("time") }.maxByOrNull { it.optLong("time") }?.takeIf { coreSpeed(it)?.held == true || mode(it) == Mode.LIGHT }
}

fun difference(before: JSONObject, now: JSONObject): Difference {
    fun n(v: Int) = "%,d".format(Locale.US, v)
    // Two runs of one phone can differ by this much without any reason.
    fun change(a: Int, b: Int) = if (maxOf(a, b) < 1.02 * minOf(a, b)) "about the same" else "%+d%%".format(Locale.US, (100.0 * (b - a) / a).roundToInt()).replace('-', '\u2212')
    fun row(name: String, key: String) = listOf(name, n(before.getInt(key)), n(now.getInt(key)), change(before.getInt(key), now.getInt(key)))
    val was = coreSpeed(before)
    val speed = coreSpeed(now)
    val held = speed?.held == true
    val one = change(before.getInt("one_core"), now.getInt("one_core"))
    val title = if (one == "about the same") "About the same as last time" else if (one.startsWith("+")) "Faster than last time" else "Slower than last time"
    fun name(r: JSONObject) = mode(r)?.takeIf { it != Mode.UNSURE }?.let { nameOnPhone(brand(r), it) ?: it.label }
    val rows = listOfNotNull(
        row("One core", "one_core"), row("All cores", "all_cores"),
        if (was != null && speed != null) listOf("Core speed", "${percent(was)}%", "${percent(speed)}%", "") else null,
        name(before)?.let { a -> name(now)?.let { b -> listOf("Power mode", a, b, "") } },
    )
    return Difference(
        title + if (held && one.startsWith("+")) ", but still at ${percent(speed!!)}% of its speed" else "",
        speed?.let { if (!it.held) "Your phone now ran at ${percent(it)}% of its speed." else if (one.startsWith("+")) null else "Your phone ran at ${percent(it)}% of its speed." }, rows,
    )
}

/** The tip on the Tests screen, or null for a phone without power modes. */
fun tip(brand: Brand): String? = when (brand) {
    Brand.PIXEL -> null
    Brand.SAMSUNG -> "Want the highest score? Make sure Light mode is off in Settings > Device care > Performance. Standard is already the fastest."
    Brand.OPPO -> "Want the highest score? Turn on High performance mode first."
    Brand.XIAOMI -> "Want the highest score? Turn on Ultimate mode first."
    Brand.OTHER -> "Want the highest score? Turn on the highest performance mode first, if your phone has one."
}

fun settingsLabel(brand: Brand) = if (brand == Brand.SAMSUNG) "Open Settings" else "Open Battery settings"

/** Changes one thing in the saved results that were made at [times], and leaves every other line exactly as it is. */
fun changeLines(lines: List<String>, times: Set<Long>, key: String, value: String?): List<String> = lines.map { line ->
    val r = runCatching { JSONObject(line) }.getOrNull()
    if (r == null || r.optLong("time") !in times) line
    else { if (value == null) r.remove(key) else r.put(key, value); r.toString() }
}

/** The results without the one that was made at [time]. Every other line stays exactly as it is. */
fun withoutResult(lines: List<String>, time: Long): List<String> =
    lines.filter { line -> runCatching { JSONObject(line).getLong("time") }.getOrNull() != time }

/** The part "Under the hood" of a result. [jobs]: a job and its two scores, under the two [heads]. */
class Hood(val rows: List<Pair<String, String>>, val heads: Pair<String, String>, val jobs: List<Triple<String, String, String>>)

private fun JSONArray?.objects() = if (this == null) listOf() else (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray.numbers() = List(length()) { optDouble(it) }
fun ghz(mhz: Double) = "%.1f".format(Locale.US, mhz / 1000)

fun underTheHood(r: JSONObject): Hood {
    val samples = r.optJSONArray("samples").objects()
    val heat = Score.isHeat(r.optString("test"))
    val speed = if (r.has("one_core_ran")) oneCoreSpeed(r) else null
    val rows = (if (r.optString("test") == "heat" && samples.size >= 6) coreSpeeds(r) else listOf()) + listOfNotNull(
        speed?.let { "Core speed" to it },
        heatLimit(r, samples)?.let { "Heat limit" to it },
        batteryUsed(r, samples)?.let { "Battery used" to it },
    )
    fun score(rate: Double, reference: Double) = "%,d".format(Locale.US, (1000 * rate / reference).roundToInt())
    val one = r.optJSONArray("one_core_rates")?.numbers()
    val all = r.optJSONArray("all_cores_rates")?.numbers()
    val count = Score.JOBS.size
    val old = oldCpu(r)
    if (one?.size == count && all?.size == count) return Hood(rows, "One core" to "All cores",
        Score.JOBS.indices.map { Triple(Score.JOBS[it], score(one[it], Score.oneCore(old)[it]), score(all[it], Score.allCores(old)[it])) })
    val speeds = samples.mapNotNull { it.optJSONArray("rates")?.numbers() }.filter { it.size == count }
    if (heat && speeds.size >= 6) return Hood(rows, "At the start" to "At the end", Score.JOBS.indices.map { job ->
        fun average(part: List<List<Double>>) = score(part.map { it[job] }.average(), Score.allCores(old)[job])
        Triple(Score.JOBS[job], average(speeds.take(3)), average(speeds.takeLast(maxOf(3, speeds.size / 10))))
    })
    return Hood(rows, "" to "", listOf())
}

private fun oneCoreSpeed(r: JSONObject): String {
    coreSpeed(r)?.let { return "${ghz(it.real)} of ${ghz(it.most)} GHz (${(100 * it.real / it.most).roundToInt()}%)" }
    val seen = spots(r).filter { it.mhz > 0 }
    if (seen.isEmpty()) return "Hidden by this phone"
    return ghz(seen.sumOf { it.mhz.toDouble() * it.seen } / seen.sumOf { it.seen }) + " GHz"
}

/** The rows with the core speeds of a CPU heat test. The last one is for a phone that has only one kind of core, or hides which is which. */
val CORE_GROUPS = listOf("Big cores", "Middle cores", "Small cores", "Core speed, all cores")

/**
 * How far the drop in GHz and the drop in points may be apart. When the points fall more than the GHz, the speed is often wrong:
 * at 0.10 the numbers of the OPPO were already doubtful. The other way round is normal: on the S25 Ultra the points fell up to
 * 0.098 less than the GHz.
 */
private const val FITS = 0.08
private const val FITS_ABOVE = 0.12

private const val NOT_FITTING = "Not shown, they didn't fit the points"

/**
 * The speed of every kind of core in a CPU heat test, the first three samples against the last tenth: the same parts as the
 * score per job. Only from version 0.9.7 on, which reads it while the cores work (work_mhz); before, it was read while they rested.
 * All groups together make the points, so the drop in points has to lie between the biggest and the smallest drop of a group.
 * If it doesn't, the phone reports a speed that isn't true, and nothing is shown. [why] then gets the reason.
 */
private fun heatCoreSpeeds(r: JSONObject, samples: List<JSONObject>, why: (String) -> Unit = {}): List<Pair<String, String>> {
    if (samples.size < 6) return listOf()
    val speeds = samples.map { it.optJSONArray("work_mhz")?.numbers() ?: return listOf() }
    if (speeds.flatten().none { it > 0 }) { why("Hidden by this phone"); return listOf() }
    val count = speeds.first().size
    if (speeds.any { it.size != count }) return listOf()
    val top = r.optJSONObject("phone")?.optJSONArray("max_mhz")?.numbers()?.takeIf { t -> t.size == count && t.all { it > 0 } && t.distinct().size > 1 }
    val groups = (0 until count).groupBy { core ->
        CORE_GROUPS[if (top == null) 3 else if (top[core] == top.max()) 0 else if (top[core] == top.min()) 2 else 1]
    }.toSortedMap(compareBy { CORE_GROUPS.indexOf(it) })
    val last = maxOf(3, samples.size / 10)
    val found = groups.map { (name, cores) ->
        fun average(part: List<List<Double>>) = part.flatMap { row -> cores.map { row[it] } }.filter { it > 0 }.average() // hidden: NaN, which fits nothing
        Triple(name, average(speeds.take(3)), average(speeds.takeLast(last)))
    }
    val points = samples.takeLast(last).map { it.optDouble("score") }.average() / samples.take(3).map { it.optDouble("score") }.average()
    val drops = found.map { it.third / it.second }
    if (drops.isEmpty() || !(points >= drops.min() - FITS && points <= drops.max() + FITS_ABOVE)) { why(NOT_FITTING); return listOf() }
    return found.map { (name, start, end) -> name to "${ghz(start)} → ${ghz(end)} GHz" }
}

/** The core speeds of a CPU test for sending: the measured ones, or the reason why there are none. Nothing for a GPU test. */
fun coreSpeeds(r: JSONObject): List<Pair<String, String>> = when (r.optString("test")) {
    "cpu" -> listOf("Core speed, one core" to if (r.has("one_core_ran")) oneCoreSpeed(r) else "Not measured")
    "heat" -> {
        var reason = "Not measured"
        heatCoreSpeeds(r, r.optJSONArray("samples").objects()) { reason = it }.ifEmpty { listOf("Core speeds" to reason) }
    }
    else -> listOf()
}

/** Android's own heat reading. At 1.00 it starts to slow the phone down a lot. */
private fun heatLimit(r: JSONObject, samples: List<JSONObject>): String? {
    val all = listOfNotNull(r.optJSONObject("before"), r.optJSONObject("after_test")) + samples
    if (all.none { it.has("headroom") }) return null
    val most = all.map { it.optDouble("headroom") }.filter { it.isFinite() }.maxOrNull() ?: return "No reading"
    if (most < 1) return "Got to %.2f of 1.00".format(Locale.US, minOf(most, 0.99))
    val at = samples.firstOrNull { it.optDouble("headroom") >= 1 }?.optInt("t")
    return "Reached" + (at?.let { " at %d:%02d".format(Locale.US, it / 60, it % 60) } ?: "") + ", highest %.2f".format(Locale.US, most)
}

/** Under the row "Heat limit". "Far from its limit" is only true under half of it. */
fun heatLimitNote(value: String): String {
    val got = Regex("""Got to (\d\.\d\d)""").find(value)?.groupValues?.get(1)?.toDouble()
    return "Heat limit: at 1.00 Android starts to slow the phone down a lot." +
        (if (got != null && got < 0.5) " A low number is good: the phone is far from its limit." else "") + " Every phone maker sets its own limit."
}

private fun batteryUsed(r: JSONObject, samples: List<JSONObject>): String? {
    val start = r.optJSONObject("before")?.takeIf { it.has("level") } ?: return null
    val end = (samples + listOfNotNull(r.optJSONObject("after_test"))).lastOrNull { it.has("level") } ?: return null
    val from = start.getInt("level")
    val to = end.getInt("level")
    return when {
        (samples + start + end).any { it.optBoolean("charging") } || to > from -> "Not known, it was charging"
        to == from -> "Less than 1%"
        else -> "${from - to}% ($from → $to%)"
    }
}
