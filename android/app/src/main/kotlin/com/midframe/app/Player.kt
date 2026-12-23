package com.midframe.app

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.Surface
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Plays a video over and over with a generated frame between every two real ones. Each frame
 * gets a display refresh to appear on; the sound decides the time and the
 * system's own timestamps tell whether the frame made it.
 */
class Player(
    private val context: Context,
    private val uri: Uri,
    private val surface: Surface,
    private val vsync: Vsync,
    private val shortSide: Int,
    private val onEnd: (String?) -> Unit,
) : Thread("player") {
    @Volatile var generate = true
    @Volatile private var stopped = false

    /** Everything that happened since the last call to [take]. */
    class Report {
        var shown = 0            // different frames that reached the screen
        var generatedShown = 0
        var missed = 0           // refreshes that repeated an old frame because a new one was late
        var dropped = 0          // frames that never reached the screen
        var clockSteps = 0       // frames held or skipped on purpose to follow the sound
        val engineMs = mutableListOf<Float>()
        val copyMs = mutableListOf<Float>()
        val drawMs = mutableListOf<Float>()
        val probeMs = mutableListOf<Float>()  // fixed work: longer means a slower GPU clock
        val soundErrorMs = mutableListOf<Float>()  // picture minus sound, positive = picture late
    }

    private class Sent(val id: Long, val refresh: Long, val idealNs: Long, val generated: Boolean)

    private var current = Report()
    @Volatile var info = ""
        private set

    @Synchronized fun take(): Report = current.also { current = Report() }

    fun close() {
        stopped = true
        join()
    }

    // The display's refreshes are numbered from an anchor that follows real present times.
    private var anchorNs = 0L
    private var anchorIndex = 0L
    private fun indexAt(ns: Long) = anchorIndex + (ns - anchorNs) / vsync.periodNs
    private fun timeOf(index: Long) = anchorNs + ((index - anchorIndex) * vsync.periodNs).roundToLong()

    private val sent = ArrayDeque<Sent>()
    private var lastIndex = 0L
    private var lastSeen: Sent? = null
    private var lastSeenIndex = 0L

    override fun run() {
        val gl = Native.create(context.assets)
        var decoder: VideoDecoder? = null
        var audio: AudioPlayer? = null
        var failure: String? = null
        try {
            check(Native.setWindow(gl, surface)) { Native.error(gl) }
            val loopUs = loopLengthUs(context, uri)
            decoder = VideoDecoder(context, uri, Native.videoTexture(gl), loopUs)
            val (w, h) = decoder.sizeFor(shortSide)
            check(Native.setup(gl, w, h, 2, false, false)) { Native.error(gl) }
            audio = AudioPlayer.open(context, uri, loopUs)
            info = "${decoder.width}x${decoder.height} video, engine ${w}x$h, ${decoder.speed}" +
                (if (audio == null) ", no sound" else "") +
                (if (Native.timerState(gl) == 3) "" else ", no GPU timers: using fences") +
                (if (Native.canTimeFrames(gl)) "" else ", no display timestamps: missed frames unknown")
            play(gl, decoder, audio)
        } catch (e: Exception) {
            Log.e(TAG, "player stopped", e)
            failure = e.message ?: e.toString()
        } finally {
            audio?.close()
            decoder?.close()
            Native.destroy(gl)
        }
        onEnd(failure)
    }

    private fun play(gl: Long, decoder: VideoDecoder, audio: AudioPlayer?) {
        while (vsync.periodNs == 0.0 && !stopped) sleep(5)
        anchorNs = vsync.lastNs
        val matrix = FloatArray(16)
        var ptsNs = decoder.next(matrix)
        if (ptsNs < 0) return
        audio?.start()
        var offsetNs = System.nanoTime() + 200_000_000 - ptsNs
        if (audio != null) {
            val giveUp = System.nanoTime() + 3_000_000_000
            while (audio.offsetNs() == null && !stopped) {
                check(System.nanoTime() < giveUp) { "the sound did not start" }
                sleep(2)
            }
            offsetNs = audio.offsetNs() ?: offsetNs
        }
        var checkedNs = System.nanoTime()
        var slot = 0
        var lastPtsNs = -1L
        var pushed = false  // the engine holds the previous frame
        while (!stopped) {
            // Too slow for this phone: let whole frames go rather than fall behind the sound.
            if (lastPtsNs >= 0 && System.nanoTime() - (ptsNs + offsetNs) > 50_000_000) {
                synchronized(this) { current.dropped++ }
                pushed = false
                lastPtsNs = ptsNs
                ptsNs = decoder.next(matrix)
                if (ptsNs < 0) break
                audio?.offsetNs()?.let { offsetNs = it }
                continue
            }
            Native.copyVideo(gl, slot, matrix)
            val half = if (lastPtsNs < 0) 0L else (ptsNs - lastPtsNs) / 2
            // A frame in between needs a refresh of its own. Screen recordings have uneven gaps,
            // 13 to 20 ms in a 60 fps one, and show() evens those out. So a gap a little too
            // short for two refreshes is fine, but 90 fps video on a 120 Hz screen is not.
            val room = half > 0.75 * vsync.periodNs && half < 100_000_000
            val on = generate
            if (on) {
                val idealNs = lastPtsNs + half + offsetNs
                val wanted = pushed && room
                val make = wanted && System.nanoTime() < idealNs
                if (wanted && !make) synchronized(this) { current.dropped++ }
                Native.process(gl, slot, make, false)
                if (make) show(gl, -1, idealNs, half)
            }
            pushed = on
            show(gl, slot, ptsNs + offsetNs, if (on && room) half else 2 * half)
            Native.throttle(gl)
            collect(gl)

            val now = System.nanoTime()
            if (audio != null && now - checkedNs > 200_000_000) {
                checkedNs = now
                // Timestamps jitter a little; follow them slowly, but jump if far off.
                audio.offsetNs()?.let { offsetNs = if (abs(it - offsetNs) > 40_000_000) it else offsetNs + (it - offsetNs) / 10 }
            }
            lastPtsNs = ptsNs
            // The engine reads the slots directly. The next picture goes over the older of
            // the two it holds, which it needs no more. While generation is off the engine
            // gets nothing new, so its latest slot has to be left alone.
            if (on) slot = slot xor 1
            ptsNs = decoder.next(matrix)
            if (ptsNs < 0) break
        }
    }

    private fun show(gl: Long, slot: Int, idealNs: Long, stepNs: Long) {
        val period = vsync.periodNs
        val ideal = indexAt(idealNs)
        // Keep an even rhythm and only step out of it when the sound is
        // clearly ahead or behind.
        var index = lastIndex + maxOf(1, (stepNs / period).roundToInt())
        if (abs(index - ideal) > 0.75) {
            index = ideal.roundToLong()
            if (lastIndex != 0L) synchronized(this) { current.clockSteps++ }
        }
        if (index <= lastIndex) {
            if (slot < 0) return  // no refresh left for this generated frame
            index = lastIndex + 1
        }
        val soonest = ceil(indexAt(System.nanoTime())).toLong() + 1
        if (index < soonest) {
            if (slot < 0) {
                synchronized(this) { current.dropped++ }
                return
            }
            index = soonest
        }
        // Ask for half a refresh early so rounding can never push it to the next one.
        val id = Native.present(gl, slot, timeOf(index) - (period / 2).toLong())
        check(id >= 0) { "the screen surface was lost" }
        lastIndex = index
        sent.addLast(Sent(id, index, idealNs, slot < 0))
    }

    private fun collect(gl: Long) {
        synchronized(this) {
            for ((name, values) in Native.timings(gl)) when (name) {
                "engine" -> current.engineMs += values.toList()
                "video copy" -> current.copyMs += values.toList()
                "screen draw" -> current.drawMs += values.toList()
                "speed probe" -> current.probeMs += values.toList()
            }
            while (sent.isNotEmpty()) {
                val s = sent.first()
                val t = Native.presentTime(gl, s.id)
                if (t == -2L) break
                sent.removeFirst()
                if (t == -3L) continue
                if (t == -1L) {
                    current.dropped++
                    continue
                }
                val seenIndex = indexAt(t).roundToLong()
                anchorNs = t
                anchorIndex = seenIndex
                current.shown++
                if (s.generated) current.generatedShown++
                current.soundErrorMs += (t - s.idealNs) / 1e6f
                // Compare gaps, not positions, so one late frame counts once.
                lastSeen?.let { current.missed += maxOf(0L, (seenIndex - lastSeenIndex) - (s.refresh - it.refresh)).toInt() }
                lastSeen = s
                lastSeenIndex = seenIndex
            }
        }
    }
}
