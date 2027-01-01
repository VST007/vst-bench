package com.vst.bench

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/** Runs one test at a time on its own thread and saves the result. */
object Runner {
    const val HEAT_SECONDS = 20 * 60 // the standard; shorter runs are never compared with it
    val HEAT_MINUTES = listOf(5, 10, 20)
    const val SAMPLE_MS = 10_000
    const val GPU_SECONDS = 60
    const val GPU_WIDTH = 2560
    const val MAX_BATTERY_C = 50.0
    const val MIN_LEVEL = 10

    @Volatile var running = false; private set
    @Volatile var test = ""; private set
    @Volatile var planned = 0; private set
    @Volatile var slots = 1; private set
    @Volatile var step = ""; private set
    @Volatile var progress = 0f; private set
    @Volatile var samples = listOf<Double>(); private set
    @Volatile var problem: String? = null; private set
    /** The temperatures just before the test. */
    @Volatile var before: Phone.Reading? = null; private set
    /** The temperatures after the newest sample, and its raw speed. Only for the screen. */
    @Volatile var latest: Phone.Reading? = null; private set
    @Volatile var rate = 0.0; private set
    @Volatile private var cancelledBy: String? = null

    private class Stopped(why: String) : Exception(why)

    // A phone that gets too hot may close the app before a result is saved. So every sample is also written here right away.
    private fun unfinished(context: Context) = File(context.filesDir, "unfinished.jsonl")
    @Volatile private var journal: File? = null

    private fun note(line: JSONObject) {
        val file = journal ?: return
        runCatching { FileOutputStream(file, true).use { it.write("$line\n".toByteArray()); it.fd.sync() } }
    }

    /** Saves what is left of a test that the phone cut off. */
    fun recover(context: Context) {
        val file = unfinished(context)
        if (running || !file.exists()) return
        runCatching {
            val result = rebuild(file.readLines()) ?: return@runCatching
            val saved = results(context).takeIf { it.exists() }?.readLines()?.lastOrNull()?.let { runCatching { JSONObject(it).optLong("time") }.getOrNull() }
            if (saved == result.getLong("time")) return@runCatching // cut off just after saving
            exits(context).lastOrNull { it.timestamp >= result.getLong("time") }?.let {
                result.put("exit", JSONObject().put("reason", it.reason).put("description", it.description ?: "").put("time", it.timestamp))
            }
            results(context).appendText("$result\n")
        }
        file.delete()
    }

