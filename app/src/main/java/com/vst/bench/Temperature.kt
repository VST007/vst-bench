package com.vst.bench

object Temperature {
    // cpu-0-1-0 (Snapdragon), mtktscpu (MediaTek), BIG / MID / LITTLE (Tensor, Exynos)
    private val CPU = Regex("cpu.*|mtktscpu.*|big|mid|little", RegexOption.IGNORE_CASE)

    // "cpu-hw-trip-0" is a fixed limit (95 °C on the Redmi K100 Pro Max), not a sensor.
    fun isCpu(name: String) = CPU.matches(name) && !name.contains("trip", ignoreCase = true)

    // gpuss-0 (Snapdragon), mtktsgpu (MediaTek), G3D (Tensor, Exynos)
    private val GPU = Regex("gpu.*|mtktsgpu.*|g3d", RegexOption.IGNORE_CASE)

    fun isGpu(name: String) = GPU.matches(name) && !name.contains("trip", ignoreCase = true)

    // Battery level, voltage, current and power limits that some phones list between the temperatures.
    private val OTHER = Regex(".*(trip|ibat|vbat|vbatt|bcl|lvl\\d|socd|vdroop|batoilo|smpl|ocp|uvlo|current|voltage).*|soc", RegexOption.IGNORE_CASE)

    fun isTemperature(name: String) = !OTHER.matches(name)

    /** Phones report 38600, 386 or 38 for the same warmth. Anything outside 5 to 130 °C is a sleeping or broken sensor. */
    fun celsius(raw: String?): Double? {
        val v = raw?.trim()?.toDoubleOrNull() ?: return null
        val c = if (v >= 1000) v / 1000 else if (v >= 200) v / 10 else v
        return c.takeIf { it in 5.0..130.0 }
    }

    /** A sensor that is switched off gives nothing or zero. */
    fun sleeping(raw: String) = raw.isBlank() || raw.trim().toDoubleOrNull() == 0.0

    private const val WARM = 0.6 // cool phones start at 0.15 to 0.55, right after a GPU test they are at 0.67 to 0.87

    /** Why a test shouldn't start yet, or null. [headroom] is Android's own heat reading: 1.0 means heavy slowing down. Many phones don't give it. */
    fun stillWarm(headroom: Double?, status: Int): String? = when {
        headroom != null && headroom >= WARM -> "the phone is still warm inside (heat reading %.2f, at 1.00 Android slows it down a lot)".format(java.util.Locale.US, headroom)
        status > 0 -> "the phone is still warm inside (Android gives a heat warning)"
        else -> null
    }
}
