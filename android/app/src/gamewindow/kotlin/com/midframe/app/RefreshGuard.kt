package com.midframe.app

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Surface
import java.io.File

/**
 * Notices when the phone runs its screen slower than MidFrame asked for, and gets it back. The phone can do that at
 * the start or when it takes the 60 fps game for the app in front. MidFrame then asks for 120 Hz again and has the helper
 * give the focus back to it, every 0.4 seconds until the screen is fast again.
 *
 * Writes refresh.csv: time in ns, what happened, the measured rate.
 */
class RefreshGuard(private val activity: Activity, private val surface: Surface, private val acts: Boolean) : Choreographer.FrameCallback {
    private companion object {
        const val FRAMES = 12         // the last intervals, 0.1 s at 120 Hz and 0.2 s at 60
        const val SLOW_NS = 10_500_000L
        const val AGAIN_NS = 400_000_000L
    }

    private val times = LongArray(FRAMES + 1)
    private var count = 0
    private var slowSince = 0L
    private var triedAt = 0L
    private var running = true
    private val file = File(activity.getExternalFilesDir(null), "refresh.csv").apply { delete() }
    private val ui = Handler(Looper.getMainLooper())

    init { Choreographer.getInstance().postFrameCallback(this) }

    override fun doFrame(now: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        times[count++ % times.size] = now
        if (count < times.size) return
        val steps = LongArray(FRAMES) { times[Math.floorMod(count - 1 - it, times.size)] - times[Math.floorMod(count - 2 - it, times.size)] }
        steps.sort()
        val step = steps[FRAMES / 2]
        if (step < SLOW_NS) {
            if (slowSince != 0L) note(now, "fast", step)
            slowSince = 0
            return
        }
        if (slowSince == 0L) {
            slowSince = now
            triedAt = 0
            note(now, "slow", step)
        }
        if (!acts || now - triedAt < AGAIN_NS) return
        triedAt = now
        ask()
        Touches.takeFocus()
        note(now, "asked", step)
    }

    /** The system ignores a wish that it already knows, so it is taken back first. */
    private fun ask() {
        if (Build.VERSION.SDK_INT < 31) return
        surface.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
        ui.post {
            if (running && surface.isValid) surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
        }
    }

    private fun note(now: Long, what: String, step: Long) = file.appendText("$now,$what,${1_000_000_000 / step}\n")

    fun close() {
        running = false
    }
}
