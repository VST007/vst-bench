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

private const val NUMBER = "7K4M-92QX"

class SendTest {
    private val phone = """{"brand":"samsung","model":"SM-S948B","device":"secretdevice","chip":"QTI SM8850","cores":2,"max_mhz":[3500,4600],"android":"16","build":"BP4A.251205.006.S948BXXU1AZA1","battery_saver":false,"patch":"2026-12-01"}"""
    private fun heat(points: Double = 0.516, work: (Int, Int) -> Int = { mhz, i -> if (i < 60) mhz else (mhz * 0.5).toInt() }) = JSONObject()
        .put("test", "heat").put("app", "0.9.10").put("jobs", Score.JOBS_VERSION).put("time", 1798489328000).put("ended", "complete").put(POWER_MODE, "normal").put("seconds_planned", 1200)
        .put("peak", 1084).put("after", 559).put("keeps", 52).put(CASE, "off").put(PLACE, "table").put("after_test", JSONObject("""{"battery_c":38.8}""")).put("phone", JSONObject(phone)).put("before", JSONObject("""{"level":84,"battery_c":27.1,"charging":false,"thermal_status":0}"""))
        .put("samples", JSONArray(List(120) { i -> JSONObject().put("t", 10 * i + 10).put("score", if (i < 60) 1084 else (1084 * points).toInt()).put("thermal_status", 0).put("work_mhz", JSONArray(listOf(work(3500, i), work(4600, i)))) }))
    private val rows = Send.rows(heat(), "Samsung S26 Ultra", 11.0, NUMBER)

    /** The same files are read by ci/check_sent.py and by the test of the helper. */
    private fun same(file: String, rows: List<Pair<String, String>>) = assertEquals(java.io.File("../ci/sent/$file.txt").readText().trim(), Send.text(rows))

    @Test fun everythingThatIsSent() {
        same("heat", rows)
        assertFalse(Send.text(rows).contains("secret") || Send.text(rows).contains("1798489328000"))
        // The second run of the Galaxy S25 from GitHub (issue 3), as version 0.9.10 would send it.
        val before = JSONObject("""{"level":49,"battery_c":32.4,"thermal_status":1}""")
        val cpu = JSONObject().put("test", "cpu").put("app", "0.9.10").put("jobs", 2).put("ended", "complete").put(POWER_MODE, "normal").put("one_core", 975).put("all_cores", 946).put("before", before)
            .put("after_test", JSONObject("""{"battery_c":33.0,"thermal_status":1}""")).put("phone", JSONObject(phone).put("model", "SM-S931B").put("chip", "QTI SM8750").put("android", "17").put("max_mhz", JSONArray(listOf(3500, 4470))))
            .put("one_core_ran", JSONArray("""[{"job":"Math","cores":[{"core":1,"seen":100,"mhz":4470}]}]"""))
        same("cpu", Send.rows(cpu, "Samsung S25", 10.9, NUMBER))
        same("gpu", Send.rows(JSONObject().put("test", "gpu").put("app", "0.9.10").put("ended", "complete").put(POWER_MODE, "high").put("gpu", 1006).put("fps", 35.17).put("before", JSONObject("""{"level":86,"battery_c":29.5}"""))
            .put("phone", JSONObject().put("brand", "Xiaomi").put("model", "26077PC53G").put("battery_saver", true)), "POCO F9 Ultra", 15.0, NUMBER))
    }

    @Test fun theCheckCodeSeesAChangedNumber() =
        assertNotEquals(rows.last().second, Send.code(rows.dropLast(1).map { it.first to it.second.replace("1,084", "1,984") }))

    @Test fun oneScoreForEveryMinute() {
        val minutes = rows.first { it.first == "Score per minute" }.second.split(" ")
        assertEquals(20, minutes.size)
        assertEquals(listOf("1084", "559"), listOf(minutes.first(), minutes.last()))
        // Samples that take a bit longer than 10 seconds: still 20 minutes, the last one with what is left.
        val slowSamples = heat().also { r -> val s = r.getJSONArray("samples"); for (i in 0 until s.length()) s.getJSONObject(i).put("t", (10.05 * (i + 1)).toInt()) }
        assertEquals(20, Send.rows(slowSamples, "X", 8.0, NUMBER).first { it.first == "Score per minute" }.second.split(" ").size)
    }

