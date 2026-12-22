package com.midframe.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Runs the engine as fast as it can on decoded video frames, off screen, and
 * reports GPU time per pass. The phone changes the GPU clock on its own, even
 * now, so a fixed piece of arithmetic is timed next to every frame. Frames where
 * it ran as fast as it ever did count as "at full GPU speed".
 */
class BenchmarkActivity : Activity() {
    private companion object {
        val SIZES = listOf(540, 720, 1080)
        const val PARTS = 3        // stretches of the video, so more than one moment is measured
        const val FRAMES = 16      // decoded frames kept per stretch, played back and forth
        const val WARMUP_MS = 700  // not counted, the GPU clock takes a while to climb after a pause
        const val PAIRS = 150      // pairs counted per stretch
        const val FULL_SPEED = 1.06f  // slowest probe that counts, relative to the best
        val ORDER = listOf("copy", "hud", "down", "search coarse", "median coarse", "search fine", "median fine", "warp")
    }

    private lateinit var out: TextView
    @Volatile private var stopped = false
    private var described = false
    private var best = Float.MAX_VALUE  // fastest speed probe so far, in ms

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column {
            text("Benchmark").textSize = 22f
            out = text(mono = true)
        }
        if (state == null) thread {
            try {
                run(intent.getBooleanExtra("fences", false), intent.getBooleanExtra("copy", false))
            } catch (e: Exception) {
                report(out, "FAILED: $e")
            }
        }
    }

    override fun onDestroy() {
        stopped = true
        super.onDestroy()
    }

    private fun run(forceFences: Boolean, copyInput: Boolean) {
        val gl = Native.create(assets)
        try {
            report(out, Native.gpuName(gl))
            report(out, if (copyInput) "The engine copies every frame" else "The engine reads the slots directly")
            best = getPreferences(MODE_PRIVATE).getFloat("best", best)  // from earlier runs on this phone
            // Extras for test scripts: adb shell am start ... --ei size 720 --ez copy true
            val only = intent.getIntExtra("size", 0)
            for (size in if (only > 0) listOf(only) else SIZES) if (!stopped) measure(gl, size, forceFences, copyInput)
            getPreferences(MODE_PRIVATE).edit().putFloat("best", best).apply()
            report(out, if (stopped) "Stopped." else "Benchmark done.")
        } finally {
            Native.destroy(gl)
        }
    }

    private fun measure(gl: Long, size: Int, forceFences: Boolean, copyInput: Boolean) {
        val decoder = VideoDecoder(this, videoUri!!, Native.videoTexture(gl), loopLengthUs(this, videoUri!!))
        try {
            val (w, h) = decoder.sizeFor(size)
            check(Native.setup(gl, w, h, FRAMES, forceFences, copyInput)) { Native.error(gl) }
            if (!described) {
                described = true
                report(out, "Video ${decoder.width}x${decoder.height}, ${decoder.mime}")
                report(out, when (Native.timerState(gl)) {
                    3 -> "Timing: GPU timers (GL_EXT_disjoint_timer_query)"
                    1 -> "Timing: fences, by request (this phone has GPU timers)"
                    else -> "Timing: fences, this phone has NO GPU timers. Less exact."
                })
            }
            val whole = mutableListOf<Float>()
            val wholeProbe = mutableListOf<Float>()
            val fenced = mutableListOf<Float>()
            val copies = mutableListOf<Float>()
            val passes = mutableMapOf<String, MutableList<Float>>()
            var wallNs = 0L
            val matrix = FloatArray(16)
            var step = 0
            fun pair(perPass: Boolean) {
                val k = step++ % (2 * FRAMES - 2)
                Native.process(gl, if (k < FRAMES) k else 2 * FRAMES - 2 - k, true, perPass)
                Native.throttle(gl)
            }
            for (part in 0 until PARTS) {
                if (stopped) return
                for (slot in 0 until FRAMES) {
                    decoder.next(matrix)
                    Native.copyVideo(gl, slot, matrix)
                    Native.throttle(gl)
                }
                Native.finishTimings(gl)
                Native.timings(gl)["video copy"]?.let { copies += it.toList() }
                step = 0
                for (perPass in listOf(false, true)) {
                    val warm = System.nanoTime() + WARMUP_MS * 1_000_000L
                    while (System.nanoTime() < warm) pair(perPass)
                    Native.finishTimings(gl)
                    Native.timings(gl)
                    val start = System.nanoTime()
                    repeat(PAIRS) { pair(perPass) }
                    Native.finishTimings(gl)
                    if (!perPass) wallNs += System.nanoTime() - start
                    val timings = Native.timings(gl)
                    for ((name, values) in timings) {
                        if (perPass) passes.getOrPut(name) { mutableListOf() } += values.toList()
                        else if (name == "engine") whole += values.toList()
                        else wholeProbe += values.toList()
                    }
                }
                // The same work timed from the CPU side, as a check on the timers.
                Native.useFences(gl, true)
                repeat(PAIRS) { pair(false) }
                Native.timings(gl)["engine"]?.let { fenced += it.toList() }
                Native.useFences(gl, forceFences)
            }
            val passProbe = passes.remove("speed probe")!!
            best = minOf(best, (wholeProbe + passProbe).percentile(0.02))
            fun List<Float>.fast(probe: List<Float>) = filterIndexed { i, _ -> probe[i] <= FULL_SPEED * best }
            val lines = StringBuilder("\n${w}x$h, GPU ms               all frames        at full GPU speed\n")
            lines.append("                            median     p95    median     p95\n")
            fun row(name: String, v: List<Float>, fast: List<Float>? = null) {
                lines.append("  %-22s %7.3f %7.3f".format(name, v.median(), v.percentile(0.95)))
                if (fast != null) lines.append("   %7.3f %7.3f  (%d of %d)".format(fast.median(), fast.percentile(0.95), fast.size, v.size))
                lines.append("\n")
            }
            row("ONE GENERATED FRAME", whole, whole.fast(wholeProbe))
            row("same, with fences", fenced)
            row("video copy (separate)", copies)
            lines.append("  passes, from a separate run:\n")
            for (name in ORDER) passes[name]?.let { row("  $name", it, it.fast(passProbe)) }
            lines.append("  sum of pass medians    %7.3f           %7.3f\n".format(
                passes.values.map { it.median() }.sum(), passes.values.map { it.fast(passProbe).median() }.sum()))
            lines.append("  speed probe: best %.4f, median %.4f\n".format(best, wholeProbe.median()))
            lines.append("  wall time per frame    %7.3f   (%d timings flagged by driver)".format(
                wallNs / 1e6 / (PARTS * PAIRS), Native.flaggedTimings(gl)))
            report(out, lines.toString())
        } finally {
            decoder.close()
        }
    }
}
