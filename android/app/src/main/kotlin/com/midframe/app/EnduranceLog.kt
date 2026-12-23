package com.midframe.app

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One CSV row per second in Download/MidFrame. Written as it goes, so a crash loses nothing. */
class EnduranceLog(context: Context) {
    companion object {
        const val SECONDS = 600
    }

    val name = "endurance_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
    private val out = context.contentResolver.run {
        val uri = insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/MidFrame")
        })
        openOutputStream(uri!!)!!
    }
    private val firstMinute = mutableListOf<Float>()
    private val lastMinute = mutableListOf<Float>()
    private val all = mutableListOf<Float>()
    private val generated = mutableListOf<Int>()
    private val levels = mutableListOf<Int>()
    private val temperatures = mutableListOf<Float>()
    private var missed = 0
    private var dropped = 0
    private var worstThermal = 0
    var rows = 0
        private set

    init {
        out.write(("second,engine_median_ms,engine_p95_ms,video_copy_median_ms,screen_draw_median_ms,frames_timed,gpu_mhz," +
            "thermal_status,thermal_headroom,battery_c,battery_percent,plugged,screen_hz,shown_fps,generated_fps,missed,dropped,clock_steps,picture_minus_sound_ms\n").toByteArray())
    }

    fun add(r: Player.Report, hz: Double, thermal: Int, headroom: Float, batteryC: Float, batteryPercent: Int, plugged: Boolean) {
        rows++
        all += r.engineMs
        if (rows <= 60) firstMinute += r.engineMs
        if (rows > SECONDS - 60) lastMinute += r.engineMs
        generated += r.generatedShown
        levels += batteryPercent
        temperatures += batteryC
        missed += r.missed
        dropped += r.dropped
        worstThermal = maxOf(worstThermal, thermal)
        out.write("%d,%.3f,%.3f,%.3f,%.3f,%d,%s,%d,%.3f,%.1f,%d,%d,%.2f,%d,%d,%d,%d,%d,%.2f\n".format(Locale.US,
            rows, r.engineMs.median(), r.engineMs.percentile(0.95), r.copyMs.median(), r.drawMs.median(), r.engineMs.size, gpuMhz(),
            thermal, headroom, batteryC, batteryPercent, if (plugged) 1 else 0, hz, r.shown, r.generatedShown, r.missed, r.dropped, r.clockSteps,
            r.soundErrorMs.median()).toByteArray())
        out.flush()
    }

    /** Empty when the phone does not let apps read it, which is the usual case. */
    private fun gpuMhz(): String = File("/sys/class/devfreq").listFiles().orEmpty()
        .filter { "mali" in it.name || "gpu" in it.name || "kgsl" in it.name }
        .firstNotNullOfOrNull { runCatching { File(it, "cur_freq").readText().trim().toLong() }.getOrNull() }
        ?.let { (it / 1_000_000).toString() } ?: ""

    fun summary(): String {
        val first = firstMinute.median()
        val last = lastMinute.median()
        return "Endurance run done: $rows s, ${all.size} generated frames timed\n" +
            "engine median %.3f ms, p95 %.3f ms\n".format(all.median(), all.percentile(0.95)) +
            "first minute %.3f ms, last minute %.3f ms, change %+.1f%%\n".format(first, last, (last / first - 1) * 100) +
            "generated frames shown per second: %.1f in the first minute, %.1f in the last, lowest second %d\n".format(
                generated.take(60).average(), generated.takeLast(60).average(), generated.min()) +
            "battery %d%% to %d%%, %.1f C to %.1f C, highest %.1f C\n".format(
                levels.first(), levels.last(), temperatures.first(), temperatures.last(), temperatures.max()) +
            "missed $missed, dropped $dropped, highest thermal status $worstThermal\n" +
            "saved as Download/MidFrame/$name"
    }

    fun close() = out.close()
}
