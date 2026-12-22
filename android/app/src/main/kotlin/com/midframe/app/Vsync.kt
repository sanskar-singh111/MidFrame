package com.midframe.app

import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer

/** Measures the refresh rate this app really gets, on its own thread so the UI cannot disturb it. */
class Vsync : Choreographer.FrameCallback {
    private val thread = HandlerThread("vsync").apply { start() }
    private val times = LongArray(121)
    private var count = 0
    @Volatile private var running = true
    @Volatile var lastNs = 0L
        private set
    @Volatile var periodNs = 0.0
        private set
    val hz: Double get() = if (periodNs > 0) 1e9 / periodNs else 0.0

    init { Handler(thread.looper).post { Choreographer.getInstance().postFrameCallback(this) } }

    override fun doFrame(now: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        times[count++ % times.size] = now
        lastNs = now
        if (count < 30) return
        // Median first, then the mean of the normal intervals: exact, and
        // callbacks that came late or were skipped do not count.
        val n = minOf(count, times.size)
        val steps = (1 until n).map { times[Math.floorMod(count - it, times.size)] - times[Math.floorMod(count - it - 1, times.size)] }
        val middle = steps.sorted()[steps.size / 2]
        periodNs = steps.filter { it > middle * 0.9 && it < middle * 1.1 }.average()
    }

    fun close() {
        running = false
        thread.quitSafely()
    }
}