    /** How Android closed this app the last times, newest first. */
    fun exits(context: Context) =
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 8)

    fun results(context: Context) = File(context.filesDir, "results.jsonl")

    /** Changes one thing in the results that were made at [times]. */
    fun change(context: Context, times: Set<Long>, key: String, value: String?) = rewrite(context) { changeLines(it, times, key, value) }

    /** Deletes only the result that was made at [time]. */
    fun delete(context: Context, time: Long) = rewrite(context) { withoutResult(it, time) }

    /** Written to a new file first, so a full storage can't cost any results. */
    private fun rewrite(context: Context, change: (List<String>) -> List<String>) {
        val file = results(context)
        val fresh = File(context.filesDir, "results.new")
        val lines = change(file.readLines())
        FileOutputStream(fresh).use { it.write(lines.joinToString("") { l -> "$l\n" }.toByteArray()); it.fd.sync() }
        check(fresh.renameTo(file)) { "the file couldn't be replaced" }
    }

    /** [first]: the temperatures from before the speed check, which heats the chip. */
    fun cpu(context: Context, jobMs: Int = 5000, first: Phone.Reading? = null) = start(context, "cpu", first = first) { _, result ->
        val total = 2f * Score.JOBS.size
        val ran = JSONArray()
        for ((name, threads, reference) in listOf(
            Triple("one_core", 1, Score.ONE_CORE), Triple("all_cores", Phone.CORES, Score.ALL_CORES),
        )) {
            val rates = DoubleArray(Score.JOBS.size) { job ->
                step = "${if (threads == 1) "One core" else "All $threads cores"}: ${Score.JOBS[job]}"
                progress = (job + if (threads == 1) 0 else Score.JOBS.size) / total
                work(job, threads, jobMs).also {
                    if (name == "one_core") ran.put(JSONObject().put("job", Score.JOBS[job]).put("cores", JSONArray(Native.ranOn().toList().chunked(3) { (core, seen, mhz) ->
                        JSONObject().put("core", core).put("seen", seen).put("mhz", mhz)
                    })))
                }
            }
            if (name == "one_core") result.put("one_core_ran", ran)
            result.put("${name}_rates", JSONArray(rates)).put(name, Score.of(rates, reference).roundToInt())
        }
    }

    /** [ready]: what the user said before the start (Ready.kt), saved with the result. */
    fun heat(context: Context, seconds: Int = HEAT_SECONDS, sampleMs: Int = SAMPLE_MS, ready: Map<String, Any> = mapOf()) = start(context, "heat", ready) { phone, result ->
        val speeds = mutableListOf<IntArray>() // of every core, once for every job
        measure(phone, result, seconds, sampleMs, Score.ALL_CORES, { row ->
            row.put("work_mhz", JSONArray(List(Phone.CORES) { core -> speeds.map { it[core] }.filter { it > 0 }.let { if (it.isEmpty()) 0 else it.average().roundToInt() } }))
        }) {
            speeds.clear()
            DoubleArray(Score.JOBS.size) { job -> work(job, Phone.CORES, sampleMs / Score.JOBS.size, watchAll = true).also { speeds += Native.coreSpeeds() } }
        }
    }

    /** One scene for both GPU tests. Every phone draws 2560x1440; only the emulator uses a smaller width. */
    fun gpu(context: Context, heat: Boolean, seconds: Int = if (heat) HEAT_SECONDS else GPU_SECONDS, sampleMs: Int = SAMPLE_MS, width: Int = GPU_WIDTH, ready: Map<String, Any> = mapOf()) =
        start(context, if (heat) "gpu_heat" else "gpu", ready) { phone, result ->
            val height = width * 9 / 16
            result.put("width", width).put("height", height)
            step = "Building the 3D scene"
            try {
                val error = Native.gpuOpen(width, height)
                result.put("gpu_name", Native.gpuName())
                if (error.isNotEmpty()) throw Stopped("the 3D scene didn't start: $error")
                result.put("picture_off", picture(result))
                frames(minOf(3000, sampleMs)) // warm-up, not counted
                measure(phone, result, seconds, sampleMs, Score.GPU) {
                    doubleArrayOf(frames(sampleMs)).also { result.put("picture_off_end", picture(result)) }
                }
            } finally {
                Native.gpuClose()
            }
        }

    /** Measures again and again, with a look at the temperatures and the safety stops after every sample. [more] adds to what is saved of a sample. */
    private fun measure(phone: Phone, result: JSONObject, seconds: Int, sampleMs: Int, reference: DoubleArray, more: (JSONObject) -> Unit = {}, sample: () -> DoubleArray) {
        val gpu = Score.isGpu(test)
        val log = JSONArray()
        note(JSONObject(result.toString()).put("seconds_planned", seconds).put("sample_ms", sampleMs))
        result.put("seconds_planned", seconds).put("sample_ms", sampleMs).put("samples", log)
        planned = seconds; slots = seconds * 1000 / sampleMs
        val speeds = mutableListOf<Double>()
        val begin = System.nanoTime()
        fun elapsed() = (System.nanoTime() - begin) / 1e9
        try {
            while (elapsed() < seconds) {
                val rates = sample()
                val score = Score.of(rates, reference)
                val now = phone.read()
                latest = now; rate = rates[0]
                samples = samples + score
                speeds += rates[0]
                val row = now.json().put("t", elapsed().roundToInt()).put("score", score.roundToInt()).put("rates", JSONArray(rates)).also(more)
                log.put(row)
                note(row)
                progress = (elapsed() / seconds).toFloat().coerceAtMost(1f)
                val chip = if (gpu && now.gpuC != null) "GPU %.1f °C, ".format(Locale.US, now.gpuC) else now.chipC?.let { "Chip %.1f °C, ".format(Locale.US, it) } ?: ""
                step = (if (gpu) "%.1f frames per second\n".format(Locale.US, rates[0]) else "") +
                    "${chip}battery ${now.batteryC} °C now\nHeat warning from phone: ${if (now.status == 0) "none given" else warningName(now.status)}"
                if (now.batteryC >= MAX_BATTERY_C) throw Stopped("too hot: battery at ${now.batteryC} °C")
                if (now.status >= PowerManager.THERMAL_STATUS_EMERGENCY) throw Stopped("too hot: Android gave an emergency warning")
                if (now.level < MIN_LEVEL) throw Stopped("battery under $MIN_LEVEL%")
            }
            if (test == "gpu") result.put("gpu", samples.average().roundToInt()).put("fps", speeds.average())
        } finally {
            result.put("seconds", elapsed().roundToInt())
            if (Score.isHeat(test)) putHeat(result, samples)
        }
    }

    private fun frames(millis: Int): Double {
        val fps = if (cancelledBy != null) -2.0 else Native.gpuRun(millis)
        if (cancelledBy != null || fps == -2.0) throw Stopped(cancelledBy ?: "stopped")
        if (fps <= 0) throw Stopped("the GPU gave up")
        return fps
    }

    /** Is the scene really drawn, and drawn right? A wrong one is saved in small, to find out why. */
    private fun picture(result: JSONObject): Double {
        val off = Native.gpuCheck()
        if (off < 0) {
            result.put("picture_seen", JSONArray(Native.gpuSeen()))
            throw Stopped("the GPU drew a wrong picture (${-off})")
        }
        return off
    }

    fun stop(why: String) {
        if (!running) return
        cancelledBy = why
        Native.cancel(true)
    }

    private fun work(job: Int, threads: Int, millis: Int, watchAll: Boolean = false): Double {
        val rate = if (cancelledBy != null) -2.0 else Native.run(job, threads, millis, watchAll)
        if (cancelledBy != null || rate == -2.0) throw Stopped(cancelledBy ?: "stopped")
        if (rate <= 0) throw Stopped("the phone got a wrong answer in ${Score.JOBS[job]}")
        return rate
    }

    private fun start(context: Context, test: String, more: Map<String, Any> = mapOf(), first: Phone.Reading? = null, body: (Phone, JSONObject) -> Unit) {
        if (running) return
        recover(context)
        this.test = test
        running = true; before = null; latest = null; rate = 0.0; planned = 0; cancelledBy = null; problem = null; samples = listOf(); progress = 0f; step = "Starting"
        Updater.stop() // never a check or a download next to a test
        Native.cancel(false)
        val app = context.applicationContext
        journal = unfinished(app).also { it.delete() }
        Thread({
            val phone = Phone(app)
            val start = (first ?: phone.read()).also { before = it }
            val result = JSONObject().put("test", test).put("app", BuildConfig.VERSION_NAME.substringBefore('-')).put("reference", Score.reference(test))
                .apply { if (!Score.isGpu(test)) put("jobs", Score.JOBS_VERSION) }
                .put("time", System.currentTimeMillis()).put("phone", phone.json()).put("before", start.json())
                .apply { for ((key, value) in more) put(key, value) }
            try {
                body(phone, result)
                result.put("ended", "complete")
            } catch (e: Exception) {
                problem = if (e is Stopped) e.message else "error: $e"
                result.put("ended", problem)
            }
            result.put("after_test", phone.read().json())
            try {
                results(app).appendText("$result\n")
                unfinished(app).delete()
            } catch (e: Exception) {
                problem = "couldn't save the result: $e"
            }
            running = false
        }, "bench").start()
    }
}
