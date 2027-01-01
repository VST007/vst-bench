package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list of phones from other people, with the first three: the Galaxy S25 and A24 from GitHub, and the POCO F9 Ultra. */
class CommunityTest {
    private val list = """{"format":1,"cpu_mark":"S25 Ultra, version 2","gpu_mark":"S25 Ultra","phones":[
        {"name":"Samsung S25","maker":"samsung","model":"SM-S931B","normal":{"one":{"best":975,"low":975,"people":1,"core":100,"ghz":[4.5,4.5]},"all":{"best":946,"low":946,"people":1}},
          "light":{"one":{"best":824,"low":824,"people":1,"core":79,"ghz":[3.5,4.5]},"all":{"best":938,"low":938,"people":1}}},
        {"name":"Samsung A24","maker":"samsung","model":"SM-A245F","light":{"one":{"best":130,"low":130,"people":1,"core":41,"ghz":[0.9,2.2]},"all":{"best":54,"low":54,"people":1}}},
        {"name":"POCO F9 Ultra","maker":"xiaomi","model":"26077PC53G","high":{"one":{"best":1044,"low":1044,"people":1,"core":98,"ghz":[4.5,4.6]},"all":{"best":969,"low":969,"people":1}}},
        {"name":"Confirmed","maker":"x","normal":{"one":{"best":815,"low":800,"people":2},"all":{"best":720,"low":640,"people":1,"sent":2},"cpu_heat":{"peak":800,"after":480,"people":3},"gpu_heat":{"peak":700,"after":350,"people":1}}},
        {"name":"Too far apart","maker":"x","normal":{"one":{"best":841,"low":800,"people":2}}},
        {"name":"Wrong numbers","maker":"x","normal":{"one":{"best":800,"low":900,"people":2},"all":{"best":800,"low":800,"people":0},"cpu_heat":{"peak":100,"after":200,"people":2}}}]}"""
    private val phones = Community.parse(list)!!
    private fun phone(name: String) = phones.first { it.name == name }

    @Test fun everyApprovedPhoneShows() {
        assertEquals(listOf("Samsung S25", "Samsung A24", "POCO F9 Ultra", "Confirmed", "Too far apart"), phones.map { it.name })
        assertTrue(phones.all { it.by == By.COMMUNITY })
        assertEquals(Speed(975, "1 person, not confirmed yet", 100, "4.5 of 4.5 GHz", false), phone("Samsung S25").normal.one)
        assertEquals("POCO F9 Ultra uses the modes of Xiaomi", Brand.XIAOMI, phone("POCO F9 Ultra").brand)
    }

    @Test fun twoPeopleConfirmAScore() {
        val e = phone("Confirmed")
        assertEquals(Speed(815, "2 people, 800 to 815"), e.normal.one)
        assertEquals("2 people, 640 and 720. Not confirmed yet" to false, e.normal.all!!.run { note to confirmed })
        assertEquals("3 people" to true, e.normal.cpuHeat!!.run { note to confirmed })
        assertEquals("1 person, not confirmed yet" to false, e.normal.gpuHeat!!.run { note to confirmed })
        assertEquals("2 people, 800 and 841. Not confirmed yet" to false, phone("Too far apart").normal.one!!.run { note to confirmed })
    }

    @Test fun otherModesAreOnTheirOwnLines() {
        assertEquals(listOf("Light mode: 824, core at 79%. 1 person"), Kind.ONE.others(phone("Samsung S25"), false))
        assertEquals(listOf("Light mode: 938. 1 person"), Kind.ALL.others(phone("Samsung S25"), true)) // the core speed belongs to the one-core test
        assertEquals(listOf("High performance mode: 1,044, core at 98%. 1 person"), Kind.ONE.others(phone("POCO F9 Ultra"), false))
        assertEquals(listOf<String>(), Kind.ONE.others(phone("POCO F9 Ultra"), true)) // there it is the big number
        for (fastest in listOf(false, true)) assertEquals(listOf("Light mode: 130, core at 41%. 1 person"), Kind.ONE.others(phone("Samsung A24"), fastest))
    }

    @Test fun confirmedFirstAndLightNeverRanked() {
        fun names(fastest: Boolean) = ranked(phones, Kind.ONE, fastest).map { it.name }
        assertEquals(listOf("Confirmed", "Samsung S25", "Too far apart", "Samsung A24", "POCO F9 Ultra"), names(false))
        assertEquals(listOf("POCO F9 Ultra", "Samsung S25"), names(true).take(2))
        assertNull(Kind.ONE.speed(phone("Samsung A24"), true))
        assertEquals(Phones.TESTED.sortedByDescending { it.normal.one!!.best }, ranked(Phones.TESTED, Kind.ONE, false))
    }

