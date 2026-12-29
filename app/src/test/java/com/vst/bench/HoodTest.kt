package com.vst.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HoodTest {
    private fun run(maker: String, mhz: Int, model: String = "X", time: Long = 1) = JSONObject("""{"test":"cpu","jobs":${Score.JOBS_VERSION},"time":$time,"ended":"complete",
        "phone":{"brand":"$maker","model":"$model","battery_saver":false,"max_mhz":[3628,4608]},"one_core_ran":[{"job":"Math","cores":[{"core":1,"seen":100,"mhz":$mhz}]}]}""")

    @Test fun suggestionFollowsTheCoreSpeed() {
        fun both(maker: String) = listOf(suggest(run(maker, 2880)), suggest(run(maker, 4500)))
        assertEquals(listOf(Mode.LIGHT, Mode.NORMAL), both("samsung"))
        assertEquals(listOf(Mode.NORMAL, Mode.HIGH), both("OPPO"))
        assertEquals(listOf(Mode.NORMAL, Mode.HIGH), both("Xiaomi"))
        assertEquals(listOf(null, null), both("Sony"))
        assertEquals(listOf(null, null), both("Google"))
        assertNull(suggest(JSONObject("""{"test":"gpu","phone":{"brand":"OPPO"}}""")))
    }

    @Test fun adviceOnlyWhenACoreWasHeldBack() {
        assertNull(advice(run("OPPO", 4500)))
        assertTrue(advice(run("OPPO", 2880))!!.text.contains("High performance mode in Battery"))
        assertTrue(advice(run("Xiaomi", 2880))!!.text.contains("Ultimate mode in Battery"))
        assertTrue(advice(run("samsung", 2880))!!.text.contains("Standard instead of Light in Settings > Device care > Performance"))
        assertTrue(advice(run("Sony", 2880))!!.text.contains("the highest performance mode"))
        // Already in the fastest mode, or no modes at all: a power mode can't help.
        assertFalse(advice(run("OPPO", 2880).put(POWER_MODE, "high"))!!.settings)
        assertFalse(advice(run("samsung", 2880).put(POWER_MODE, "normal"))!!.settings)
        assertFalse(advice(run("Google", 2880, "Pixel 10 Pro"))!!.settings)
    }

    @Test fun heldBackIsUnder80Percent() {
        // The OPPO on 27 Dec 2026: 85% in High performance mode, 54% in Balanced.
        assertEquals(Mode.HIGH, suggest(run("OPPO", 3917)))
        assertNull(advice(run("OPPO", 3917)))
        assertEquals(Mode.NORMAL, suggest(run("OPPO", 2488)))
        assertEquals(listOf(true, false), listOf(3680, 3690).map { coreSpeed(run("OPPO", it))!!.held })
    }

    @Test fun oldJobsKeepTheirOldMark() {
        val old = JSONObject().put("test", "cpu").put("one_core_rates", org.json.JSONArray(Score.OLD_ONE_CORE.toList())).put("all_cores_rates", org.json.JSONArray(Score.OLD_ALL_CORES.toList()))
        assertEquals(Triple("Encrypt", "1,000", "1,000"), underTheHood(old).jobs[2])
    }

    @Test fun theTipKnowsThePhone() {
        assertNull(tip(brandOf("Google", "Pixel 10 Pro")))
        assertTrue(tip(brandOf("OPPO", "CPH"))!!.contains("High performance mode"))
        assertTrue(tip(brandOf("Xiaomi", "2"))!!.contains("Ultimate mode"))
        assertTrue(tip(brandOf("samsung", "SM"))!!.contains("Light mode is off"))
        assertTrue(tip(brandOf("Sony", "XQ"))!!.contains("if your phone has one"))
    }

    @Test fun knownModesOfOldRuns() {
        fun old(maker: String, time: Long = 1, one: Int = 700, all: Int = 900, app: String = "0.9.0", model: String = "X") =
            mode(run(maker, 4500, model, time).put("app", app).put("one_core", one).put("all_cores", all))
        // Three runs of the Redmi on 27 Dec 2026.
        for (t in listOf(1798325910000, 1798326060000, 1798366739000)) assertEquals(Mode.HIGH, old("Xiaomi", t, app = "0.6.4"))
        assertEquals(Mode.NORMAL, old("Xiaomi", 1798325940000))
        assertEquals(Mode.NORMAL, old("samsung", 1798325910000))
        for (t in Phones.HIGH_PERFORMANCE) assertEquals(Mode.HIGH, old("OPPO", t))
        assertEquals(Mode.HIGH, old("OPPO", one = 1110, all = 982))
        assertEquals(Mode.HIGH, old("Xiaomi", one = 1036, all = 939))
        assertEquals(Mode.LIGHT, old("samsung", one = 836, all = 1024))
        assertEquals(Mode.NORMAL, old("samsung", one = 1114, all = 1052))
        for (app in listOf("0.3", "0.6.5", "0.9")) assertEquals(Mode.NORMAL, old("OPPO", app = app))
        // From 0.9.5 on the app asks, so nothing is assumed. The same for a phone that isn't one of these.
        for (app in listOf("0.9.5", "0.10", "1.0", "")) assertNull(old("OPPO", app = app))
        assertNull(old("Sony"))
        assertEquals(Mode.LIGHT, mode(run("OPPO", 4500).put("app", "0.9.0").put(POWER_MODE, "light"))) // the user's answer wins
        assertEquals(Mode.NORMAL, mode(run("Google", 4500, "Pixel 10 Pro")))
    }

    @Test fun changingOneResultLeavesTheRestAlone() {
        val lines = listOf("""{"time":1,"a":1.50}""", "half a li", """{"time":2}""")
        val now = changeLines(lines, setOf(2L), POWER_MODE, "light")
        assertEquals(lines.take(2), now.take(2))
        assertEquals(Mode.LIGHT, mode(JSONObject(now[2])))
        assertFalse(JSONObject(changeLines(now, setOf(2L), POWER_MODE, null)[2]).has(POWER_MODE))
    }

    @Test fun manyResultsCanChangeAtOnce() {
        val now = changeLines(listOf("""{"time":1}""", """{"time":2,"power_mode":"light"}""", """{"time":3}"""), setOf(1L, 3L), POWER_MODE, "normal")
        assertEquals(listOf(Mode.NORMAL, Mode.LIGHT, Mode.NORMAL), now.map { mode(JSONObject(it)) })
    }

    @Test fun underTheHoodOfACpuTest() {
        val r = run("OPPO", 2304)
            .put("one_core_rates", org.json.JSONArray(Score.ONE_CORE.map { it / 2 })).put("all_cores_rates", org.json.JSONArray(Score.ALL_CORES.toList()))
            .put("before", JSONObject("""{"level":80,"headroom":0.5}""")).put("after_test", JSONObject("""{"level":78,"headroom":0.999}"""))
        val hood = underTheHood(r)
        assertEquals(listOf("Core speed" to "2.3 of 4.6 GHz (50%)", "Heat limit" to "Got to 0.99 of 1.00", "Battery used" to "2% (80 → 78%)"), hood.rows)
        assertEquals(Triple("Compress", "500", "1,000"), hood.jobs[0])
        assertEquals(4, hood.jobs.size)
        assertTrue(underTheHood(JSONObject("""{"test":"cpu"}""")).let { it.rows.isEmpty() && it.jobs.isEmpty() })
    }

    /** Ten samples: five at full speed, then five with every group at its own [share] and the points at [points]. */
    private fun heatRun(top: List<Int>, share: List<Double>, points: Double, key: String = "work_mhz"): JSONObject {
        fun sample(i: Int) = JSONObject().put("t", i * 10 + 10).put("level", 80 - i).put("headroom", if (i < 5) 0.8 else 1.1)
            .put("score", if (i < 5) 1000 else (1000 * points).toInt())
            .put(key, org.json.JSONArray(top.mapIndexed { c, mhz -> (if (i < 5) mhz * 1.0 else mhz * share[c]).toInt() }))
            .put("rates", org.json.JSONArray(Score.ALL_CORES.map { if (i < 5) it else it * points }))
        return JSONObject().put("test", "heat").put("jobs", Score.JOBS_VERSION).put("phone", JSONObject().put("max_mhz", org.json.JSONArray(top)))
            .put("before", JSONObject().put("level", 80)).put("samples", org.json.JSONArray(List(10, ::sample)))
    }
    private fun speeds(r: JSONObject) = underTheHood(r).rows.filter { it.first in CORE_GROUPS }

    @Test fun underTheHoodOfAHeatTest() {
        val hood = underTheHood(heatRun(listOf(3500, 4600), listOf(0.5, 0.5), 0.5))
        assertEquals(listOf("Big cores" to "4.6 → 2.3 GHz", "Small cores" to "3.5 → 1.8 GHz", "Heat limit" to "Reached at 1:00, highest 1.10", "Battery used" to "9% (80 → 71%)"), hood.rows)
        assertEquals(Triple("Math", "1,000", "500"), hood.jobs[3])
    }

    @Test fun everyKindOfCoreHasItsOwnSpeed() {
        val pixel = List(2) { 2200 } + List(5) { 3000 } + 3800
        assertEquals(listOf("Big cores" to "3.8 → 1.9 GHz", "Middle cores" to "3.0 → 1.8 GHz", "Small cores" to "2.2 → 1.8 GHz"),
            speeds(heatRun(pixel, listOf(0.8, 0.8, 0.6, 0.6, 0.6, 0.6, 0.6, 0.5), 0.62)))
        // Speeds that are visible on a phone that hides which core is which.
        assertEquals(listOf("Core speed, all cores" to "3.0 → 1.5 GHz"), speeds(heatRun(listOf(3000, 3000), listOf(0.5, 0.5), 0.5).put("phone", JSONObject())))
    }

    @Test fun aSpeedThatCannotBeTrueIsNotShown() {
        val top = listOf(3500, 4600)
        assertTrue(speeds(heatRun(top, listOf(1.0, 1.0), 0.62)).isEmpty()) // says it didn't slow down, but the points fell
        assertTrue(speeds(heatRun(top, listOf(0.5, 0.5), 0.9)).isEmpty())
        assertTrue(speeds(heatRun(top, listOf(0.79, 0.79), 0.69)).isEmpty()) // the OPPO with 0.9.6
        assertEquals(2, speeds(heatRun(top, listOf(0.48, 0.48), 0.52)).size)
        assertEquals(2, speeds(heatRun(top, listOf(0.43, 0.43), 0.528)).size) // the S25 Ultra with 0.9.7: the points fell 0.098 less
        assertTrue(speeds(heatRun(top, listOf(0.43, 0.43), 0.56)).isEmpty())
        assertTrue(speeds(heatRun(top, listOf(0.6, 0.6), 0.51)).isEmpty()) // the points fell 0.09 more: still too much
        assertTrue(speeds(heatRun(top, listOf(0.5, 0.5), 0.5, key = "mhz")).isEmpty()) // 0.9.6 and older: read while the cores rested
        assertTrue(speeds(heatRun(listOf(0, 0), listOf(0.5, 0.5), 0.5)).isEmpty()) // hidden by the phone
    }

    @Test fun deletingOneResultLeavesTheRestAlone() {
        val lines = listOf("""{"time":1,"a":1.50}""", "half a li", """{ "time":2}""", """{"time":3}""")
        assertEquals(lines - lines[2], withoutResult(lines, 2))
        assertEquals(lines, withoutResult(lines, 9))
    }

    @Test fun runsAreMeasuredAgainstTheFirst() {
        assertEquals("9% slower", against(1005, 913, false))
        assertEquals("10% faster", against(1000, 1100, false))
        assertEquals("Same speed", against(1000, 1001, false))
        assertEquals("7 points less", against(61, 54, true))
        assertEquals("1 point more", against(61, 62, true))
    }
}
