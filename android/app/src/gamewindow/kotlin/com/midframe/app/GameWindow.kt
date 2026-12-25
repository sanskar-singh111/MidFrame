package com.midframe.app

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Surface
import java.io.File
import java.io.PrintWriter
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
    private val w: Int,
    private val h: Int,
    private val recover: Int,
) : Thread("game window") {
    private companion object {
        const val CHECK = 600      // pictures, 10 seconds of a 60 fps game. In 5 seconds chance decides too often
        const val MOST_LOST = 24   // of them. With more, a 60 fps game falls below 57 generated frames per second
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
    @Volatile private var stopped = false
    @Volatile private var looper: Looper? = null

    fun finish() {
        stopped = true
        looper?.quit()
        join(2000)
    }

    // The screen's refreshes, numbered from an anchor that follows real display times, as in Player.
    private var anchorNs = 0L
    private var anchorIndex = 0L
    private fun indexAt(ns: Long) = anchorIndex + (ns - anchorNs) / vsync.periodNs
    private fun timeOf(index: Long) = anchorNs + ((index - anchorIndex) * vsync.periodNs).roundToLong()

    // With the short time per picture some frames come too late and are lost. Some games lose more than others. Then every picture gets one
    // refresh more, and later the short time is tried again, each time after a longer wait.
    private var extraNs = 0L
    private var checked = 0
    private var lost = 0
    private var patience = 2  // checks until the short time is tried again
    private var calm = 0

    private fun count(r: Row) {
        if (r.generatedNs == -1L || r.generatedNs == -3L || r.realNs == -1L || r.realNs == -3L) lost++
        if (++checked < CHECK) return
        if (extraNs == 0L && lost > MOST_LOST) {
            extraNs = vsync.periodNs.toLong()
            calm = 0
        } else if (extraNs > 0 && ++calm >= patience) {
            extraNs = 0
            patience *= 2
        }
        checked = 0
        lost = 0
    }

    private val waiting = ArrayDeque<Row>()  // for their number or their display time
    private var unread = 0                   // rows at the end of [waiting] without a number

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        // New pictures come straight to this thread. Every hand-over to another thread costs time that the generated frame needs.
        Looper.prepare()
        looper = Looper.myLooper()
        val folder = context.getExternalFilesDir(null)
        val log = PrintWriter(File(folder, "window.csv").bufferedWriter())
        val gpu = PrintWriter(File(folder, "window_gpu.csv").bufferedWriter())
        val gl = Native.create(context.assets)
        var input: SurfaceTexture? = null
        try {
            check(Native.setWindow(gl, window) && Native.setup(gl, w, h, 2, false, false) && LiveNative.setupLive(gl, false)) { Native.error(gl) }
            input = SurfaceTexture(Native.videoTexture(gl))
            input.setDefaultBufferSize(w, h)
            while (vsync.periodNs == 0.0 && !stopped) sleep(5)
            anchorNs = vsync.lastNs
            val handler = Handler(looper!!)
            input.setOnFrameAvailableListener({ draw(gl, it, log, gpu) }, handler)
            handler.post(object : Runnable {
                override fun run() {
                    collect(gl, log)
                    handler.postDelayed(this, 4)
                }
            })
            Bridge.surface = Surface(input)
            if (!stopped) Looper.loop()
        } catch (e: Exception) {
            context.note("game window failed: $e")
        } finally {
            Bridge.surface?.release()
            Bridge.surface = null
            input?.release()
            Native.destroy(gl)
            log.close()
            gpu.close()
        }
    }

    private val matrix = FloatArray(16)
    private var slot = 0
    private var pictures = 0
    private var lastIndex = 0L
    private var leastSpare = Long.MAX_VALUE  // refreshes between the soonest possible one and the planned one

    private fun draw(gl: Long, input: SurfaceTexture, log: PrintWriter, gpu: PrintWriter) {
        if (stopped) return
        input.updateTexImage()
        input.getTransformMatrix(matrix)
        val row = Row(input.timestamp)  // not when we were told: a newer picture can have replaced that one
        val woke = System.nanoTime()
        Native.copyVideo(gl, slot, matrix)
        val soonest = ceil(indexAt(row.arrivedNs + budgetNs + extraNs)).toLong()
        var index = maxOf(lastIndex + 1, soonest)
        // One picture that could be shown sooner than planned means nothing. But if all of the last [recover]
        // could, leave out one generated frame, which takes a refresh off the delay.
        leastSpare = minOf(leastSpare, index - soonest)
        // With the longer time a picture that comes late does no harm, so MidFrame can catch up sooner.
        val span = if (extraNs > 0) recover / 2 else recover
        val check = pictures % span == span - 1
        val behind = index - soonest > 3 || check && leastSpare > 0
        if (check) leastSpare = Long.MAX_VALUE
        val make = generate && pictures > 0 && !behind
        Native.process(gl, slot, make, false)
        if (make) {
            row.generatedId = show(gl, -1, index++)
            row.generatedNs = OPEN
            gpu.println("${row.arrivedNs},CPU woke up,${(woke - row.arrivedNs) / 1e6}")
            gpu.println("${row.arrivedNs},CPU generated frame handed over,${(System.nanoTime() - row.arrivedNs) / 1e6}")
            collect(gl, log)
        }
        row.realId = show(gl, slot, index)
        lastIndex = index
        row.drawnNs = System.nanoTime()
        gpu.println("${row.arrivedNs},planned from arrival to generated frame,${(budgetNs + extraNs) / 1e6}")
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
        collect(gl, log)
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
            count(r)
            log.println("${r.number},${r.arrivedNs},${r.drawnNs},${r.generatedNs},${r.realNs}")
        }
    }
}
