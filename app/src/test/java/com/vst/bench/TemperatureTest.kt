package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TemperatureTest {
    @Test fun allWaysOfWritingIt() = listOf("38600\n", "386", "38.6").forEach { assertEquals(38.6, Temperature.celsius(it)!!, 0.001) }

    @Test fun nonsenseIsIgnored() = listOf(null, "", "x", "0", "-40000", "-273000", "200000").forEach { assertNull(Temperature.celsius(it)) }

    @Test fun findsGpuSensors() {
        listOf("gpuss-0", "gpuss-11", "GPU", "gpu1", "mtktsgpu1", "G3D").forEach { assertTrue(it, Temperature.isGpu(it)) }
        listOf("cpu-0-1-0", "battery", "gpu-hw-trip-0", "gpuss-trip-1", "skin").forEach { assertFalse(it, Temperature.isGpu(it)) }
    }

    @Test fun powerValuesAreNotTemperatures() {
        listOf("cpu-hw-trip-0", "pmih010x-ibat-lvl0", "vbat", "socd", "soc", "ocp_cpu1").forEach { assertFalse(it, Temperature.isTemperature(it)) }
        listOf("battery", "skin", "cpu-0-1-0", "gpu0", "xo-therm", "soc_max").forEach { assertTrue(it, Temperature.isTemperature(it)) }
    }

    @Test fun findsCpuSensors() {
        listOf("cpu-0-1-0", "cpullc-0-0", "mtktscpu", "BIG", "LITTLE").forEach { assertTrue(it, Temperature.isCpu(it)) }
        listOf("gpuss-0", "battery", "qmx-0-0", "nsphvx-0", "skin", "cpu-hw-trip-0").forEach { assertFalse(it, Temperature.isCpu(it)) }
    }

    @Test fun aWarmPhoneIsNoticedOnEveryPhone() {
        // Real starts, 26 and 27 Dec 2026: cool ones on five phones, then right after a GPU test.
        for (cool in listOf(null, 0.15, 0.36, 0.43, 0.47, 0.54)) assertEquals(null, Temperature.stillWarm(cool, 0))
        for (warm in listOf(0.67, 0.76, 0.87)) assertEquals(true, Temperature.stillWarm(warm, 0)!!.contains("heat reading $warm"))
        assertEquals("the phone is still warm inside (Android gives a heat warning)", Temperature.stillWarm(null, 1))
    }
}