    @Test fun anOpenedPhoneShowsEverything() {
        val s25 = modeParts(phone("Samsung S25"))
        assertEquals(listOf("Normal (Standard)" to "1 person, not confirmed yet", "Light" to "1 person, not confirmed yet. Not ranked."), s25.map { it.title to it.about })
        assertEquals(listOf(Triple("One core", "975", null), Triple("All cores", "946", null), Triple("Core speed, one core", "4.5 of 4.5 GHz (100%)", null)), s25[0].rows)
        assertNull(s25[1].warning) // 79% is what Light mode does
        assertEquals("GPU, CPU heat, GPU heat", notTested(phone("Samsung S25")).joinToString(", "))
        val a24 = modeParts(phone("Samsung A24")).single()
        assertTrue(a24.warning!!.startsWith("Much slower than Light mode explains."))
        assertEquals("0.9 of 2.2 GHz (41%)", a24.rows.last().second)
        assertEquals("Normal mode, GPU, CPU heat, GPU heat", notTested(phone("Samsung A24")).joinToString(", "))
        assertEquals("High performance (Ultimate mode)", modeParts(phone("POCO F9 Ultra")).single().title)
        val mixed = modeParts(phone("Confirmed")).single()
        assertEquals("", mixed.about)
        assertEquals(Triple("CPU heat", "60%", "800 peak, 480 after. 3 people"), mixed.rows[2])
    }

    /** The list of 1 Jan 2027 with both Motorolas: 71% and 75% of their top speed in their fastest mode. */
    @Test fun heldBackPhonesAreNotRanked() {
        val motorola = list.replace("\"phones\":[", """"steps":{"Motorola":["Do this. ","",5,"Then that."],"x":[],"y":"no"},"phones":[
            {"name":"Motorola Signature","maker":"motorola","model":"motorola signature","normal":{"one":{"best":550,"low":550,"people":1,"core":59,"ghz":[2.2,3.8]}},"high":{"one":{"best":704,"low":704,"people":1,"core":75,"ghz":[2.8,3.8]},"all":{"best":804,"low":804,"people":1}}},
            {"name":"Motorola Signature 27","maker":"motorola","model":"motorola signature 27","high":{"one":{"best":886,"low":886,"people":1,"core":71,"ghz":[3.6,5.0]},"all":{"best":1089,"low":1089,"people":1}}},""")
        val all = Community.parse(motorola)!!
        fun held(kind: Kind, fastest: Boolean) = ranked(all.filter { held(it, kind, fastest) }, kind, fastest).map { it.name to heldPercent(it, kind, fastest) }
        assertEquals(listOf("Motorola Signature 27" to 71, "Motorola Signature" to 75), held(Kind.ONE, true))
        for (k in Kind.entries - Kind.ONE) assertTrue(held(k, true).isEmpty())
        assertTrue(held(Kind.ONE, false).isEmpty()) // many phones are capped in their normal mode
        assertTrue(Phones.TESTED.none { held(it, Kind.ONE, true) })
        assertNull(better(all[0], Phones.TESTED[0], Kind.ONE, true))
        assertEquals(1, better(all[0], Phones.TESTED[0], Kind.ALL, true))
        val parts = modeParts(all[0])
        assertNull(parts[0].warning)
        assertTrue(parts[1].warning!!.startsWith("Held back by the phone"))
        assertEquals(mapOf("motorola" to listOf("Do this.", "5", "Then that.")), Community.parseSteps(motorola))
        for (none in listOf(list, "", "[]", list.replace("\"phones\"", "\"steps\":3,\"phones\""))) assertTrue(Community.parseSteps(none).isEmpty())
    }

    @Test fun aBadListIsNeverUsed() {
        for (bad in listOf("", "<html>", "{}", list.replace("\"format\":1", "\"format\":2"))) assertNull(Community.parse(bad))
        assertEquals(listOf("Confirmed"), Community.parse(list.replace("version 2", "version 3"))!!.map { it.name }) // only its GPU heat test: the CPU scores are for another 1,000 mark
        assertEquals(0, Community.parse("""{"format":1,"phones":[]}""")!!.size)
    }
}
