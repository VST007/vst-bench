package com.vst.bench

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What the phone lets an app read, without any permission. */
class Phone(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)

    class Reading(val batteryC: Double, val level: Int, val charging: Boolean, val status: Int, val headroom: Double?, val mhz: List<Int>, val chips: List<Double?>, val gpus: List<Double?>) {
        /** The hottest CPU sensor, or null when the phone hides them. */
        val chipC = chips.filterNotNull().maxOrNull()
        val gpuC = gpus.filterNotNull().maxOrNull()

        fun json(): JSONObject = JSONObject().put("battery_c", batteryC).put("level", level).put("charging", charging)
            .put("thermal_status", status).put("headroom", headroom ?: JSONObject.NULL).put("mhz", JSONArray(mhz))
            .put("chip_c", chipC ?: JSONObject.NULL).put("chips", JSONArray(chips.map { it ?: JSONObject.NULL }))
            .put("gpu_c", gpuC ?: JSONObject.NULL).put("gpus", JSONArray(gpus.map { it ?: JSONObject.NULL }))
    }

    fun read(): Reading {
        val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun int(key: String) = b?.getIntExtra(key, 0) ?: 0
        return Reading(
            int(BatteryManager.EXTRA_TEMPERATURE) / 10.0,
            100 * int(BatteryManager.EXTRA_LEVEL) / maxOf(1, int(BatteryManager.EXTRA_SCALE)),
            int(BatteryManager.EXTRA_PLUGGED) != 0,
            power.currentThermalStatus,
            // Android's own reading: 1.0 means heavy slowing down begins. Many phones don't give it.
            power.getThermalHeadroom(0).takeIf { it.isFinite() && it > 0 }?.toDouble(),
            (0 until CORES).map { read("$CPU$it/cpufreq/scaling_cur_freq")?.toIntOrNull()?.div(1000) ?: 0 },
            SENSORS.map { Temperature.celsius(read("$ZONE${it.first}/temp")) },
            GPU_SENSORS.map { Temperature.celsius(read("$ZONE${it.first}/temp")) },
        )
    }

    fun batterySaver() = power.isPowerSaveMode

    fun json(): JSONObject = JSONObject()
        .put("brand", Build.MANUFACTURER).put("model", Build.MODEL).put("device", Build.DEVICE)
        .put("chip", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}").put("cores", CORES)
        .put("max_mhz", JSONArray(topSpeeds().map { it ?: 0 }))
        .put("android", Build.VERSION.RELEASE_OR_CODENAME).put("build", Build.DISPLAY).put("patch", Build.VERSION.SECURITY_PATCH)
        .put("battery_saver", batterySaver())
        .put("chip_sensors", JSONArray(SENSORS.map { it.second }))
        .put("gpu_sensors", JSONArray(GPU_SENSORS.map { it.second }))

    companion object {
        private const val CPU = "/sys/devices/system/cpu/cpu"
        private const val ZONE = "/sys/class/thermal/thermal_zone"

        private fun read(path: String) = runCatching { File(path).readText().trim() }.getOrNull()

        /** Number and name of every temperature sensor of this kind. One that sleeps now (OPPO: gpu0) may wake up during a test. */
        private fun sensors(wanted: (String) -> Boolean) =
            (0 until 200).mapNotNull { n -> read("$ZONE$n/type")?.takeIf(wanted)?.let { n to it } }

        /** Name and raw value of every temperature sensor. The value is null when the phone blocks it, and empty when the sensor sleeps. */
        fun zones() = sensors { true }.map { it.second to (read("$ZONE${it.first}/temp") ?: "".takeIf { _ -> allowed(it.first) }) }

        /** A sleeping sensor gives an error too, so this asks for the right to read it and not for a value. */
        private fun allowed(zone: Int) = File("$ZONE$zone/temp").canRead()

        /** Does this phone let apps read its CPU or GPU temperature? Also true while the sensor sleeps. */
        fun gives(gpu: Boolean) = (if (gpu) GPU_SENSORS else SENSORS).any { allowed(it.first) }

        /** Top speed of every core in MHz, null when hidden. */
        fun topSpeeds() = (0 until CORES).map { n -> read("$CPU$n/cpufreq/cpuinfo_max_freq")?.toIntOrNull()?.div(1000)?.takeIf { it > 0 } }
        private val SENSORS by lazy { sensors(Temperature::isCpu) }
        private val GPU_SENSORS by lazy { sensors(Temperature::isGpu) }

        private fun property(name: String) = runCatching {
            ProcessBuilder("getprop", name).start().inputStream.bufferedReader().use { it.readText().trim() }
        }.getOrNull()?.takeIf { it.isNotEmpty() }

        /** The name on the box where the phone tells it (Xiaomi, OPPO), else the model. Not the name that the owner gave it. */
        val NAME by lazy { Info.phone(Build.BRAND, Build.MODEL, property("ro.product.marketname") ?: property("ro.vendor.oplus.market.name")) }
        val CORES = Runtime.getRuntime().availableProcessors()
        val STATUS = WARNINGS
    }
}
