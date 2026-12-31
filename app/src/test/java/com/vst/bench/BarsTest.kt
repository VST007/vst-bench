package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Test

class BarsTest {
    @Test fun barsAverageALongRunAndStretchAShortOne() {
        assertEquals(listOf(1f, 0.5f), bars(listOf(1000.0, 1000.0, 400.0, 600.0), 1000.0, 2))
        assertEquals(listOf(1f, 1f, 0.5f, 0.5f), bars(listOf(1000.0, 500.0), 1000.0, 4))
        assertEquals(72, bars(List(120) { 900.0 }, 1000.0, 72).size)
    }

    @Test fun barsNeverPassThePeakAndNeedARun() {
        assertEquals(listOf(1f), bars(listOf(1100.0), 1000.0, 1))
        assertEquals(listOf<Float>(), bars(listOf(), 0.0, 72))
    }

    @Test fun timesUnderTheBars() {
        assertEquals(listOf("0", "5", "10", "15", "20 min"), marks(1200))
        assertEquals(listOf("0", "5", "10 min"), marks(600))
        assertEquals(listOf("0", "1", "2", "3", "4", "5 min"), marks(300))
        assertEquals(listOf("0", "40 s"), marks(40))
    }

    @Test fun theScoreBarHasRoomForAFasterPhone() {
        assertEquals(1200, barEnd(1050))
        assertEquals(1650, barEnd(1500))
    }

    @Test fun thePhoneGetsItsNameFromTheBox() {
        assertEquals("Samsung S25 Ultra", Info.phone("samsung", "SM-S938B", null))
        assertEquals("OPPO Find X10 Pro Max", Info.phone("OPPO", "CPH0000", "OPPO Find X10 Pro Max"))
        assertEquals("Redmi K100 Pro Max", Info.phone("Redmi", "0000", "REDMI K100 Pro Max"))
        assertEquals("Google Pixel 10 Pro", Info.phone("google", "Pixel 10 Pro", null))
        assertEquals("Samsung SM-A999B", Info.phone("samsung", "SM-A999B", null))
    }
}
