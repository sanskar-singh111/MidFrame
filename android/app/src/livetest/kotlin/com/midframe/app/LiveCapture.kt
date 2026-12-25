package com.midframe.app

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Takes the captured picture and shows it in the overlay as soon as it can, with no
 * generated frames. Reads the test game's frame number from every captured frame and
 * notes when that frame reached the screen.
 */
class LiveCapture(
    private val context: Context,
    private val projection: MediaProjection,
    private val w: Int,
    private val h: Int,
    private val dpi: Int,
    private val name: String,
    /** Shows every picture twice, 8.3 ms apart, so the overlay really draws 120 times per second. */
    private val twice: Boolean,
    private val onEnd: (String) -> Unit,
) : Thread("live capture") {
    /** One captured frame. Times in ns, 0 = never drawn, others as in [Native.presentTime]. */
    private class Row(val arrivedNs: Long, val stampNs: Long) {
        var number = -1
        var marker = 0
        var id = -1L
        var drawnNs = 0L
        var shownNs = 0L
    }

    private val arrivals = ConcurrentLinkedQueue<Long>()
    private val arrived = Semaphore(0)
    @Volatile private var stopped = false
    /** When the last captured frame came in, 0 before the first. */
    @Volatile var lastFrameNs = 0L
        private set

    private val lock = Object()
    private var wanted: Surface? = null
    private var used: Surface? = null

    /** Gives the overlay's surface, or takes it away. Returns only when the old one is let go. */
    fun setSurface(surface: Surface?) = synchronized(lock) {
        wanted = surface
        val giveUp = System.nanoTime() + 300_000_000
        while (used !== wanted && isAlive && System.nanoTime() < giveUp) lock.wait(20)
    }

    fun finish() { stopped = true }

    private var extra = 0
    private var skipped = 0
    private val rows = mutableListOf<Row>()
    private val gpu = mutableMapOf<String, MutableList<Float>>()

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val callbacks = HandlerThread("captured frames", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
        val gl = Native.create(context.assets)
        var input: SurfaceTexture? = null
        var surface: Surface? = null
        var display: VirtualDisplay? = null
        try {
            check(Native.setup(gl, w, h, 2, false, false) && LiveNative.setupLive(gl, true)) { Native.error(gl) }
            input = SurfaceTexture(Native.videoTexture(gl))
            input.setDefaultBufferSize(w, h)
            input.setOnFrameAvailableListener({
                val now = System.nanoTime()
                lastFrameNs = now
                arrivals.add(now)
                arrived.release()
            }, Handler(callbacks.looper))
            surface = Surface(input)
            display = projection.createVirtualDisplay("MidFrame live test", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
            loop(gl, input)
        } catch (e: Exception) {
            if (!stopped) onEnd("capture failed: $e")
        } finally {
            synchronized(lock) {
                Native.setWindow(gl, null)
                used = wanted
                lock.notifyAll()
            }
            display?.release()
            surface?.release()
            input?.release()
            Native.finishTimings(gl)
            Native.destroy(gl)
            callbacks.quitSafely()
            save()
        }
    }

    private fun loop(gl: Long, input: SurfaceTexture) {
        val matrix = FloatArray(16)
        var slot = 0
        var hasWindow = false
        var unread = 0      // index of the first row without a number
        var unseen = 0      // index of the first row without a screen time
        var markers = 0
        var lastId = -1L    // the last picture, to see if it is still waiting
        var again = 0L      // when to show the last picture once more, 0 for never
        while (!stopped) {
            synchronized(lock) {
                if (used !== wanted) {
                    // Frames of the old window cannot be asked for any more.
                    for (i in unseen until rows.size) if (rows[i].id >= 0) rows[i].shownNs = -3
                    unseen = rows.size
                    check(Native.setWindow(gl, wanted) || wanted == null) { Native.error(gl) }
                    used = wanted
                    hasWindow = wanted != null
                    lastId = -1
                    lock.notifyAll()
                }
            }
            val untilAgain = if (again > 0) maxOf(0L, again - System.nanoTime()) else 10_000_000L
            val next = arrived.tryAcquire(untilAgain, TimeUnit.NANOSECONDS)
            if (!next && again > 0 && hasWindow) {
                Native.present(gl, slot xor 1, 0)
                extra++
            }
            again = 0
            if (next) {
                input.updateTexImage()
                input.getTransformMatrix(matrix)
                val row = Row(arrivals.remove(), input.timestamp)
                rows += row
                Native.copyVideo(gl, slot, matrix)
                // If a newer frame is waiting already, showing this one would only add delay. The
                // same if our last picture is still in the screen's queue: at equal frame rates
                // the queue never gets shorter by itself, and each picture in it costs a refresh.
                val stuck = !twice && lastId >= 0 && LiveNative.isWaiting(gl, lastId)
                if (stuck) skipped++
                lastId = -1
                if (hasWindow && !stuck && arrived.availablePermits() == 0) {
                    row.id = Native.present(gl, slot, 0)
                    if (row.id < 0) hasWindow = false  // surface gone, a new one or the end follows
                    row.drawnNs = System.nanoTime()
                    lastId = row.id
                    if (twice) again = row.drawnNs + 8_300_000
                }
                LiveNative.readCode(gl, slot)
                Native.throttle(gl)
                slot = slot xor 1
            }
            val codes = LiveNative.takeCodes(gl, false)
            for (i in codes.indices step 2) {
                rows[unread].number = codes[i]
                rows[unread++].marker = codes[i + 1]
                if (codes[i + 1] >= 15 && ++markers == 3) onEnd("our own overlay is in the captured picture")
            }
            while (unseen < rows.size) {
                val row = rows[unseen]
                if (row.id >= 0) {
                    val t = Native.presentTime(gl, row.id)
                    if (t == -2L) break
                    row.shownNs = t
                }
                unseen++
            }
            for ((pass, ms) in Native.timings(gl)) gpu.getOrPut(pass) { mutableListOf() } += ms.toList()
        }
    }

    private fun save() {
        val folder = context.getExternalFilesDir(null) ?: return
        File(folder, "$name.csv").printWriter().use { f ->
            f.println("number,marker,arrived_ns,stamp_ns,drawn_ns,shown_ns")
            for (r in rows) f.println("${r.number},${r.marker},${r.arrivedNs},${r.stampNs},${r.drawnNs},${r.shownNs}")
        }
        File(folder, "${name}_gpu.csv").printWriter().use { f ->
            f.println("pass,ms")
            for ((pass, all) in gpu) for (ms in all) f.println("$pass,$ms")
        }
        context.note("live: saved $name, ${rows.size} captured frames, $extra shown a second time, $skipped skipped to empty the queue")
    }
}
