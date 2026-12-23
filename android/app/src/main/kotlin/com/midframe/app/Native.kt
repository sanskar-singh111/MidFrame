package com.midframe.app

import android.content.res.AssetManager
import android.view.Surface

/** The C++ side. All calls for one handle must come from the thread that called [create]. */
object Native {
    init { System.loadLibrary("midframe_app") }

    external fun create(assets: AssetManager): Long
    external fun destroy(handle: Long)
    external fun error(handle: Long): String
    external fun gpuName(handle: Long): String

    /**
     * Starts an engine for w x h frames with [frames] slots for copies of video frames.
     * Without [copyInput] the engine reads the slots directly: a slot must keep its picture
     * until the next one was given to [process] too. Two slots used in turn are enough.
     */
    external fun setup(handle: Long, w: Int, h: Int, frames: Int, forceFences: Boolean, copyInput: Boolean): Boolean

    /** Bit 0: the phone has GPU timers. Bit 1: they are in use. */
    external fun timerState(handle: Long): Int

    /** Frames whose GPU timer values the driver marked as possibly wrong. */
    external fun flaggedTimings(handle: Long): Int
    external fun useFences(handle: Long, fences: Boolean)
    external fun videoTexture(handle: Long): Int
    external fun copyVideo(handle: Long, slot: Int, matrix: FloatArray)
    external fun process(handle: Long, slot: Int, generate: Boolean, perPass: Boolean)

    /** Ends the timing of one frame and keeps at most two frames queued on the GPU. */
    external fun throttle(handle: Long)
    external fun finishTimings(handle: Long)
    private external fun takeTimings(handle: Long): Array<Any>

    external fun setWindow(handle: Long, surface: Surface?): Boolean
    external fun canTimeFrames(handle: Long): Boolean

    /** Shows a slot, or the generated frame for -1, at the given time, 0 for right away. Returns a frame id. */
    external fun present(handle: Long, slot: Int, timeNs: Long): Long

    /** True while a presented frame still waits for the system to pick it up. */
    external fun isWaiting(handle: Long, id: Long): Boolean

    /** Time on screen in ns, -1 never shown, -2 not known yet, -3 unknown to the system. */
    external fun presentTime(handle: Long, id: Long): Long
    /** Live test: adds a marker to everything [present] shows and prepares [readCode]. */
    external fun setupLive(handle: Long): Boolean

    /** Starts reading the test game's frame number and our marker from a slot. */
    external fun readCode(handle: Long, slot: Int)

    /** Two values per finished [readCode], oldest first: frame number or -1, marker blocks seen of 16. */
    external fun takeCodes(handle: Long, all: Boolean): IntArray
    external fun selfTest(handle: Long, scene: Int, frames: Int): FloatArray

    /** GPU milliseconds per section, one value per frame, since the last call. */
    fun timings(handle: Long): Map<String, FloatArray> {
        val raw = takeTimings(handle)
        return (raw.indices step 2).associate { raw[it] as String to raw[it + 1] as FloatArray }
    }
}

fun List<Float>.percentile(p: Double): Float =
    if (isEmpty()) Float.NaN else sorted()[((size - 1) * p).let { Math.round(it).toInt() }]

fun List<Float>.median() = percentile(0.5)
