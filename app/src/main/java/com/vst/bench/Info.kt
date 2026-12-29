package com.vst.bench

import java.util.Locale

/** Turns what the phone reports into honest text. No Android in here, so it can be tested on a computer. */
object Info {
    const val HIDDEN = "hidden by this phone"
    const val GPU_ASLEEP = "asleep, GPU not in use"

    fun known(text: String?) = text?.trim()?.takeIf { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) } ?: HIDDEN

    /** 8 (6 × 3.63 GHz, 2 × 4.61 GHz) */
    fun cores(mhz: List<Int?>): String {
        if (mhz.all { it == null }) return "${mhz.size}, top speeds $HIDDEN"
        val groups = mhz.groupingBy { it }.eachCount().toList().sortedBy { it.first ?: Int.MAX_VALUE }
        return "${mhz.size} (" + groups.joinToString(", ") { (speed, n) ->
            if (speed == null) "$n × $HIDDEN" else "%d × %.2f GHz".format(Locale.US, n, speed / 1000.0)
        } + ")"
    }

    /** Android asks for thousandths of a volt, but some phones give whole volts. That is never an exact value. */
    fun volts(raw: Int): String = when (raw) {
        in 1000..30_000 -> "%.2f V".format(Locale.US, raw / 1000.0)
        in 1..30 -> "about $raw V (this phone only gives whole volts)"
        else -> HIDDEN
    }

    fun cycles(raw: Int): String = when {
        raw > 0 -> "$raw"
        raw == 0 -> "0 (new battery, or this phone doesn't count them)"
        else -> HIDDEN
    }

    fun temperature(name: String, raw: String?): String = when {
        raw == null -> HIDDEN
        name.contains("trip", ignoreCase = true) -> "a fixed limit, not a temperature"
        !Temperature.isTemperature(name) -> "a power or battery value, not a temperature"
        else -> Temperature.celsius(raw)?.let { "%.1f °C".format(Locale.US, it) }
            ?: if (Temperature.isGpu(name) && Temperature.sleeping(raw)) GPU_ASLEEP else "no value right now"
    }

    /** Many sensors are listed twice: one that can wake the phone up and one that can't. */
    fun sensors(names: List<String>) =
        names.map { it.trim().replace(Regex("[ _]+(non-)?wakeup$", RegexOption.IGNORE_CASE), "") }.filter { it.isNotEmpty() }.distinct()

    /** 60, 90, 120 Hz */
    fun rates(hz: List<Float>): String =
        hz.filter { it > 0 }.map { Math.round(it) }.distinct().sorted().takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " Hz") ?: HIDDEN

    // Samsung phones only tell apps their model number.
    private val SAMSUNG = mapOf("SM-S938" to "S25 Ultra", "SM-S948" to "S26 Ultra")

    /** Samsung S25 Ultra. [market] is the name on the box, if the phone tells it. */
    fun phone(brand: String, model: String, market: String?): String {
        val maker = brand.replaceFirstChar { it.uppercase() }
        val name = market ?: SAMSUNG.entries.firstOrNull { model.startsWith(it.key) }?.value ?: model
        return if (name.startsWith(brand, ignoreCase = true)) maker + name.drop(brand.length) else "$maker $name"
    }
}
