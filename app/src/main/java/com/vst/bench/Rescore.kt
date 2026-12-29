package com.vst.bench

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** A CPU result from before the Encrypt job was replaced. It keeps its own 1,000 mark and never stands next to a newer one. */
fun oldCpu(result: JSONObject) = !Score.isGpu(result.optString("test")) && result.optInt("jobs", 1) != Score.JOBS_VERSION

/** Adds the numbers of a heat run to its result. */
fun putHeat(result: JSONObject, scores: List<Double>) {
    val h = Score.heat(scores, Score.isGpu(result.getString("test"))) ?: return
    result.put("method", Score.METHOD).put("peak", h.peak).put("after", h.after).put("keeps", h.keeps).put("average", h.average)
    for (key in listOf("lowest", "throttles_after")) result.remove(key)
    if (h.lowest == null) return
    result.put("lowest", h.lowest)
    // Seconds, or missing next to a "lowest": this phone didn't throttle.
    h.throttles?.let { n ->
        val seconds = if (n == 0) 0 else result.getJSONArray("samples").getJSONObject(n - 1).optInt("t", n * result.optInt("sample_ms", 10_000) / 1000)
        result.put("throttles_after", seconds)
    }
}

/** Scores a saved result again from its raw speeds, if it was made with another 1,000 mark or an older way to judge heat runs. */
fun rescore(result: JSONObject): JSONObject {
    val test = result.optString("test")
    val old = oldCpu(result)
    val reference = Score.reference(test, old)
    if (result.optString("reference") == reference && (!Score.isHeat(test) || result.optInt("method") == Score.METHOD)) return result
    fun rates(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
    for ((name, reference) in listOf("one_core" to Score.oneCore(old), "all_cores" to Score.allCores(old))) {
        result.optJSONArray("${name}_rates")?.let { result.put(name, Score.of(rates(it), reference).roundToInt()) }
    }
    result.optJSONArray("samples")?.let { samples ->
        val scores = List(samples.length()) { i ->
            val s = samples.getJSONObject(i)
            Score.of(rates(s.getJSONArray("rates")), if (Score.isGpu(test)) Score.GPU else Score.allCores(old)).also { s.put("score", it.roundToInt()) }
        }
        if (test == "gpu") { if (result.has("gpu")) result.put("gpu", scores.average().roundToInt()) }
        else putHeat(result, scores)
    }
    return result.put("reference", reference)
}

/** Makes a result from the notes of a test that was cut off: the first line is the start, the others are samples. */
fun rebuild(lines: List<String>): JSONObject? {
    val rows = lines.mapNotNull { runCatching { JSONObject(it) }.getOrNull() } // the last line may be half written
    val result = rows.firstOrNull()?.takeIf { it.has("test") && it.has("time") } ?: return null
    val samples = rows.drop(1)
    val last = samples.lastOrNull()
    result.put("samples", JSONArray(samples)).put("seconds", last?.optInt("t") ?: 0)
    if (Score.isHeat(result.getString("test"))) {
        putHeat(result, samples.map { s ->
            val r = s.getJSONArray("rates")
            Score.of(DoubleArray(r.length()) { r.getDouble(it) }, if (Score.isGpu(result.getString("test"))) Score.GPU else Score.allCores(oldCpu(result)))
        })
    }
    return result.put("ended", "the app was closed during the test" + if (last == null) "" else ", last battery temperature ${last.opt("battery_c")} °C")
}

/** From the start of a test to the warmest moment: Battery, 28.3 → 38.8 °C (+10.5). Works for old results too. */
fun warmth(result: JSONObject): List<Pair<String, String>> {
    val start = result.optJSONObject("before") ?: return listOf()
    val samples = result.optJSONArray("samples") ?: JSONArray()
    val later = List(samples.length()) { samples.getJSONObject(it) } + listOfNotNull(result.optJSONObject("after_test"))
    // Version 0.2 took a fixed limit of the Redmi (95 °C) for the CPU temperature.
    val fixed = result.optJSONObject("phone")?.optJSONArray("chip_sensors")?.toString()?.contains("trip") == true
    return listOf("Battery" to "battery_c", "CPU" to "chip_c", "GPU" to "gpu_c").mapNotNull { (name, key) ->
        if (key == "chip_c" && fixed) return@mapNotNull null
        val first = start.optDouble(key).takeIf { it.isFinite() }
        val most = later.map { it.optDouble(key) }.filter { it.isFinite() }.maxOrNull() ?: return@mapNotNull null
        if (first == null) name to "up to %.1f °C".format(Locale.US, most)
        else name to "%.1f → %.1f °C (%+.1f)".format(Locale.US, first, maxOf(first, most), maxOf(first, most) - first)
    }
}

val WARNINGS = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")

/** Android's own heat warning at its highest, and when it first got there: Severe at 19:49. Null when it wasn't saved. */
fun heatWarning(result: JSONObject): String? {
    val samples = result.optJSONArray("samples") ?: JSONArray()
    val during = List(samples.length()) { samples.getJSONObject(it) }.filter { it.has("thermal_status") }
    val all = during + listOfNotNull(result.optJSONObject("before"), result.optJSONObject("after_test")).filter { it.has("thermal_status") }
    val most = all.maxOfOrNull { it.getInt("thermal_status") } ?: return null
    if (most == 0) return "None given"
    val name = warningName(most)
    val at = during.firstOrNull { it.getInt("thermal_status") == most }?.optInt("t") ?: 0
    return if (at == 0) name else "$name at %d:%02d".format(Locale.US, at / 60, at % 60)
}

fun warningName(status: Int) = (WARNINGS.getOrNull(status) ?: "$status").replaceFirstChar { it.uppercase() }

/** The first heat warning during a run, for its chart: which sample, and "Light, 6:02". Null when the phone gave none. */
fun firstWarning(result: JSONObject): Pair<Int, String>? {
    val samples = result.optJSONArray("samples") ?: return null
    val first = (0 until samples.length()).firstOrNull { samples.getJSONObject(it).optInt("thermal_status") > 0 } ?: return null
    val sample = samples.getJSONObject(first)
    val t = sample.optInt("t")
    return first to "%s, %d:%02d".format(Locale.US, warningName(sample.getInt("thermal_status")), t / 60, t % 60)
}

/** Where the one-core test was seen: the core, how often, and its speed in MHz (0: hidden). */
class Spot(val core: Int, val seen: Int, val mhz: Int)

fun spots(result: JSONObject): List<Spot> {
    val jobs = result.optJSONArray("one_core_ran") ?: return listOf()
    return (0 until jobs.length()).flatMap { job ->
        val cores = jobs.getJSONObject(job).getJSONArray("cores")
        List(cores.length()) { i -> cores.getJSONObject(i).let { Spot(it.getInt("core"), it.getInt("seen"), it.optInt("mhz")) } }
    }
}

/** The top speed of every core, or null when the phone hides one of them. */
private fun tops(result: JSONObject, spots: List<Spot>): List<Int>? {
    val top = result.optJSONObject("phone")?.optJSONArray("max_mhz")?.let { a -> List(a.length()) { a.optInt(it) } } ?: listOf()
    return top.takeIf { it.isNotEmpty() && it.all { mhz -> mhz > 0 } && spots.all { s -> s.core in top.indices } }
}

/** Big or smaller comes from the top speed of every core. A phone that hides those only gets the core's number. */
private fun kind(core: Int, top: List<Int>?) = when {
    top == null || top.distinct().size == 1 -> ""
    top[core] == top.max() -> "big "
    top[core] == top.min() -> "smaller "
    else -> "middle "
}

/**
 * How fast the core of the one-core test ran, and its top speed, in MHz. Held back is under 80%: the OPPO runs at 85% in its
 * High performance mode and at 54% in Balanced.
 */
class CoreSpeed(val real: Double, val most: Double) { val held get() = real < 0.8 * most }

private fun measured(on: List<Spot>, top: List<Int>?): CoreSpeed? {
    val seen = on.filter { it.mhz > 0 && it.seen > 0 }
    if (top == null || seen.isEmpty()) return null
    return CoreSpeed(seen.sumOf { it.mhz.toDouble() * it.seen } / seen.sumOf { it.seen }, seen.maxOf { top[it.core] }.toDouble())
}

/** The kind of core that did most of the work. Null when the phone hides the speeds, or in results from before 0.6.4. */
fun coreSpeed(result: JSONObject): CoreSpeed? {
    val spots = spots(result)
    val top = tops(result, spots)
    return measured(spots.groupBy { kind(it.core, top) }.maxByOrNull { g -> g.value.sumOf { it.seen } }?.value ?: return null, top)
}

/** Which core did the one-core test and how fast it ran. Null for results from before 0.6.4. */
fun ranOn(result: JSONObject): String? {
    if (!result.has("one_core_ran")) return null
    val spots = spots(result)
    val total = spots.sumOf { it.seen }
    if (total == 0) return "Ran on: hidden by this phone"
    val top = tops(result, spots)
    fun ghz(mhz: Double) = "%.1f GHz".format(Locale.US, mhz / 1000)
    fun speed(on: List<Spot>): String {
        val seen = on.filter { it.mhz > 0 }
        if (seen.isEmpty()) return top?.let { t -> "up to ${ghz(on.maxOf { t[it.core] }.toDouble())}" } ?: "speed hidden by this phone"
        return ghz(seen.sumOf { it.mhz.toDouble() * it.seen } / seen.sumOf { it.seen })
    }
    /** Only from measured speeds. Why it happens can't be seen, so the line names what can cause it. */
    fun held(): String {
        val speed = coreSpeed(result)?.takeIf { it.held } ?: return ""
        val causes = if (brand(result) == Brand.PIXEL) "Heat or the battery level" else "The power mode, heat or the battery level"
        return "\nThis phone held its core back: %.1f of %.1f GHz. $causes may cause this.".format(Locale.US, speed.real / 1000, speed.most / 1000)
    }
    fun share(on: List<Spot>) = 100.0 * on.sumOf { it.seen } / total

    // Under 1% is only a hop.
    val (core, main) = spots.groupBy { it.core }.maxByOrNull { share(it.value) }!!
    if (share(main) >= 99) return "Ran on: ${kind(core, top).ifEmpty { null }?.plus("core") ?: "core $core"}, ${speed(main)}${held()}"
    val kinds = spots.groupBy { kind(it.core, top) }.filter { share(it.value) >= 1 }.toList().sortedByDescending { share(it.second) }
    if (kinds.size == 1) return "Ran on: moved between ${kinds[0].first}cores, ${speed(kinds[0].second)}${held()}"
    return "Ran on: moved between cores\n" + kinds.joinToString("\n") { (kind, on) -> "${share(on).roundToInt()}% ${kind}core, ${speed(on)}" } + held()
}

/** 77%, 26.9 °C */
fun batteryAtStart(result: JSONObject): String? {
    val start = result.optJSONObject("before")?.takeIf { it.has("level") && it.has("battery_c") } ?: return null
    return "%d%%, %.1f °C".format(Locale.US, start.getInt("level"), start.getDouble("battery_c")) +
        if (start.optBoolean("charging")) ", charging" else ""
}

/** One saved result without the long lists of every sensor in its samples. The hottest one (chip_c, gpu_c) and all raw speeds stay. */
fun slim(line: String): String {
    val result = runCatching { JSONObject(line) }.getOrNull() ?: return line
    val samples = result.optJSONArray("samples") ?: return line
    for (i in 0 until samples.length()) samples.optJSONObject(i)?.let { it.remove("chips"); it.remove("gpus") }
    return result.toString()
}
