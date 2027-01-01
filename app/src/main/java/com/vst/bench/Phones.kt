package com.vst.bench

import org.json.JSONObject

/**
 * The phones on the Compare screen. To add one: put it in TESTED at the end of this file, with its best full runs in
 * its normal power mode, and in [Entry.high] those in High performance or Ultimate mode. Nothing else has to change.
 */
enum class By(val title: String) { YOU("Your phone"), VST("Tested by VST"), COMMUNITY("From the community") }

/**
 * A main score. [note]: the usual range, or who sent it. [core]: how much of its top speed the core reached in the one-core test,
 * in %, and [ghz] says it in words. [held]: the same, but only on the user's own phone and when the phone itself held it back. [confirmed]: false for a score from the community that no second person got yet.
 */
data class Speed(val best: Int, val note: String, val core: Int? = null, val ghz: String? = null, val confirmed: Boolean = true, val held: Int? = null)

/** A heat run of 20 minutes. Without [after] and [keeps] the run was cut off, and [stopped] says how. */
data class Kept(val peak: Int, val after: Int? = null, val keeps: Int? = null, val stopped: String? = null, val note: String? = null, val confirmed: Boolean = true)

/** The results of one power mode. Null: not tested in that mode, and then the app says so. */
data class Scores(val one: Speed? = null, val all: Speed? = null, val gpu: Speed? = null, val cpuHeat: Kept? = null, val gpuHeat: Kept? = null)

data class Entry(
    val name: String, val by: By, val brand: Brand,
    val normal: Scores = Scores(),
    val high: Scores = Scores(), // only for phones whose fastest mode isn't the normal one (Brand.fastest)
    val light: Scores = Scores(), // only phones from the community. Shown, but never ranked
    val about: String? = null, // something that everyone should know about this phone
    // The other power modes as text, under the normal score. Never ranked, and never mixed with it.
    val lightText: Map<Kind, String> = mapOf(), val highText: Map<Kind, String> = mapOf(),
    val unsure: Map<Kind, String> = mapOf(), // runs that count for no mode, only on the user's own phone
    val oldCpu: Boolean = false, // has results of the old CPU test, only on the user's own phone
) {
    fun scores(fastest: Boolean) = if (fastest && brand.fastest == Mode.HIGH) high else normal
    fun scores(mode: Mode) = when (mode) { Mode.LIGHT -> light; Mode.NORMAL -> normal; Mode.HIGH -> high; Mode.UNSURE -> Scores() }
}

object Phones {
    // All CPU numbers here count from this 1,000 mark. When Score.REFERENCE changes, they must be scored again.
    const val MARK = "S25 Ultra, version 2"

    // Up to version 0.9.0 the app didn't ask for the power mode. It was never public then, so results from it are from the
    // phones of VST, and their modes are known: normal, except these CPU tests of 27 Dec 2026. Two of the OPPO are known by
    // their exact time, three of the Redmi by the minute, and the
    // three made on purpose in both modes that evening by their two scores.
    val HIGH_PERFORMANCE = setOf(1798393304369L, 1798397549338L)
    private val REDMI_ULTIMATE = listOf(1_798_325_880_000L, 1_798_326_060_000L, 1_798_366_680_000L)
    private val BY_SCORE = mapOf(
        Triple(Brand.OPPO, 1110, 982) to Mode.HIGH, Triple(Brand.XIAOMI, 1036, 939) to Mode.HIGH, Triple(Brand.SAMSUNG, 836, 1024) to Mode.LIGHT,
    )

    /** The mode of a result from before version 0.9.5, or null when it isn't one of those. */
    fun oldMode(r: JSONObject): Mode? {
        val brand = brand(r)
        val time = r.optLong("time")
        if (!before095(r.optString("app"))) return null
        if (r.optString("test") == "cpu") {
            if (time in HIGH_PERFORMANCE || brand == Brand.XIAOMI && REDMI_ULTIMATE.any { time in it until it + 60_000 }) return Mode.HIGH
            BY_SCORE[Triple(brand, r.optInt("one_core"), r.optInt("all_cores"))]?.let { return it }
        }
        return Mode.NORMAL.takeIf { brand != Brand.OTHER }
    }

    private fun before095(app: String): Boolean {
        val (major, minor, patch) = (app.split(".").map { it.toIntOrNull() ?: return false } + listOf(0, 0, 0)).take(3)
        return app.isNotEmpty() && major * 10_000 + minor * 100 + patch < 905
    }

    /** Every phone on the Compare screen, those of VST first. */
    val all get() = TESTED + Community.phones

    // GPU: from the result files of 27 Dec 2026. Speed: the best full run. Heat: the full 20-minute run that started coolest.
    // CPU: from the result files of 28 Dec 2026, all with the CPU test of today (JOBS_VERSION 2). Never put an older CPU number here.
    val TESTED = listOf(
        Entry(
            "Samsung S26 Ultra", By.VST, Brand.SAMSUNG,
            Scores(
                one = Speed(1122, "1 run"), all = Speed(1065, "1 run"), cpuHeat = Kept(1084, 559, 52),
                gpu = Speed(1112, "1,099 to 1,112. 799 to 1,007 when warm"), gpuHeat = Kept(1130, 718, 64),
            ),
        ),
        Entry(
            "Samsung S25 Ultra", By.VST, Brand.SAMSUNG,
            Scores(
                one = Speed(1004, "3 runs, 997 to 1,004"), all = Speed(1006, "3 runs, 995 to 1,006"), cpuHeat = Kept(1034, 546, 53),
                gpu = Speed(1006, "996 to 1,006. Once 913"), gpuHeat = Kept(1024, 592, 58),
            ),
        ),
        Entry(
            "Redmi K100 Pro Max", By.VST, Brand.XIAOMI,
            Scores(
                one = Speed(714, "1 run"), all = Speed(950, "1 run"), cpuHeat = Kept(949, 513, 54),
                gpu = Speed(1009, "1,008 to 1,009"), gpuHeat = Kept(986, 751, 76),
            ),
            high = Scores(one = Speed(1076, "1 run"), all = Speed(1011, "1 run"), cpuHeat = Kept(1012, 538, 53)),
        ),
        Entry(
            "OPPO Find X10 Pro Max", By.VST, Brand.OPPO,
            Scores(
                one = Speed(731, "1 run"), all = Speed(890, "1 run"), cpuHeat = Kept(886, 612, 69),
                gpu = Speed(1531, "1,419 to 1,531. 1,328 when warm"), gpuHeat = Kept(1564, stopped = "closed by the phone after 17 min"),
            ),
            high = Scores(one = Speed(1241, "1 run"), all = Speed(1127, "1 run"), cpuHeat = Kept(1108, 578, 52)),
        ),
        Entry(
            "Pixel 10 Pro", By.VST, Brand.PIXEL,
            Scores(
                one = Speed(945, "2 runs, both 945"), all = Speed(812, "2 runs, 805 to 812"), cpuHeat = Kept(806, 501, 62),
                gpu = Speed(599, "595 to 599"), gpuHeat = Kept(594, 481, 81),
            ),
            about = "Developer preview of Android",
        ),
    )
}
