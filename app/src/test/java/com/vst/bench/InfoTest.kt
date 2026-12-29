package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Test

class InfoTest {
    @Test fun wholeVoltsAreNeverExact() {
        assertEquals("4.21 V", Info.volts(4212))
        assertEquals("about 4 V (this phone only gives whole volts)", Info.volts(4))
        listOf(0, -1, 400).forEach { assertEquals(Info.HIDDEN, Info.volts(it)) }
    }

    @Test fun coresAreGrouped() {
        assertEquals("8 (6 × 3.63 GHz, 2 × 4.61 GHz)", Info.cores(List(6) { 3628 } + List(2) { 4608 }))
        assertEquals("2, top speeds hidden by this phone", Info.cores(listOf(null, null)))
    }

    @Test fun temperaturesAreHonest() {
        assertEquals("38.6 °C", Info.temperature("skin", "38600"))
        assertEquals("asleep, GPU not in use", Info.temperature("gpu0", "0"))
        assertEquals("asleep, GPU not in use", Info.temperature("gpuss-0", ""))
        assertEquals("no value right now", Info.temperature("gpu0", "-40000"))
        assertEquals("no value right now", Info.temperature("cpu-0", ""))
        assertEquals(Info.HIDDEN, Info.temperature("gpu0", null))
        assertEquals("a fixed limit, not a temperature", Info.temperature("cpu-hw-trip-0", "95000"))
        assertEquals("a power or battery value, not a temperature", Info.temperature("vbat", "4100"))
    }

    @Test fun everySensorOnce() = assertEquals(
        listOf("glsx Ambient Light Sensor", "har", "gravity"),
        Info.sensors(listOf("glsx Ambient Light Sensor Non-wakeup", "glsx Ambient Light Sensor Wakeup", "har", "har_wakeup", "gravity  Non-wakeup")),
    )

    @Test fun missingStaysHidden() {
        listOf(null, "", "unknown").forEach { assertEquals(Info.HIDDEN, Info.known(it)) }
        assertEquals(Info.HIDDEN, Info.cycles(-1))
        assertEquals("60, 120 Hz", Info.rates(listOf(120f, 60.000004f, 59.94f)))
    }
}
