package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speed check, with real numbers of the OPPO (31 Dec 2026) and of the Motorolas. */
class ReadyTest {
    private val balanced = CoreSpeed(2450.0, 4551.0)
    private val high = CoreSpeed(4250.0, 4551.0)
    private val held = "Your phone is holding back VST Bench"

    @Test fun theOppoFromBalancedToHighPerformance() {
        val first = Ready.check(balanced, null, Brand.OPPO, false)!!
        assertEquals(listOf<Any>(held, 54, "2.5 of 4.6 GHz"), listOf(first.title, first.percent, first.ghz))
        assertEquals(listOf("Turn on High performance mode in Battery, then come back. VST Bench checks again by itself."), first.steps)
        assertTrue(first.note!!.contains("Balanced") && !first.starts && !first.again)
        val full = Ready.check(high, 54, Brand.OPPO, false)!!
        assertEquals(listOf<Any>("Full speed", 93, "4.3 of 4.6 GHz", true), listOf(full.title, full.percent, full.ghz, full.starts))
        assertTrue(full.texts[0].startsWith("It was 54% before."))
        assertNull(Ready.check(high, null, Brand.OPPO, false)) // nothing to say: the test starts right away
    }

    @Test fun nothingChangedSaysTheStepAgain() {
        val again = Ready.check(balanced, 54, Brand.OPPO, false)!!
        assertEquals("Still held back", again.title)
        assertTrue(again.steps.isNotEmpty() && again.texts.single().startsWith("Is it on already?"))
        val better = Ready.check(CoreSpeed(3350.0, 4551.0), 54, Brand.OPPO, false)!! // as a game
        assertEquals("Faster, but still held back", better.title)
        assertTrue(better.again && better.steps.isEmpty())
    }

    @Test fun theMotorola() {
        val first = Ready.check(CoreSpeed(2400.0, 5000.0), null, Brand.OTHER, false)!!
        assertEquals(2, first.steps.size)
        val after = Ready.check(CoreSpeed(3570.0, 5000.0), 48, Brand.OTHER, false)!!
        assertEquals(listOf<Any>("Faster, but still held back", 71, "3.6 of 5.0 GHz"), listOf(after.title, after.percent, after.ghz))
        assertEquals("It was 48% before. This may be all your phone gives a normal app.", after.texts[0])
        val same = Ready.check(CoreSpeed(2400.0, 5000.0), 48, Brand.OTHER, false)!!
        assertEquals("Still held back" to "This may be all your phone gives a normal app.", same.title to same.texts[0])
        assertEquals("Still held back", Ready.check(CoreSpeed(2500.0, 5000.0), 48, Brand.OTHER, false)!!.title) // 50%: no real difference
        assertEquals(listOf("Do this."), Ready.check(CoreSpeed(2400.0, 5000.0), null, Brand.OTHER, false, listOf("Do this."))!!.steps)
    }

    @Test fun under80PercentOnly() {
        for ((mhz, top) in listOf(4520.0 to 4608.0, 3917.0 to 4608.0, 4000.0 to 5000.0)) assertNull(Ready.check(CoreSpeed(mhz, top), null, Brand.XIAOMI, false)) // the POCO at 98%, the OPPO once at 85%, exactly 80%
        assertEquals(79, Ready.check(CoreSpeed(3999.0, 5000.0), null, Brand.XIAOMI, false)!!.percent)
    }

    @Test fun batterySaverComesFirst() {
        for (b in Brand.entries) assertTrue("$b", Ready.check(balanced, null, b, true)!!.steps.first().startsWith("Battery saver is on. Turn it off."))
        val pixel = Ready.check(balanced, null, Brand.PIXEL, false)!!
        assertTrue(pixel.title == held && pixel.steps.isEmpty() && pixel.again)
    }

    @Test fun theSameRuleAsInAResult() {
        val tops = List(6) { 3628 } + List(2) { 4608 }
        assertEquals(2880.0, Ready.speed(intArrayOf(7, 12, 2880, 2, 2, 3628), tops)!!.real, 0.1) // a hop to a smaller core doesn't count
        assertTrue(Ready.speed(intArrayOf(7, 12, 2880), tops)!!.held)
        assertNull(Ready.speed(intArrayOf(7, 12, 0), tops))
        assertNull(Ready.speed(intArrayOf(), tops))
        assertNull(Ready.speed(intArrayOf(7, 12, 2880), List(8) { null }))
    }

    /** The OPPO on 1 Jan 2027: 3.6 of 4.4 GHz on a middle core, although it gave 4.25 of 4.55 on the big ones. */
    @Test fun theFastestCoresDecide() {
        val oppo = List(3) { 3101 } + List(3) { 4351 } + List(2) { 4551 }
        assertEquals(listOf(6, 7), Ready.fastCores(oppo).toList())
        assertEquals(4250.0, Ready.speed(intArrayOf(4, 20, 3600, 6, 8, 4250), oppo)!!.real, 0.1)
        assertTrue(Ready.speed(intArrayOf(4, 20, 3600, 6, 8, 2450), oppo)!!.held) // was "83%, full speed" before
        assertEquals(4351.0, Ready.speed(intArrayOf(4, 50, 3600, 6, 2, 2450), oppo)!!.most, 0.1) // never long enough on a big one
        assertEquals(0, Ready.fastCores(List(8) { 3000 }).size + Ready.fastCores(listOf(3000, null)).size + Ready.fastCores(listOf()).size)
    }

    @Test fun veryColdUnder20Degrees() {
        assertEquals(listOf(true, true, false, false), listOf(16.7, 19.9, 20.0, 0.0).map(Ready::cold))
        assertEquals("17 °C, cold", Ready.battery(16.7, warm = false))
    }

    @Test fun warmFrom33Degrees() {
        assertEquals(listOf("26 °C, cool", "33 °C, cool", "33 °C, warm"), listOf(26.4, 32.9, 33.0).map { Ready.battery(it, warm = false) })
        assertEquals("25 °C", Ready.battery(25.0, warm = true)) // Android's heat reading is still high
        assertFalse(Ready.missing(org.json.JSONObject("""{"test":"heat","before":{"charging":true}}""")))
    }
}
