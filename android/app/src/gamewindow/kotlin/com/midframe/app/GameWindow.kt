package com.midframe.app

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.io.File
import java.io.PrintWriter
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Takes the pictures a game draws on the virtual display and shows each one with a generated frame
 * before it. The game draws into a surface of ours, so nothing is captured, recorded or encoded.
 *
 * Writes window.csv, one line per picture of the game: its frame number or -1, when it arrived, when it was given
 * to the screen, and when the generated frame and the picture itself were on the screen. Times in ns, 0 not
 * drawn, others as in [Native.presentTime].
 */
class GameWindow(
    private val context: Context,
    private val window: Surface,
    private val vsync: Vsync,
    private val generate: Boolean,
    budgetMs: Int,
) : Thread("game window") {
    private companion object {
        const val W = 1600
        const val H = 720
        const val OPEN = -2L  // what the system says as long as it does not know the time
    }

    private class Row(val arrivedNs: Long) {
        var number = -2  // not read yet
        var drawnNs = 0L
        var generatedId = -1L
        var generatedNs = 0L
        var realId = -1L
        var realNs = OPEN
    }

    private val budgetNs = budgetMs * 1_000_000L
    private val arrivals = ConcurrentLinkedQueue<Long>()
    private val arrived = Semaphore(0)
    @Volatile private var stopped = false

    fun finish() {
        stopped = true
        join(2000)
    }

    // The screen's refreshes, numbered from an anchor that follows real display times, as in Player.
    private var anchorNs = 0L
    private var anchorIndex = 0L
    private fun indexAt(ns: Long) = anchorIndex + (ns - anchorNs) / vsync.periodNs
    private fun timeOf(index: Long) = anchorNs + ((index - anchorIndex) * vsync.periodNs).roundToLong()

    private val waiting = ArrayDeque<Row>()  // for their number or their display time
    private var unread = 0                   // rows at the end of [waiting] without a number

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val callbacks = HandlerThread("game pictures", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
        val folder = context.getExternalFilesDir(null)
        val log = PrintWriter(File(folder, "window.csv").bufferedWriter())
        val gpu = PrintWriter(File(folder, "window_gpu.csv").bufferedWriter())
        val gl = Native.create(context.assets)
        var input: SurfaceTexture? = null
        try {
            check(Native.setWindow(gl, window) && Native.setup(gl, W, H, 2, false, false) && LiveNative.setupLive(gl, false)) { Native.error(gl) }
            input = SurfaceTexture(Native.videoTexture(gl))
            input.setDefaultBufferSize(W, H)
            input.setOnFrameAvailableListener({
                arrivals.add(System.nanoTime())
                arrived.release()
            }, Handler(callbacks.looper))
            Bridge.surface = Surface(input)
            loop(gl, input, log, gpu)
        } catch (e: Exception) {
            context.note("game window failed: $e")
        } finally {
            Bridge.surface?.release()
            Bridge.surface = null
            input?.release()
            Native.destroy(gl)
            callbacks.quitSafely()
            log.close()
            gpu.close()
        }
    }

    private fun loop(gl: Long, input: SurfaceTexture, log: PrintWriter, gpu: PrintWriter) {
        while (vsync.periodNs == 0.0 && !stopped) sleep(5)
        anchorNs = vsync.lastNs
        val matrix = FloatArray(16)
        var slot = 0
        var pictures = 0
        var lastIndex = 0L
        var leastSpare = Long.MAX_VALUE  // refreshes between the soonest possible one and the planned one
        while (!stopped) {
            if (arrived.tryAcquire(4, TimeUnit.MILLISECONDS)) {
                input.updateTexImage()
                input.getTransformMatrix(matrix)
                val row = Row(arrivals.remove())
                Native.copyVideo(gl, slot, matrix)
                val soonest = ceil(indexAt(row.arrivedNs + budgetNs)).toLong()
                var index = maxOf(lastIndex + 1, soonest)
                // One picture that could be shown sooner than planned means nothing. But if all of the last second
                // could, leave out one generated frame, which takes a refresh off the delay.
                leastSpare = minOf(leastSpare, index - soonest)
                val behind = index - soonest > 3 || arrived.availablePermits() > 1 || pictures % 60 == 59 && leastSpare > 0
                if (pictures % 60 == 59) leastSpare = Long.MAX_VALUE
                val make = generate && pictures > 0 && !behind
                Native.process(gl, slot, make, false)
                if (make) {
                    row.generatedId = show(gl, -1, index++)
                    row.generatedNs = OPEN
                    collect(gl, log)
                }
                row.realId = show(gl, slot, index)
                lastIndex = index
                row.drawnNs = System.nanoTime()
                LiveNative.readCode(gl, slot)
                waiting.addLast(row)
                unread++
                Native.throttle(gl)
                slot = slot xor 1  // the engine reads the slots directly and still needs the other one
                pictures++
                for ((pass, ms) in Native.timings(gl)) for (v in ms) gpu.println("${row.arrivedNs},$pass,$v")
                if (pictures % 60 == 0) {
                    log.flush()
                    gpu.flush()
                }
            }
            collect(gl, log)
        }
    }

    /** Asks for half a refresh early, so that rounding can never push the picture to the next one. */
    private fun show(gl: Long, slot: Int, index: Long): Long {
        val id = Native.present(gl, slot, timeOf(index) - (vsync.periodNs / 2).toLong())
        check(id >= 0) { "the screen surface was lost" }
        return id
    }

    /** Asks for every picture that is still open: the system forgets the times after about eight pictures. */
    private fun collect(gl: Long, log: PrintWriter) {
        val codes = LiveNative.takeCodes(gl, false)
        for (i in codes.indices step 2) waiting[waiting.size - unread--].number = codes[i]
        for (r in waiting) {
            if (r.generatedNs == OPEN) r.generatedNs = Native.presentTime(gl, r.generatedId)
            if (r.realNs == OPEN) {
                r.realNs = Native.presentTime(gl, r.realId)
                if (r.realNs > 0) {
                    anchorIndex = indexAt(r.realNs).roundToLong()
                    anchorNs = r.realNs
                }
            }
        }
        while (waiting.isNotEmpty()) {
            val r = waiting.first()
            if (r.number == -2 || r.generatedNs == OPEN || r.realNs == OPEN) return
            waiting.removeFirst()
            log.println("${r.number},${r.arrivedNs},${r.drawnNs},${r.generatedNs},${r.realNs}")
        }
    }
}
