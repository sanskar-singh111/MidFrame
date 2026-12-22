package com.midframe.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Runs the engine as fast as it can on decoded video frames, off screen, and
 * reports GPU time per pass. The GPU is kept busy so it holds its high clock.
 */
class BenchmarkActivity : Activity() {
    private companion object {
        val SIZES = listOf(540, 720, 1080)
        const val PARTS = 3        // stretches of the video, so more than one moment is measured
        const val FRAMES = 16      // decoded frames kept per stretch, played back and forth
        const val WARMUP = 30      // pairs not counted while the clock ramps up
        const val PAIRS = 60       // pairs counted per stretch
        val ORDER = listOf("copy", "hud", "down", "search coarse", "median coarse", "search fine", "median fine", "stats", "warp")
    }

    private lateinit var out: TextView
    @Volatile private var stopped = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column {
            text("Benchmark").textSize = 22f
            out = text(mono = true)
        }
        if (state == null) thread {
            try {
                run(intent.getBooleanExtra("fences", false))
            } catch (e: Exception) {
                report(out, "FAILED: $e")
            }
        }
    }

    override fun onDestroy() {
        stopped = true
        super.onDestroy()
    }

    private fun run(forceFences: Boolean) {
        val gl = Native.create(assets)
        try {
            report(out, Native.gpuName(gl))
            for (size in SIZES) if (!stopped) measure(gl, size, forceFences)
            report(out, if (stopped) "Stopped." else "Benchmark done.")
        } finally {
            Native.destroy(gl)
        }
    }

    private fun measure(gl: Long, size: Int, forceFences: Boolean) {
        val decoder = VideoDecoder(this, videoUri!!, Native.videoTexture(gl), loopLengthUs(this, videoUri!!))
        try {
            val (w, h) = decoder.sizeFor(size)
            check(Native.setup(gl, w, h, FRAMES, forceFences)) { Native.error(gl) }
            if (size == SIZES[0]) {
                report(out, "Video ${decoder.width}x${decoder.height}, ${decoder.mime}")
                report(out, when (Native.timerState(gl)) {
                    3 -> "Timing: GPU timers (GL_EXT_disjoint_timer_query)"
                    1 -> "Timing: fences, by request (this phone has GPU timers)"
                    else -> "Timing: fences, this phone has NO GPU timers. Less exact."
                })
            }
            val whole = mutableListOf<Float>()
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
                    repeat(WARMUP) { pair(perPass) }
                    Native.finishTimings(gl)
                    Native.timings(gl)
                    val start = System.nanoTime()
                    repeat(PAIRS) { pair(perPass) }
                    Native.finishTimings(gl)
                    if (!perPass) wallNs += System.nanoTime() - start
                    for ((name, values) in Native.timings(gl)) {
                        if (perPass) passes.getOrPut(name) { mutableListOf() } += values.toList()
                        else whole += values.toList()
                    }
                }
                // The same work timed from the CPU side, as a check on the timers.
                Native.useFences(gl, true)
                repeat(PAIRS) { pair(false) }
                Native.timings(gl)["engine"]?.let { fenced += it.toList() }
                Native.useFences(gl, forceFences)
            }
            val lines = StringBuilder("\n${w}x$h, full speed, GPU ms    median     p95\n")
            fun row(name: String, v: List<Float>) { lines.append("  %-26s %7.3f %7.3f\n".format(name, v.median(), v.percentile(0.95))) }
            row("ONE GENERATED FRAME", whole)
            row("same, timed with fences", fenced)
            row("video copy (separate)", copies)
            lines.append("  passes, from a separate run:\n")
            for (name in ORDER) passes[name]?.let { row("  $name", it) }
            lines.append("  sum of pass medians        %7.3f\n".format(passes.values.map { it.median() }.sum()))
            lines.append("  wall time per frame        %7.3f   (%d frames, %d flagged by driver)".format(
                wallNs / 1e6 / (PARTS * PAIRS), whole.size, Native.flaggedTimings(gl)))
            report(out, lines.toString())
        } finally {
            decoder.close()
        }
    }
}
