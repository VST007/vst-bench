package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreTest {
    @Test fun referencePhoneGets1000() = assertEquals(1000.0, Score.of(Score.ONE_CORE, Score.ONE_CORE), 0.001)

    @Test fun twiceAsFastGetsDouble() =
        assertEquals(2000.0, Score.of(Score.ALL_CORES.map { it * 2 }.toDoubleArray(), Score.ALL_CORES), 0.001)

    @Test fun everyJobCountsTheSame() {
        val scores = Score.JOBS.indices.map { job ->
            Score.of(Score.ONE_CORE.copyOf().also { it[job] *= 2.0 }, Score.ONE_CORE)
        }
        scores.forEach { assertEquals(scores[0], it, 0.001) }
    }

    @Test fun heatRun() {
        val samples = List(20) { 1000.0 } + List(100) { 640.0 }
        assertEquals(Score.Heat(1000, 640, 64, 700, 64, 20), Score.heat(samples))
    }

    @Test fun oneLuckySampleIsNotThePeak() {
        val samples = List(120) { if (it == 5) 1300.0 else 1000.0 }
        assertEquals(Score.Heat(1100, 1000, 91, 1003, 91, null), Score.heat(samples))
    }

    // The real GPU heat run of the Redmi (25 Dec 2026), in frames per second.
    private val redmi = listOf(
        34.56, 36.71, 35.24, 36.09, 34.39, 34.4, 33.88, 34.07, 34.56, 36.66, 35.31, 36.1, 34.4, 34.36, 33.89, 34.13,
        34.33, 35.91, 34.36, 35.01, 33.37, 33.31, 32.74, 32.94, 33.1, 34.95, 33.66, 34.34, 32.52, 32.32, 31.85, 32.07,
        32.49, 34.11, 32.97, 33.38, 31.94, 31.83, 31.3, 31.59, 32.07, 33.53, 32.37, 32.65, 31.34, 30.96, 30.24, 30.92,
        31.58, 32.36, 27.12, 27.47, 26.31, 26.22, 25.91, 26.1, 26.69, 28.05, 27.18, 27.42, 26.31, 26.17, 25.92, 26.11,
        26.76, 28.04, 27.22, 27.34, 26.29, 26.14, 25.91, 26.09, 26.83, 27.97, 27.22, 27.28, 26.33, 26.18, 25.91, 26.12,
        26.86, 27.95, 27.27, 27.26, 26.31, 26.16, 25.91, 26.1, 26.9, 27.89, 27.3, 27.16, 26.3, 26.18, 25.92, 26.09,
        26.95, 27.91, 27.33, 27.12, 26.3, 26.15, 25.9, 26.09, 27.0, 27.9, 27.33, 27.09, 26.33, 26.13, 25.9, 26.09,
        27.03, 27.86, 27.37, 27.09, 26.3, 26.12, 25.93,
    ).map { Score.of(doubleArrayOf(it), Score.GPU) }

    @Test fun theCameraDoesNotChangeTheGpuResult() {
        val h = Score.heat(redmi, true)!!
        assertEquals(77.0, h.keeps.toDouble(), 1.0)
        assertEquals(76.0, h.lowest!!.toDouble(), 1.0)
        assertEquals(48, h.throttles)
        // The first two camera trips were equally fast (raw: 8% apart), so the line must be nearly flat there.
        val line = Score.line(redmi, true).take(16)
        assertEquals(1.0, line.max() / line.min(), 0.025)
        assertEquals(redmi.size, Score.line(redmi, true).size)
    }

    // The camera views as the Redmi draws them: how fast each one is.
    private val views = listOf(1.002, 1.047, 1.018, 1.026, 0.984, 0.979, 0.970, 0.977)
    private fun run(samples: Int, speed: (Double) -> Double) = List(samples) { 1400 * views[it % 8] * speed(it * 10 + 5.0) }

    @Test fun aFastDropIsNotHidden() {
        // Loses 23% in the first minute. The best 30 seconds are already 5.75% under the start, so it keeps 0.77 / 0.9425 = 82%.
        for (n in listOf(30, 60, 120)) {
            val h = Score.heat(run(n) { t -> maxOf(0.77, 1 - 0.23 * t / 60) }, true)!!
            assertEquals("$n samples", 81.7, h.keeps.toDouble(), 1.0)
            assertTrue("$n samples: ${h.throttles}", h.throttles in 3..5)
        }
    }

    @Test fun aHeavyViewIsNotThrottling() {
        for (n in listOf(30, 60, 120)) assertEquals(Score.Heat(1400, 1400, 100, 1400, 100, null), Score.heat(run(n) { 1.0 }, true))
    }

    @Test fun shortGpuRunInventsNothing() {
        val h = Score.heat(run(20) { 1.0 }, true)!!
        assertNull(Score.views(run(20) { 1.0 }))
        assertNull(h.lowest)
        assertNull(h.throttles)
        assertEquals(20, Score.line(run(20) { 1.0 }, true).size)
    }

    @Test fun throttlingCountsFromTheFirstDrop() {
        fun after(slow: (Int) -> Boolean) = Score.heat(List(120) { if (slow(it)) 700.0 else 1000.0 })!!.throttles
        assertEquals(40, after { it in 40..60 }) // also when it recovers later
        assertEquals(4, after { it in 4..50 || it > 60 }) // the OPPO in High performance: 0:40, and not the last recovery at 10:10
        assertEquals(50, after { it == 10 || it in 20..21 || it >= 50 }) // under 30 seconds in a row is only a dip
        assertEquals(117, after { it >= 117 })
        assertNull(after { it >= 118 })
    }

    @Test fun theFinalMark() {
        assertEquals(listOf(1214.1979766604916, 478.3596235776123, 7591.9422723893495, 4082.522815823644), Score.ONE_CORE.toList())
        assertEquals(listOf(6027.539917282143, 1988.3832606322617, 41282.65411933936, 15698.645790429227), Score.ALL_CORES.toList())
        assertEquals(2, Score.JOBS_VERSION)
        assertEquals("1,000 = Samsung S25 Ultra", "1,000 = " + markOf(org.json.JSONObject().put("test", "cpu").put("jobs", 2)))
    }

    // The real GPU heat run of the OPPO Find X10 Pro Max (26 Dec 2026): held at 40 frames per second, later jumping between 40 and 27.
    private val oppo = listOf(
        54.77, 57.04, 53.59, 51.41, 47.63, 42.87, 39.46, 40.28, 39.84, 49.78, 46.76, 40.26, 39.03, 40.14, 39.45, 40.27,
        39.84, 41.28, 39.81, 40.20, 39.06, 40.00, 39.43, 40.24, 39.93, 41.25, 39.88, 40.20, 38.99, 40.19, 39.59, 40.42,
        39.95, 41.19, 39.89, 40.14, 39.21, 40.21, 39.64, 39.26, 27.45, 28.49, 35.31, 40.16, 39.08, 40.17, 39.61, 38.05,
        27.53, 28.44, 36.38, 40.12, 39.06, 40.02, 36.26, 27.65, 27.62, 32.23, 39.93, 40.01, 39.25, 40.02, 39.57, 29.40,
        27.82, 28.39, 32.83, 39.93, 39.22, 40.01, 27.74, 27.86, 27.67, 34.57, 40.01, 39.96, 39.26, 39.25, 27.47, 27.70,
        27.72, 28.22, 28.92, 39.99, 39.25, 39.93, 37.52, 27.72, 27.75, 28.27, 30.27, 39.93, 39.19, 39.89, 30.22, 27.78,
        27.74, 28.30, 27.48, 27.26, 31.14, 39.92, 39.69,
    ).map { Score.of(doubleArrayOf(it), Score.GPU) }

    @Test fun jumpingSpeedsAreNotHeavyViews() {
        val line = Score.line(oppo, true)
        val held = line.subList(12, 38)
        assertEquals(1.0, held.max() / held.min(), 0.02)
        val h = Score.heat(oppo, true)!!
        assertEquals(1565.0, h.peak.toDouble(), 10.0)
        assertEquals(50.0, h.lowest!!.toDouble(), 1.0)
        assertEquals(4, h.throttles)
    }

    @Test fun jumpsInStepWithTheCameraAreNotCorrected() =
        assertNull(Score.views(run(120) { t -> if ((t / 40).toInt() % 2 == 0) 1.0 else 0.8 }))

    @Test fun steadyPhoneKeepsEverything() = assertEquals(100, Score.heat(List(120) { 900.0 })!!.keeps)

    @Test fun tooShort() = assertNull(Score.heat(listOf(1.0, 2.0)))
}
