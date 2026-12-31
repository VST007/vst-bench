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

    /** 512 GB, as on the box: a phone with 512 GB may report 520. A size that fits none stays as it is. */
    fun storage(bytes: Long): String {
        val gb = bytes / 1e9
        val size = listOf(32, 64, 128, 256, 512, 1024, 2048).firstOrNull { gb <= it * 1.1 && gb >= it * 0.8 }
        return if (size == null) "%.0f GB".format(Locale.US, gb) else if (size >= 1024) "${size / 1024} TB" else "$size GB"
    }

    /** Many sensors are listed twice: one that can wake the phone up and one that can't. */
    fun sensors(names: List<String>) =
        names.map { it.trim().replace(Regex("[ _]+(non-)?wakeup$", RegexOption.IGNORE_CASE), "") }.filter { it.isNotEmpty() }.distinct()

    /** 60, 90, 120 Hz */
    fun rates(hz: List<Float>): String =
        hz.filter { it > 0 }.map { Math.round(it) }.distinct().sorted().takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " Hz") ?: HIDDEN

    // Samsung phones only tell apps their model number: SM-S931B. The letters after these four say for which country it was made.
    // Phones with the same name and another chip keep their "5G", because their scores differ. Not in the list: shows its number.
    private val SAMSUNG = mapOf(
        "G980" to "S20", "G981" to "S20", "G985" to "S20+", "G986" to "S20+", "G988" to "S20 Ultra", "G780" to "S20 FE", "G781" to "S20 FE", "G991" to "S21", "G996" to "S21+", "G998" to "S21 Ultra", "G990" to "S21 FE", "S901" to "S22", "S906" to "S22+", "S908" to "S22 Ultra", "S911" to "S23", "S916" to "S23+", "S918" to "S23 Ultra", "S711" to "S23 FE",
        "S921" to "S24", "S926" to "S24+", "S928" to "S24 Ultra", "S721" to "S24 FE", "S931" to "S25", "S936" to "S25+", "S937" to "S25 Edge", "S938" to "S25 Ultra", "S731" to "S25 FE", "S942" to "S26", "S947" to "S26+", "S948" to "S26 Ultra", "S741" to "S26 FE",
        "N980" to "Note20", "N981" to "Note20", "N985" to "Note20 Ultra", "N986" to "Note20 Ultra", "F916" to "Z Fold2", "F926" to "Z Fold3", "F936" to "Z Fold4", "F946" to "Z Fold5", "F956" to "Z Fold6", "F966" to "Z Fold7", "F971" to "Z Fold8", "F976" to "Z Fold8 Ultra", "F968" to "Z TriFold",
        "F711" to "Z Flip3", "F721" to "Z Flip4", "F731" to "Z Flip5", "F741" to "Z Flip6", "F766" to "Z Flip7", "F761" to "Z Flip7 FE", "F776" to "Z Flip8",
        "A075" to "A07", "A076" to "A07 5G", "A125" to "A12", "A127" to "A12", "A135" to "A13", "A137" to "A13", "A136" to "A13 5G", "A145" to "A14", "A146" to "A14 5G", "A155" to "A15", "A156" to "A15 5G", "A165" to "A16", "A166" to "A16 5G", "A175" to "A17", "A176" to "A17 5G", "A225" to "A22", "A226" to "A22 5G", "A235" to "A23", "A236" to "A23 5G", "A245" to "A24", "A256" to "A25", "A266" to "A26", "A276" to "A27",
        "A325" to "A32", "A326" to "A32 5G", "A336" to "A33", "A346" to "A34", "A356" to "A35", "A366" to "A36", "A376" to "A37", "A525" to "A52", "A526" to "A52 5G", "A528" to "A52s", "A536" to "A53", "A546" to "A54", "A556" to "A55", "A566" to "A56", "A576" to "A57", "A725" to "A72", "A736" to "A73",
    )

    /** Samsung S25 Ultra. [market] is the name on the box, if the phone tells it. */
    fun phone(brand: String, model: String, market: String?): String {
        val maker = brand.replaceFirstChar { it.uppercase() }
        val name = market ?: SAMSUNG[model.removePrefix("SM-").take(4)].takeIf { model.startsWith("SM-") } ?: model
        return if (name.startsWith(brand, ignoreCase = true)) maker + name.drop(brand.length) else "$maker $name"
    }
}
