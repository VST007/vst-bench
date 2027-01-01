package com.vst.bench

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Phones that other people tested. VST puts them into phones.json in the public repo by hand, and the app gets that list
 * together with the check for updates. No Android in [parse], so it can be tested on a computer.
 */
object Community {
    /** Always empty until VST approves a first phone. */
    var phones = listOf<Entry>(); private set

    /** What helps on phones of a maker, for the speed check before the CPU test. Empty for most: the app knows the big ones itself. */
    var steps = mapOf<String, List<String>>(); private set
    /** When this list came from the internet, or null when there is none yet. */
    var updated: Long? = null; private set

    /** Two people agree when their scores are at most this far apart. The same rule is in ci/check_sent.py. */
    const val APART = 0.05
    private const val MOST = 200_000 // characters. The real list is far smaller

    private fun file(context: Context) = File(context.filesDir, "phones.json")

    fun open(context: Context) {
        val text = runCatching { file(context).readText() }.getOrNull() ?: ""
        phones = parse(text) ?: listOf()
        steps = parseSteps(text)
        updated = file(context).lastModified().takeIf { it > 0 }
    }

    /** Keeps a new list, but only one that can be read. Else the last good one stays. */
    fun save(context: Context, text: String): Boolean {
        val found = parse(text) ?: return false
        phones = found
        steps = parseSteps(text)
        updated = System.currentTimeMillis()
        runCatching { file(context).writeText(text) }
        return true
    }

    /**
     * Null: not a list of phones. Leaves out every score with impossible numbers or for another 1,000 mark.
     * "people" is how many agree. Version 0.9.9 shows a score only from 2 people on, so scores that don't agree have
     * "people": 1 and say in "sent" how many there are.
     */
    fun parse(text: String): List<Entry>? = runCatching {
        if (text.length > MOST) return null
        val all = JSONObject(text)
        if (all.getInt("format") != 1) return null
        val cpu = all.optString("cpu_mark") == Phones.MARK
        val gpu = all.optString("gpu_mark") == Score.GPU_REFERENCE
        val list = all.getJSONArray("phones")
        (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { p ->
            val name = p.optString("name").trim().take(40)
            fun of(mode: String) = scores(p.optJSONObject(mode), cpu, gpu)
            val e = Entry(name, By.COMMUNITY, brandOf(p.optString("maker"), p.optString("model")), of("normal"), of("high"), of("light"))
            e.takeIf { name.isNotEmpty() && Kind.entries.any { k -> Mode.entries.any { m -> k.has(e, m) } } }
        }
    }.getOrNull()

    /** "steps": {"motorola": ["Do this.", "Then that."]}. Versions before 0.9.11 don't read it. At most three short ones. */
    fun parseSteps(text: String): Map<String, List<String>> = runCatching {
        val all = JSONObject(text).optJSONObject("steps") ?: return mapOf()
        all.keys().asSequence().associate { maker ->
            val some = all.optJSONArray(maker)
            maker.lowercase(Locale.US) to (0 until (some?.length() ?: 0)).map { some!!.optString(it).trim().take(160) }.filter { it.isNotEmpty() }.take(3)
        }.filterValues { it.isNotEmpty() }
    }.getOrDefault(mapOf())

    private fun scores(o: JSONObject?, cpu: Boolean, gpu: Boolean): Scores {
        fun part(name: String, on: Boolean) = o?.optJSONObject(name)?.takeIf { on && it.optInt("people") >= 1 }
        fun n(v: Int) = "%,d".format(Locale.US, v)
        fun people(it: JSONObject) = maxOf(it.getInt("people"), it.optInt("sent")).let { p -> if (p == 1) "1 person" else "$p people" }
        fun speed(name: String, on: Boolean) = part(name, on)?.let {
            val low = it.optInt("low")
            val best = it.optInt("best")
            if (low !in 1..best || best > 20_000) return@let null
            val sure = it.getInt("people") >= 2 && best - low <= APART * low
            val range = if (low == best) "all ${n(best)}" else if (sure) "${n(low)} to ${n(best)}" else "${n(low)} and ${n(best)}"
            val who = people(it)
            val core = it.optInt("core").takeIf { c -> c in 1..100 }
            val ghz = it.optJSONArray("ghz")?.takeIf { g -> g.length() == 2 }?.let { g -> "%.1f of %.1f GHz".format(Locale.US, g.getDouble(0), g.getDouble(1)) }
            Speed(best, if (sure) "$who, $range" else if (who == "1 person") "1 person, not confirmed yet" else "$who, $range. Not confirmed yet", core, ghz, sure)
        }
        fun kept(name: String, on: Boolean) = part(name, on)?.let {
            val peak = it.optInt("peak")
            val after = it.optInt("after")
            val sure = it.getInt("people") >= 2
            if (after !in 1..peak || peak > 20_000) null
            else Kept(peak, after, Math.round(100f * after / peak), note = people(it) + if (sure) "" else ", not confirmed yet", confirmed = sure)
        }
        return Scores(speed("one", cpu), speed("all", cpu), speed("gpu", gpu), kept("cpu_heat", cpu), kept("gpu_heat", gpu))
    }
}
