package com.vst.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RescoreTest {
    // The second CPU test on the Redmi K100 Pro Max, scored with the first guessed mark.
    private val redmi = """{"test": "cpu", "reference": "provisional", "one_core": 1127, "all_cores": 1048, "one_core_rates": [825.9730098451519, 378.80286091502376, 1585.951628792512, 3114.6734676362466], "all_cores_rates": [5506.756941698592, 2004.048990519277, 8306.079162723847, 16357.11383255156]}"""

    @Test fun oldResultsFollowTheNewMark() {
        // Exactly 1,000 on both with the Redmi's own mark, up to version 0.6.3.
        val r = rescore(JSONObject(redmi).put("reference", "Redmi K100 Pro Max"))
        assertEquals(707.0, r.getInt("one_core").toDouble(), 3.0)
        assertEquals(908.0, r.getInt("all_cores").toDouble(), 3.0)
        assertEquals(Score.OLD_REFERENCE, r.getString("reference"))
    }

    @Test fun newResultsUseTheNewMarkAndOldOnesNever() {
        fun row(jobs: Int) = JSONObject().put("test", "cpu").put("jobs", jobs).put("reference", "an earlier one").put("one_core_rates", org.json.JSONArray(Score.oneCore(jobs == 1).toList()))
        for ((jobs, name) in listOf(1 to Score.OLD_REFERENCE, Score.JOBS_VERSION to Score.REFERENCE)) {
            val r = rescore(row(jobs))
            assertEquals(1000, r.getInt("one_core"))
            assertEquals(name, r.getString("reference"))
        }
    }

    @Test fun heatRunKeepsItsShare() {
        fun sample(share: Double) = """{"score":1,"rates":[${Score.ALL_CORES.joinToString(",") { (it * share).toString() }}]}"""
        val samples = List(20) { sample(1.0) } + List(100) { sample(0.54) }
        val r = rescore(JSONObject("""{"test":"heat","jobs":${Score.JOBS_VERSION},"reference":"provisional","samples":[${samples.joinToString(",")}]}"""))
        assertEquals(listOf(1000, 540, 54), listOf("peak", "after", "keeps").map(r::getInt))
    }

    @Test fun gpuResultsFollowTheGpuMark() {
        fun row(test: String) = JSONObject("""{"test":"$test","reference":"older","gpu":1,"samples":[${List(6) { """{"score":1,"rates":[${Score.GPU[0] * 2}]}""" }.joinToString(",")}]}""")
        assertEquals(2000, rescore(row("gpu")).getInt("gpu"))
        assertEquals(2000, rescore(row("gpu_heat")).getInt("peak"))
        assertEquals(Score.GPU_REFERENCE, rescore(row("gpu")).getString("reference"))
    }

    @Test fun oldHeatRunsAreJudgedAgain() {
        val samples = List(40) { """{"score":1000,"t":${it * 10 + 11},"rates":[${Score.GPU[0] * if (it < 10) 1.0 else 0.8}]}""" }
        val old = """{"test":"gpu_heat","reference":"${Score.GPU_REFERENCE}","peak":1,"after":1,"keeps":1,"samples":[${samples.joinToString(",")}]}"""
        val r = rescore(JSONObject(old))
        assertEquals(listOf(80, 80, 101), listOf("keeps", "lowest", "throttles_after").map(r::getInt))
        assertEquals(Score.GPU[0], r.getJSONArray("samples").getJSONObject(0).getJSONArray("rates").getDouble(0), 0.0)
        assertEquals(7, rescore(r.put("keeps", 7)).getInt("keeps")) // the new way: left alone
    }

    @Test fun onlyTheThrottlingTimeChangesInResultsFrom096() {
        val samples = List(120) { i -> "{\"score\":1,\"t\":${i * 10 + 10},\"rates\":[${Score.ALL_CORES.joinToString(",") { "${it * if (i < 4 || i == 60) 1.0 else 0.6}" }}]}" }
        fun run(method: Int) = JSONObject("{\"test\":\"heat\",\"jobs\":2,\"method\":$method,\"reference\":\"${Score.REFERENCE}\",\"peak\":1000,\"after\":600,\"keeps\":60,\"lowest\":60,\"throttles_after\":610,\"samples\":[${samples.joinToString(",")}]}")
        val r = rescore(run(3))
        assertEquals(listOf(1000, 600, 60, 60, 40), listOf("peak", "after", "keeps", "lowest", "throttles_after").map(r::getInt))
        assertEquals(610, rescore(run(Score.METHOD)).getInt("throttles_after"))
    }

    @Test fun aTestThatWasCutOffIsKept() {
        val start = """{"test":"gpu_heat","reference":"${Score.GPU_REFERENCE}","time":5,"seconds_planned":1200,"sample_ms":10000}"""
        val rows = List(40) { """{"t":${it * 10 + 10},"battery_c":44.5,"score":1000,"rates":[${Score.GPU[0]}]}""" }
        val r = rebuild(listOf(start) + rows + """{"t":410,"batt""")!!
        assertEquals(listOf(40, 400, 1000), listOf(r.getJSONArray("samples").length(), r.getInt("seconds"), r.getInt("peak")))
        assertEquals("the app was closed during the test, last battery temperature 44.5 °C", r.getString("ended"))
        assertEquals(0, rebuild(listOf(start))!!.getInt("seconds"))
        assertEquals(null, rebuild(listOf("")))
    }

    @Test fun warmthFromStartToTop() {
        val r = """{"phone":{"chip_sensors":["cpu-0"]},"before":{"battery_c":28.3,"chip_c":33.661,"gpu_c":null},"samples":[{"battery_c":38.8,"chip_c":76.751,"gpu_c":101.875},{"battery_c":38.7,"chip_c":60,"gpu_c":null}]}"""
        assertEquals(listOf("Battery" to "28.3 → 38.8 °C (+10.5)", "CPU" to "33.7 → 76.8 °C (+43.1)", "GPU" to "up to 101.9 °C"), warmth(JSONObject(r)))
        // 0.2 on the Redmi: the 95 °C limit is not a CPU temperature.
        val old = """{"phone":{"chip_sensors":["cpu-0","cpu-hw-trip-0"]},"before":{"battery_c":24.9,"chip_c":95},"after_test":{"battery_c":24.9,"chip_c":95}}"""
        assertEquals(listOf("Battery" to "24.9 → 24.9 °C (+0.0)"), warmth(JSONObject(old)))
        assertEquals(listOf<Pair<String, String>>(), warmth(JSONObject("{}")))
    }

    /** [seen]: core, how often, MHz. The S25 Ultra has 6 cores up to 3.5 and 2 up to 4.5 GHz. */
    private fun ran(vararg seen: Triple<Int, Int, Int>, top: String = "3532,3532,3532,3532,3532,3532,4473,4473") =
        ranOn(JSONObject("""{"phone":{"max_mhz":[$top]},"one_core_ran":[{"job":"Math","cores":[${seen.joinToString(",") { (c, n, m) -> """{"core":$c,"seen":$n,"mhz":$m}""" }}]}]}"""))

    @Test fun theCoreIsNamedAndNeverGuessed() {
        assertEquals("Ran on: big core, 4.5 GHz", ran(Triple(7, 999, 4473), Triple(1, 1, 0)))
        assertEquals("Ran on: big core, 3.0 GHz\nThis phone held its core back: 3.0 of 4.5 GHz. The power mode, heat or the battery level may cause this.", ran(Triple(7, 250, 3000)))
        assertEquals("Ran on: big core, up to 4.5 GHz", ran(Triple(7, 250, 0)))
        assertEquals("Ran on: moved between big cores, 4.5 GHz", ran(Triple(6, 100, 4473), Triple(7, 100, 4473)))
        assertEquals("Ran on: moved between cores\n75% big core, 4.5 GHz\n25% smaller core, 3.5 GHz", ran(Triple(6, 150, 4473), Triple(2, 50, 3532)))
        // The S26 Ultra at 4.6 of 4.7 GHz isn't held back. The Redmi and the OPPO on 27 Dec 2026 were.
        assertEquals("Ran on: big core, 4.6 GHz", ran(Triple(7, 250, 4600), top = "3628,3628,3628,3628,3628,3628,4742,4742"))
        assertEquals("Ran on: moved between big cores, 2.9 GHz\nThis phone held its core back: 2.9 of 4.6 GHz. The power mode, heat or the battery level may cause this.", ran(Triple(6, 100, 2880), Triple(7, 100, 2880), top = "3628,3628,3628,3628,3628,3628,4608,4608"))
        assertEquals("Ran on: big core, 1.9 GHz\nThis phone held its core back: 1.9 of 4.6 GHz. The power mode, heat or the battery level may cause this.", ran(Triple(7, 250, 1850), top = "3101,3101,3101,4351,4351,4351,4551,4551"))
        assertEquals("Ran on: middle core, 3.0 GHz", ran(Triple(1, 9, 3000), top = "2000,3000,4000"))
        assertEquals("Ran on: core 1, 3.0 GHz", ran(Triple(1, 9, 3000), top = "0,0"))
        assertEquals("Ran on: core 1, speed hidden by this phone", ran(Triple(1, 9, 0), top = "0,0"))
        assertEquals("Ran on: moved between cores, speed hidden by this phone", ran(Triple(0, 9, 0), Triple(1, 9, 0), top = "0,0"))
        assertEquals("Ran on: hidden by this phone", ran())
        assertEquals(null, ranOn(JSONObject(redmi)))
    }

    @Test fun batteryLevelAtTheStart() {
        assertEquals("77%, 26.9 °C", batteryAtStart(JSONObject("""{"before":{"level":77,"battery_c":26.9,"charging":false}}""")))
        assertEquals("92%, 27.0 °C, charging", batteryAtStart(JSONObject("""{"before":{"level":92,"battery_c":27,"charging":true}}""")))
        assertEquals(null, batteryAtStart(JSONObject(redmi)))
    }

    @Test fun theSharedFileIsSmallerButKeepsTheSpeeds() {
        val line = """{"test":"heat","samples":[{"chip_c":61.5,"chips":[60.1,61.5],"gpu_c":50.5,"gpus":[50.5],"rates":[1236.6074760445556,476.2484936384606]}]}"""
        val sample = JSONObject(slim(line)).getJSONArray("samples").getJSONObject(0)
        assertEquals(setOf("chip_c", "gpu_c", "rates"), sample.keySet())
        assertEquals(61.5, sample.getDouble("chip_c"), 0.0)
        assertEquals(1236.6074760445556, sample.getJSONArray("rates").getDouble(0), 0.0)
        assertEquals("half a li", slim("half a li"))
        assertEquals(redmi, slim(redmi))
    }

    @Test fun aNewResultIsLeftAlone() =
        assertEquals(7, rescore(JSONObject(redmi).put("reference", Score.OLD_REFERENCE).put("one_core", 7)).getInt("one_core"))
}
