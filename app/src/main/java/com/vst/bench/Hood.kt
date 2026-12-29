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
    val held = coreSpeed(r)?.held ?: return null
    return when (brand(r)) {
        Brand.SAMSUNG -> if (held) Mode.LIGHT else Mode.NORMAL
        Brand.OPPO, Brand.XIAOMI -> if (held) Mode.NORMAL else Mode.HIGH
        else -> null
    }
}

/** How to get the highest score after a run with a held back core. [settings]: a power mode can help, so show the button. */
data class Advice(val text: String, val settings: Boolean)

fun advice(r: JSONObject): Advice? {
    if (coreSpeed(r)?.held != true) return null
    val brand = brand(r)
    val mode = mode(r)
    if (brand == Brand.PIXEL) return Advice("Let the phone cool down and try again.", false)
    if (mode == Mode.HIGH || mode == Mode.NORMAL && brand == Brand.SAMSUNG)
        return Advice("The fastest power mode was already on, so heat may be the cause. Let the phone cool down and try again.", false)
    return Advice("For the highest score, " + when (brand) {
        Brand.SAMSUNG -> "choose Standard instead of Light in Settings > Device care > Performance."
        Brand.OPPO -> "turn on High performance mode in Battery."
        Brand.XIAOMI -> "turn on Ultimate mode in Battery."
        else -> "turn on the highest performance mode."
    }, true)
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
private fun ghz(mhz: Double) = "%.1f".format(Locale.US, mhz / 1000)

fun underTheHood(r: JSONObject): Hood {
    val samples = r.optJSONArray("samples").objects()
    val heat = Score.isHeat(r.optString("test"))
    val speed = if (r.has("one_core_ran")) oneCoreSpeed(r) else null
    val rows = (if (r.optString("test") == "heat") heatCoreSpeeds(r, samples) else listOf()) + listOfNotNull(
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
