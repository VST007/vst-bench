package com.vst.bench

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

object Score {
    val JOBS = listOf("Compress", "Photo", "Encrypt", "Math")

    /** Saved with every CPU result. Give it a new number when a job does other work: such results can never be compared. */
    const val JOBS_VERSION = 2 // 1: up to 0.9.5, with an Encrypt job that only suited Snapdragon chips

    // What counts as 1,000 points: the Samsung S25 Ultra.
    // Give REFERENCE a new name with every change here: results of this JOBS_VERSION are then scored again from their raw speeds.
    // Final: the middle of three CPU tests (28 Dec 2026, 17:22), in Standard mode.
    const val PHONE = "S25 Ultra"
    const val MARK_IS_FINAL = true
    const val REFERENCE = "S25 Ultra, version 2"
    val ONE_CORE = doubleArrayOf(1214.1979766604916, 478.3596235776123, 7591.9422723893495, 4082.522815823644)
    val ALL_CORES = doubleArrayOf(6027.539917282143, 1988.3832606322617, 41282.65411933936, 15698.645790429227)

    // The same for JOBS_VERSION 1: the middle of three CPU tests (26 Dec 2026, 22:02). Never changes any more.
    const val OLD_REFERENCE = "S25 Ultra"
    val OLD_ONE_CORE = doubleArrayOf(1236.6074760445556, 476.2484936384606, 2595.1804017166423, 4070.262757252246)
    val OLD_ALL_CORES = doubleArrayOf(6178.904634835978, 2012.3770872962825, 11036.330914247648, 16076.368500369903)

    // The GPU scene in frames per second: the middle of three GPU tests on the same phone (31.92, 34.95 and 35.14).
    const val GPU_REFERENCE = "S25 Ultra"
    val GPU = doubleArrayOf(34.95132204637497)

    // The camera needs 80 seconds for a trip around the GPU scene (8 samples of 10 seconds), and some views are heavier.
    private const val TRIP = 8
    private const val WINDOW = 3 // 30 seconds

    // Under about 5 minutes, slowing down and heavy views can't be told apart well enough.
    private const val ENOUGH = 28
    private const val CALM = 0.03 // the views may change by 3% more or less than each other
    private const val SPREAD = 0.15 // real views differ by about 8%, never by this much

    /** Saved with every heat result. Give it a new number when heat() changes: old results are then worked out again. */
    const val METHOD = 4 // 4: "throttles after" counts from the first drop, not from the last recovery

    fun isGpu(test: String) = test.startsWith("gpu")
    fun isHeat(test: String) = test.endsWith("heat")
    fun reference(test: String, old: Boolean = false) = if (isGpu(test)) GPU_REFERENCE else if (old) OLD_REFERENCE else REFERENCE
    fun oneCore(old: Boolean) = if (old) OLD_ONE_CORE else ONE_CORE
    fun allCores(old: Boolean) = if (old) OLD_ALL_CORES else ALL_CORES

    /** Geometric mean, so every job counts the same however fast its numbers run. */
    fun of(rates: DoubleArray, reference: DoubleArray): Double =
        1000 * exp(rates.indices.sumOf { ln(rates[it] / reference[it]) } / rates.size)

    /** [lowest] is in % of the peak, or null when the run is too short to know. [throttles]: how many samples came before the drop. */
    data class Heat(val peak: Int, val after: Int, val keeps: Int, val average: Int, val lowest: Int?, val throttles: Int?)

    private fun median(v: List<Double>) = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    /**
     * How fast each of the 8 camera views is on this phone (1.0 is average), or null when that can't be known.
     * Looks only at calm stretches: two trips in a row in which every view changed by the same share. There the phone
     * was steady or slowing down evenly, so what is left is the camera. A phone that jumps between speeds (OPPO Find X10
     * Pro Max, about every 80 seconds) has no calm stretch while it does that, so its jumps aren't mistaken for heavy views.
     */
    fun views(samples: List<Double>): List<Double>? {
        if (samples.size < ENOUGH || samples.any { !(it > 0) }) return null
        val logs = samples.map(::ln)
        val calm = (0..logs.size - 2 * TRIP).mapNotNull { start ->
            val change = List(TRIP) { logs[start + it + TRIP] - logs[start + it] }
            if (change.max() - change.min() > CALM) return@mapNotNull null
            val slope = change.average() / TRIP
            val sums = DoubleArray(TRIP)
            for (k in 0 until 2 * TRIP) sums[(start + k) % TRIP] += (logs[start + k] - slope * k) / 2
            sums.map { it - sums.average() }.takeIf { it.max() - it.min() <= SPREAD }
        }
        if (calm.size < 3) return null
        val middle = List(TRIP) { view -> median(calm.map { it[view] }) }
        return middle.map { exp(it - middle.average()) }
    }

    /** The scores without the effect of the camera view, or null when that can't be worked out. */
    private fun even(samples: List<Double>, gpu: Boolean): List<Double>? =
        if (!gpu) samples else views(samples)?.let { v -> samples.mapIndexed { i, s -> s / v[i % TRIP] } }

    private fun best(samples: List<Double>, window: Int) = samples.windowed(minOf(window, samples.size)) { it.average() }.max()

    /**
     * Peak: the best 30 seconds, so one lucky sample doesn't count. After: the average of the last tenth.
     * A GPU run that is too short or uneven to correct is judged by whole camera trips, without a lowest and a throttling time.
     */
    fun heat(samples: List<Double>, gpu: Boolean = false): Heat? {
        if (samples.size < WINDOW) return null
        val even = even(samples, gpu)
        val s = even ?: samples
        val window = minOf(if (even == null) TRIP else WINDOW, s.size)
        val peak = best(s, window)
        val after = s.takeLast(maxOf(window, s.size / 10)).average()
        val lowest = even?.windowed(window) { it.average() }?.min()
        // The first 30 seconds in a row that are all under 90% of the peak, also when the phone recovers later.
        val throttles = (0..s.size - WINDOW).firstOrNull { from -> s.subList(from, from + WINDOW).all { it < 0.9 * peak } }.takeIf { even != null }
        fun share(v: Double) = (100 * v / peak).roundToInt()
        return Heat(peak.roundToInt(), after.roundToInt(), share(after), s.average().roundToInt(), lowest?.let(::share), throttles)
    }

    /** What the chart shows: heat and not the camera view. A GPU run that is too short to correct shows the average of the last trip. */
    fun line(samples: List<Double>, gpu: Boolean): List<Double> = even(samples, gpu)
        ?: samples.indices.map { i -> samples.subList(maxOf(0, i + 1 - TRIP), minOf(samples.size, maxOf(i + 1, TRIP))).average() }

    /** The speed right now in % of the best 30 seconds so far. */
    fun now(line: List<Double>): Int = minOf(100, (100 * line.last() / best(line, WINDOW)).roundToInt())
}