    @Test fun caseAndPlaceOnlyForHeatTests() {
        assertFalse(Send.asksPlace(heat()))
        assertTrue(Send.asksPlace(heat().put(PLACE, "")) && Send.asksPlace(heat().also { it.remove(CASE) }))
        assertFalse(Send.asksPlace(JSONObject().put("test", "cpu")))
        assertEquals("Case: On\nPlace: Somewhere else", Send.text(Send.rows(heat().put(CASE, "on").put(PLACE, "other"), "X", 8.0, NUMBER)).lines().filter { it.startsWith("Case") || it.startsWith("Place") }.joinToString("\n"))
    }

    /** From 0.9.11 on a heat test asks before the start. Older ones have no ticks and are asked when they are sent. */
    @Test fun aHeatTestNeedsBothTicksAndNoCharger() {
        fun ready(caseOff: Boolean, table: Boolean, charging: Boolean = false) = heat().also { r ->
            r.remove(CASE); r.remove(PLACE)
            for ((key, value) in Ready.answers(caseOff, table)) r.put(key, value)
            r.getJSONObject("before").put("charging", charging)
        }
        assertNull(Send.problem(ready(true, true)))
        assertFalse(Send.asksPlace(ready(true, true))) // not asked twice
        assertEquals(rows, Send.rows(ready(true, true), "Samsung S26 Ultra", 11.0, NUMBER)) // no new line: the helper would refuse it
        for (r in listOf(ready(false, true), ready(true, false), ready(false, false), ready(true, true, charging = true))) assertTrue(Send.problem(r)!!.startsWith("This result is only for you."))
        assertEquals(false to true, ready(false, true).run { getBoolean(Ready.CASE_OFF) to getBoolean(Ready.ON_TABLE) })
        assertFalse(ready(false, true).has(CASE))
        assertNull(Send.problem(heat()))
        assertNull(Send.problem(heat().also { it.getJSONObject("before").put("charging", true) }))
    }

    @Test fun theAppNumberIsRandom() {
        val many = List(200) { Send.newNumber() }
        assertTrue(many.all { it.matches(Regex("[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}")) } && many.toSet().size == 200)
    }

    @Test fun whatTheHelperAnswers() {
        val url = "https://github.com/VST007/vst-bench-phones/issues/12"
        assertEquals(Send.Outcome(Send.End.SENT, url), Send.outcome(200, """{"ok":true,"url":"$url"}"""))
        assertEquals(Send.Outcome(Send.End.SENT, ""), Send.outcome(200, """{"ok":true,"url":"https://example.org/"}"""))
        assertEquals(listOf(Send.End.UNSURE, Send.End.UNSURE, Send.End.LIMIT, Send.End.REFUSED, Send.End.UNSURE),
            listOf(200 to "<html>", 502 to "{}", 429 to "{}", 400 to "{}", 429 to "<html>").map { Send.outcome(it.first, it.second).end }) // a page of a hotel Wi-Fi isn't an answer
        assertEquals("Sent on 31 Dec", sentOn(JSONObject().put(SENT, "1798718400000")))
        assertNull(sentOn(heat()))
    }

    @Test fun theFormIsFilledIn() {
        val url = Send.form(rows, "")
        assertTrue(url.startsWith("https://github.com/VST007/vst-bench-phones/issues/new?template=result.yml&title=Samsung%20S26%20Ultra%20%28SM-S948B%29%2C%20CPU%20heat%20test"))
        assertEquals(Send.text(rows), URLDecoder.decode(url.substringAfter("&result="), "UTF-8"))
        assertTrue(url.length < 4000)
        assertTrue(Send.form(rows, "@Ana B").endsWith("&contact=%40Ana%20B"))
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
        val cpu = JSONObject().put("test", "cpu").put("app", "0.9.10").put("jobs", 2).put("ended", "complete").put(POWER_MODE, "high").put("one_core", 1241).put("all_cores", 1127).put("before", before)
        assertTrue(Send.text(Send.rows(cpu, "X", 8.0, NUMBER)).contains("One core: 1,241\nAll cores: 1,127\nCore speed, one core: Not measured\nPower mode: High performance"))
        val gpu = JSONObject().put("test", "gpu").put("app", "0.9.10").put("ended", "complete").put(POWER_MODE, "normal").put("gpu", 1112).put("fps", 38.87).put("before", before)
        assertTrue(Send.text(Send.rows(gpu, "X", 8.0, NUMBER)).contains("Score: 1,112\nFrames per second: 38.9\nPower mode: Normal"))
        assertFalse(Send.text(Send.rows(gpu, "X", 8.0, NUMBER)).contains("CPU test version"))
    }

    @Test fun newestVersionFirst() =
        assertEquals(listOf("1.0.0", "0.10.0", "0.9.8", "0.9.7"), versions(listOf("0.9.7.md", "images", "1.0.0.md", "0.10.0.md", "licenses", "0.9.8.md", "readme.md")))
}
