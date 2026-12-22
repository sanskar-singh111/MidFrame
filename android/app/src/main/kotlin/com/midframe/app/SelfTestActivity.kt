package com.midframe.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import kotlin.concurrent.thread
import kotlin.math.abs

/** Draws the bench scenes on this phone, hides every second frame and scores the rebuilt ones. */
class SelfTestActivity : Activity() {
    // Average PSNR of the Linux bench for the same 41 frames.
    private val scenes = listOf(Triple(0, "run", 43.24), Triple(1, "flick", 36.44))
    private lateinit var out: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column {
            text("Self-test").textSize = 22f
            text("1280x720, 120 fps timing, 41 frames. Every second frame is hidden and rebuilt.")
            out = text(mono = true)
        }
        if (state == null) thread { run() }
    }

    private fun run() {
        val gl = Native.create(assets)
        report(out, Native.gpuName(gl))
        for ((id, name, expected) in scenes) {
            // A fresh engine each time, so no history leaks between scenes. All frames
            // are drawn into one texture, so the engine has to copy them.
            val psnr = if (Native.setup(gl, 1280, 720, 1, false, true)) Native.selfTest(gl, id, 41).toList() else emptyList()
            if (psnr.isEmpty()) {
                report(out, "$name: FAILED, ${Native.error(gl)}")
                continue
            }
            note("$name, each frame: " + psnr.joinToString(" ") { "%.2f".format(it) })
            val diff = psnr.average() - expected
            report(out, "%-5s %.2f dB average, %.2f worst, %d frames\n      expected %.2f, difference %+.2f: %s".format(
                name, psnr.average(), psnr.min(), psnr.size, expected, diff,
                if (abs(diff) <= 0.5) "OK" else "TOO FAR, precision bug"))
        }
        Native.destroy(gl)
        report(out, "Self-test done.")
    }
}
