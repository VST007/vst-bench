package com.vst.bench

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class SendTest {
    private val phone = """{"brand":"samsung","model":"SM-S948B","device":"secretdevice","chip":"QTI SM8850","cores":2,"max_mhz":[3500,4600],"android":"16","build":"secretbuild","patch":"2026-12-01"}"""
    private fun heat(points: Double = 0.516, work: (Int, Int) -> Int = { mhz, i -> if (i < 60) mhz else (mhz * 0.5).toInt() }) = JSONObject()
        .put("test", "heat").put("app", "0.9.8").put("jobs", Score.JOBS_VERSION).put("time", 1798489328000).put("ended", "complete").put(POWER_MODE, "normal").put("seconds_planned", 1200)
        .put("peak", 1084).put("after", 559).put("keeps", 52).put("phone", JSONObject(phone)).put("before", JSONObject("""{"level":84,"battery_c":27.1,"charging":false,"thermal_status":0}"""))
        .put("samples", JSONArray(List(120) { i -> JSONObject().put("t", 10 * i + 10).put("score", if (i < 60) 1084 else (1084 * points).toInt()).put("thermal_status", 0).put("work_mhz", JSONArray(listOf(work(3500, i), work(4600, i)))) }))
    private val rows = Send.rows(heat(), "Samsung S26 Ultra", 11.0)

    /** The same text and the same check code are in ci/check_sent.py. */
    @Test fun everythingThatIsSent() {
        assertEquals(listOf("Phone: Samsung S26 Ultra (SM-S948B)", "Android: 16", "Chip: QTI SM8850", "Memory: 11.0 GB", "Test: CPU heat test, 20 minutes", "Peak: 1,084", "After 20 minutes: 559, keeps 52%",
            "Big cores: 4.6 → 2.3 GHz", "Small cores: 3.5 → 1.8 GHz", "Power mode: Normal (Standard)", "Battery at the start: 84%, 27.1 °C", "Heat warning from phone: None given",
            "App: VST Bench 0.9.8, CPU test version 2", "Check code: ${Send.code(rows.dropLast(1))}"), Send.text(rows).lines())
        assertFalse(Send.text(rows).contains("secret") || Send.text(rows).contains("1798489328000"))
    }

    @Test fun theCheckCodeSeesAChangedNumber() {
        assertEquals("DBC5-A38E", rows.last().second)
        assertNotEquals(rows.last().second, Send.code(rows.dropLast(1).map { it.first to it.second.replace("1,084", "1,984") }))
    }

    @Test fun theFormIsFilledIn() {
        val url = Send.form(rows)
        assertTrue(url.startsWith("https://github.com/VST007/vst-bench-phones/issues/new?template=result.yml&title=Samsung%20S26%20Ultra%20%28SM-S948B%29%2C%20CPU%20heat%20test"))
        assertEquals(Send.text(rows), URLDecoder.decode(url.substringAfter("&result="), "UTF-8"))
        assertTrue(url.length < 4000)
    }

    @Test fun noCoreSpeedsButTheReason() {
        fun speeds(r: JSONObject) = coreSpeeds(r).toMap()
        assertEquals(mapOf("Core speeds" to "Hidden by this phone"), speeds(heat { _, _ -> 0 }))
        assertEquals(mapOf("Core speeds" to "Not shown, they didn't fit the points"), speeds(heat { mhz, _ -> mhz }))
        assertEquals(mapOf("Core speeds" to "Not measured"), speeds(heat().put("samples", JSONArray())))
        assertTrue(speeds(JSONObject().put("test", "gpu")).isEmpty())
    }

    @Test fun onlyFairResultsCanBeSent() {
        assertNull(Send.problem(heat()))
        assertTrue(Send.problem(heat().put("seconds_planned", 300))!!.contains("Only 20-minute heat tests can be sent. After 5 minutes the phone"))
        assertTrue(Send.problem(heat().put("seconds_planned", 600))!!.contains("After 10 minutes the phone"))
    }

    @Test fun everyTestShowsItsLength() {
        assertEquals("20 min", testLength(heat()))
        assertEquals("5 min", testLength(heat().put("seconds_planned", 300)))
        for (test in listOf("cpu", "gpu")) assertEquals("1 min", testLength(JSONObject().put("test", test)))
    }

    @Test fun moreThatCantBeSent() {
        assertTrue(Send.problem(heat().put(POWER_MODE, "not_sure"))!!.contains("power mode"))
        assertTrue(Send.problem(heat().also { it.remove(POWER_MODE) })!!.contains("power mode"))
        assertTrue(Send.problem(heat().also { it.remove("jobs") })!!.contains("old CPU test"))
        assertTrue(Send.problem(heat().put("ended", "stopped by you"))!!.contains("finished"))
    }

    @Test fun cpuAndGpuResults() {
        val before = JSONObject("""{"level":80,"battery_c":25.0}""")
        val cpu = JSONObject().put("test", "cpu").put("app", "0.9.8").put("jobs", 2).put("ended", "complete").put(POWER_MODE, "high").put("one_core", 1241).put("all_cores", 1127).put("before", before)
        assertTrue(Send.text(Send.rows(cpu, "X", 8.0)).contains("One core: 1,241\nAll cores: 1,127\nCore speed, one core: Not measured\nPower mode: High performance"))
        val gpu = JSONObject().put("test", "gpu").put("app", "0.9.8").put("ended", "complete").put(POWER_MODE, "normal").put("gpu", 1112).put("fps", 38.87).put("before", before)
        assertTrue(Send.text(Send.rows(gpu, "X", 8.0)).contains("Score: 1,112\nFrames per second: 38.9\nPower mode: Normal"))
        assertFalse(Send.text(Send.rows(gpu, "X", 8.0)).contains("CPU test version"))
    }

    // ---- The list of phones from other people ----

    private val list = """{"format":1,"cpu_mark":"S25 Ultra, version 2","gpu_mark":"S25 Ultra","phones":[
        {"name":"Samsung S24","maker":"samsung","model":"SM-S921B","normal":{"one":{"best":815,"low":800,"people":2},"all":{"best":700,"low":690,"people":1},"cpu_heat":{"peak":800,"after":480,"people":3}}},
        {"name":"Nothing to show","maker":"x","normal":{"one":{"best":900,"low":900,"people":1}}},
        {"name":"Wrong numbers","maker":"x","normal":{"one":{"best":800,"low":900,"people":2},"cpu_heat":{"peak":100,"after":200,"people":2}}}]}"""

    @Test fun onlyScoresFromTwoPeople() {
        val phones = Community.parse(list)!!
        assertEquals(listOf("Samsung S24"), phones.map { it.name })
        val e = phones[0]
        assertEquals(By.COMMUNITY, e.by)
        assertEquals(Speed(815, "2 people, 800 to 815"), e.normal.one)
        assertNull(e.normal.all) // one person isn't enough
        assertEquals(Kept(800, 480, 60), e.normal.cpuHeat)
        assertEquals(815, Kind.ONE.speed(e, true)!!.best) // Standard is the fastest mode of a Samsung
    }

    @Test fun aBadListIsNeverUsed() {
        for (bad in listOf("", "<html>", "{}", list.replace("\"format\":1", "\"format\":2"))) assertNull(Community.parse(bad))
        assertTrue(Community.parse(list.replace("version 2", "version 3"))!!.isEmpty()) // CPU scores for another 1,000 mark
        assertEquals(0, Community.parse("""{"format":1,"phones":[]}""")!!.size)
    }

    @Test fun newestVersionFirst() =
        assertEquals(listOf("1.0.0", "0.10.0", "0.9.8", "0.9.7"), versions(listOf("0.9.7.md", "images", "1.0.0.md", "0.10.0.md", "licenses", "0.9.8.md", "readme.md")))
}
