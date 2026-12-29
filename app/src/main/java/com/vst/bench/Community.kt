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

    private const val PEOPLE = 2 // that many people have to agree, else a score doesn't show
    private const val MOST = 200_000 // characters. The real list is far smaller

    private fun file(context: Context) = File(context.filesDir, "phones.json")

    fun open(context: Context) { phones = runCatching { parse(file(context).readText()) }.getOrNull() ?: listOf() }

    /** Keeps a new list, but only one that can be read. Else the last good one stays. */
    fun save(context: Context, text: String): Boolean {
        val found = parse(text) ?: return false
        phones = found
        runCatching { file(context).writeText(text) }
        return true
    }

    /** Null: not a list of phones. Leaves out every score with impossible numbers, from too few people or for another 1,000 mark. */
    fun parse(text: String): List<Entry>? = runCatching {
        if (text.length > MOST) return null
        val all = JSONObject(text)
        if (all.getInt("format") != 1) return null
        val cpu = all.optString("cpu_mark") == Phones.MARK
        val gpu = all.optString("gpu_mark") == Score.GPU_REFERENCE
        val list = all.getJSONArray("phones")
        (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { p ->
            val name = p.optString("name").trim().take(40)
            val e = Entry(name, By.COMMUNITY, brandOf(p.optString("maker"), p.optString("model")), scores(p.optJSONObject("normal"), cpu, gpu), scores(p.optJSONObject("high"), cpu, gpu))
            e.takeIf { name.isNotEmpty() && Kind.entries.any { k -> k.has(e, false) || k.has(e, true) } }
        }
    }.getOrNull()

    private fun scores(o: JSONObject?, cpu: Boolean, gpu: Boolean): Scores {
        fun part(name: String, on: Boolean) = o?.optJSONObject(name)?.takeIf { on && it.optInt("people") >= PEOPLE }
        fun n(v: Int) = "%,d".format(Locale.US, v)
        fun speed(name: String, on: Boolean) = part(name, on)?.let {
            val low = it.optInt("low")
            val best = it.optInt("best")
            if (low !in 1..best || best > 20_000) null
            else Speed(best, "${it.getInt("people")} people, " + if (low == best) "all ${n(best)}" else "${n(low)} to ${n(best)}")
        }
        fun kept(name: String, on: Boolean) = part(name, on)?.let {
            val peak = it.optInt("peak")
            val after = it.optInt("after")
            if (after !in 1..peak || peak > 20_000) null else Kept(peak, after, Math.round(100f * after / peak))
        }
        return Scores(speed("one", cpu), speed("all", cpu), speed("gpu", gpu), kept("cpu_heat", cpu), kept("gpu_heat", gpu))
    }
}
