package com.vst.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareTest {
    private fun cpu(time: Long, one: Int, all: Int, ended: String = "complete") =
        JSONObject().put("test", "cpu").put("time", time).put("one_core", one).put("all_cores", all).put("ended", ended).put("jobs", Score.JOBS_VERSION)
    private fun heat(time: Long, battery: Double, keeps: Int, planned: Int = 1200) = JSONObject().put("test", "heat").put("time", time).put("jobs", Score.JOBS_VERSION)
        .put("seconds_planned", planned).put("before", JSONObject().put("battery_c", battery)).put("peak", 1000).put("after", keeps * 10).put("keeps", keeps).put("ended", "complete")

    @Test fun testedPhonesUseTheMarkOfToday() = assertEquals(Score.REFERENCE, Phones.MARK)

    @Test fun testedHeatNumbersFitTogether() = Phones.TESTED.flatMap { listOf(it.normal, it.high) }.flatMap { listOfNotNull(it.cpuHeat, it.gpuHeat) }.forEach { k ->
        if (k.keeps == null) assertTrue(k.stopped != null && k.after == null)
        else assertTrue("$k", kotlin.math.abs(100.0 * k.after!! / k.peak - k.keeps!!) <= 0.6)
    }

    /** The CPU numbers that the user approved on 28 Dec 2026: one core, all cores, and kept, peak, after. */
    @Test fun testedCpuNumbers() {
        fun row(s: Scores) = listOf(s.one!!.best, s.all!!.best, s.cpuHeat!!.keeps, s.cpuHeat!!.peak, s.cpuHeat!!.after)
        val phones = Phones.TESTED.associateBy { it.name }
        assertEquals(listOf(1122, 1065, 52, 1084, 559), row(phones["Samsung S26 Ultra"]!!.normal))
        assertEquals(listOf(1004, 1006, 53, 1034, 546), row(phones["Samsung S25 Ultra"]!!.normal))
        assertEquals(listOf(714, 950, 54, 949, 513), row(phones["Redmi K100 Pro Max"]!!.normal))
        assertEquals(listOf(731, 890, 69, 886, 612), row(phones["OPPO Find X10 Pro Max"]!!.normal))
        assertEquals(listOf(945, 812, 62, 806, 501), row(phones["Pixel 10 Pro"]!!.normal))
        assertEquals(listOf(1241, 1127, 52, 1108, 578), row(phones["OPPO Find X10 Pro Max"]!!.scores(true)))
        assertEquals(listOf(1076, 1011, 53, 1012, 538), row(phones["Redmi K100 Pro Max"]!!.scores(true)))
        for (e in Phones.TESTED) if (e.brand.fastest == Mode.NORMAL) assertEquals(e.normal, e.scores(true))
        else assertTrue(e.scores(true).gpu == null && e.scores(true).gpuHeat == null)
    }

    @Test fun onlyPhonesWithOldResultsReadAboutTheOldTest() {
        val new = cpu(2, 700, 700).mode(Mode.NORMAL)
        assertFalse(modeNote(own("Phone", listOf(new)), Kind.ONE, false).contains("CPU test is new"))
        assertFalse(modeNote(own("Phone", listOf()), Kind.ONE, true).contains("CPU test is new"))
        assertTrue(modeNote(own("Phone", listOf(new, cpu(1, 1, 1).also { it.remove("jobs") })), Kind.ONE, false).contains("CPU test is new"))
    }

    private fun JSONObject.mode(m: Mode) = put(POWER_MODE, m.key)

    @Test fun ownScoreIsTheBestNormalRun() {
        val runs = listOf(
            cpu(1, 912, 1004).mode(Mode.NORMAL), cpu(2, 508, 685).mode(Mode.NORMAL), cpu(3, 2000, 2000, "stopped by you").mode(Mode.NORMAL),
            cpu(4, 1145, 1014).mode(Mode.HIGH), cpu(5, 400, 500).mode(Mode.LIGHT), cpu(6, 3000, 3000).mode(Mode.UNSURE), cpu(7, 3000, 3000),
        )
        val you = own("Phone", runs)
        assertEquals(Speed(912, "2 runs, 508 to 912"), you.normal.one)
        assertEquals("1,145", you.highText[Kind.ONE])
        assertEquals(Speed(1145, "1 run"), you.high.one)
        assertEquals("400", you.lightText[Kind.ONE])
        assertTrue(you.unsure[Kind.ALL]!!.startsWith("2 runs aren't counted"))
        assertNull(you.normal.gpu)
        // One picked run never moves to the main score of another mode.
        assertEquals(508, own("Phone", runs, runs[1]).normal.one!!.best)
        val high = own("Phone", runs, runs[3])
        assertEquals(912, high.normal.one!!.best)
        assertTrue(high.high.one!!.note.startsWith("Your run of"))
        assertTrue(high.highText[Kind.ONE]!!.startsWith("1,145, your run of"))
        val unsure = own("Phone", runs, runs[6])
        assertEquals(912, unsure.normal.one!!.best)
        assertTrue(unsure.unsure[Kind.ONE]!!.startsWith("Not compared: 3,000"))
    }

    @Test fun normalIsOnlySaidWhenItIsTrue() {
        val high = own("Phone", listOf(cpu(1, 900, 900).mode(Mode.HIGH)))
        assertNull(high.normal.one)
        assertTrue(modeNote(high, Kind.ONE, false).startsWith("Tested phones"))
        assertTrue(modeNote(own("Phone", listOf(cpu(1, 900, 900).mode(Mode.NORMAL))), Kind.ONE, false).startsWith("All phones"))
    }

    @Test fun oldCpuTestsAreNeverMixedIn() {
        val old = cpu(1, 5000, 5000).mode(Mode.NORMAL).also { it.remove("jobs") }
        assertFalse(comparable(old))
        assertNull(own("Phone", listOf(old)).normal.one)
        assertEquals(700, own("Phone", listOf(old, cpu(2, 700, 700).mode(Mode.NORMAL))).normal.one!!.best)
        assertTrue(group(old) != group(cpu(2, 1, 1)))
        assertTrue(comparable(JSONObject().put("test", "gpu").put("gpu", 1).put("ended", "complete")))
    }

    @Test fun fastestModeOfEveryPhone() {
        fun both(brand: Brand) = Entry("X", By.VST, brand, Scores(one = Speed(500, "")), Scores(one = Speed(900, ""))).let { listOf(Kind.ONE.speed(it, false)!!.best, Kind.ONE.speed(it, true)!!.best) }
        assertEquals(listOf(500, 900), both(Brand.OPPO))
        assertEquals(listOf(500, 900), both(Brand.XIAOMI))
        assertEquals(listOf(500, 500), both(Brand.SAMSUNG)) // Standard is its fastest
        assertEquals(listOf(500, 500), both(Brand.PIXEL))
    }

    @Test fun aNormalScoreIsNeverFilledIn() {
        val normal = Entry("X", By.VST, Brand.OPPO, Scores(gpu = Speed(1531, "")))
        assertNull(Kind.GPU.speed(normal, true))
        assertFalse(Kind.GPU.has(normal, true))
        assertTrue(Kind.GPU.others(normal, true).isEmpty())
        val pixel = Phones.TESTED.last()
        assertNull(better(normal, pixel, Kind.GPU, true))
        assertEquals(listOf(pixel, normal), ranked(listOf(normal, pixel), Kind.GPU, true)) // not tested comes last
    }

    @Test fun ownHeatRunIsTheCoolestFullOne() {
        val runs = listOf(heat(1, 30.0, 50), heat(2, 24.0, 60), heat(3, 20.0, 90, planned = 300)).onEach { it.mode(Mode.NORMAL) }
        assertEquals(60, own("Phone", runs).normal.cpuHeat!!.keeps)
        assertNull(own("Phone", runs.takeLast(1)).normal.cpuHeat)
    }

    @Test fun heatWarningSaysWhen() {
        fun at(t: Int, status: Int) = JSONObject().put("t", t).put("thermal_status", status)
        val run = JSONObject().put("before", at(0, 0)).put("samples", org.json.JSONArray(listOf(at(10, 1), at(1189, 3), at(1199, 3))))
        assertEquals("Severe at 19:49", heatWarning(run))
        assertEquals("None given", heatWarning(JSONObject().put("before", at(0, 0))))
        assertNull(heatWarning(JSONObject()))
        assertEquals(0 to "Light, 0:10", firstWarning(run)) // the first one, not the worst one
        assertNull(firstWarning(JSONObject().put("samples", org.json.JSONArray(listOf(at(10, 0))))))
    }

    @Test fun theOwnScoreSaysWhenItWasHeldBack() {
        fun run(time: Long, one: Int, mhz: Int, battery: Double = 28.0) = cpu(time, one, 1000).mode(Mode.HIGH).put("phone", JSONObject("""{"brand":"motorola","max_mhz":[3600,5000],"battery_saver":false}"""))
            .put("before", JSONObject().put("battery_c", battery).put("level", 80)).put("one_core_ran", org.json.JSONArray("""[{"cores":[{"core":1,"seen":9,"mhz":$mhz}]}]"""))
        fun held(vararg runs: JSONObject) = heldPercent(own("Phone", runs.toList()), Kind.ONE, true)
        assertEquals(71, held(run(1, 886, 3570)))
        assertNull(held(run(1, 886, 3570), run(2, 1200, 4900))) // the best run counts
        assertNull(held(run(1, 886, 3570, battery = 36.0))) // warm: maybe not the phone
        assertEquals(71, heldPercent(own("Phone", listOf(run(1, 886, 3570), run(2, 1200, 4900)), run(1, 886, 3570)), Kind.ONE, true))
        assertNull(heldPercent(own("Phone", listOf(run(1, 886, 3570))), Kind.ALL, true))
    }

    /** The Signature 27 with 1,089 next to the S25 Ultra's 1,006. */
    @Test fun allCoresNextToTheS25Ultra() {
        assertEquals("8% faster than the Samsung S25 Ultra", fasterThanMark(cpu(1, 886, 1089)))
        for (same in listOf(804, 1006, 1020)) assertNull(fasterThanMark(cpu(1, 886, same)))
        assertEquals("2% faster than the Samsung S25 Ultra", fasterThanMark(cpu(1, 886, 1030)))
        assertNull(fasterThanMark(cpu(1, 886, 1089).also { it.remove("jobs") }))
    }

    @Test fun theListSaysItsAge() {
        fun at(text: String) = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").parse(text)!!.time
        val now = at("2027-01-01 11:48")
        assertEquals(listOf("today, 02:40", "yesterday, 23:59", "30 Dec, 08:05"), listOf("2027-01-01 02:40", "2026-12-31 23:59", "2026-12-30 08:05").map { listTime(at(it), now) })
    }

    @Test fun aStoppedRunComesLastAndNeverWins() {
        val order = ranked(Phones.TESTED, Kind.GPU_HEAT, false)
        assertEquals("Pixel 10 Pro", order.first().name)
        assertEquals("OPPO Find X10 Pro Max", order.last().name)
        assertNull(better(order.first(), order.last(), Kind.GPU_HEAT, false))
        assertEquals(0, better(order[0], order[1], Kind.GPU_HEAT, false))
        assertNull(better(Phones.TESTED[1], Phones.TESTED[2], Kind.GPU, false)) // 1,006 and 1,009 is the same
    }
}
