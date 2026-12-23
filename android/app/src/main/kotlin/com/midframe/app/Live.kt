package com.midframe.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * One live session at a time. Main thread only.
 *
 * Capture starts only once an allowed app is in front, and [end] is the single way out:
 * another app comes to the front, the captured app is not visible, no new picture for
 * [SILENCE_MS], the stop button, the screen lock, the end of the run or the time limit.
 */
@SuppressLint("StaticFieldLeak")  // the service is let go in end()
object Live {
    private val main = Handler(Looper.getMainLooper())
    private var service: FrontAppService? = null
    private var overlay: Overlay? = null
    val running get() = service != null

    private const val WAIT_MS = 15_000L     // for an allowed app to come to the front
    private const val FIRST_MS = 5_000L     // for the first captured frame
    private const val SILENCE_MS = 500L     // longest gap between captured frames
    private const val RUN_MS = 65_000L      // 60 s to measure and some seconds to settle

    /** The app in front, kept in memory while the accessibility service is on. */
    private var front: String? = null
    private var target: String? = null      // the app this session runs over, null while waiting
    private var projection: MediaProjection? = null
    private var capture: LiveCapture? = null
    private var strip = false
    private var sinceMs = 0L
    private var nextNoteMs = 0L

    // Shown between the consent dialog and the game. They only count while waiting.
    private val inBetween = setOf("com.midframe.app", "android", "com.android.systemui", "com.vivo.systemuiplugin", "com.bbk.launcher2")

    private fun prefs(context: Context) = context.getSharedPreferences("live", Context.MODE_PRIVATE)
    fun lastEnd(context: Context): String = prefs(context).getString("lastEnd", null) ?: "none yet"

    /** True once after a session that never reached [end], because the process was killed. */
    fun wasCutShort(context: Context): Boolean {
        if (!prefs(context).getBoolean("running", false) || running) return false
        prefs(context).edit().putBoolean("running", false)
            .putString("lastEnd", "the process was ended, by the time limit or by Android").commit()
        return true
    }

    private fun begin(s: FrontAppService) {
        check(!running) { "a session is already running" }
        prefs(s).edit().putBoolean("running", true).commit()  // on disk before anything covers the screen
        service = s
    }

    /** Ends the session, whatever state it is in, and turns the accessibility service off. */
    fun end(reason: String) {
        val s = service ?: return
        service = null
        val age = overlay?.ageMs
        // The overlay goes first. If that fails, ending the process takes it away.
        try {
            overlay?.remove()
        } catch (e: Exception) {
            s.note("live: could not remove the overlay, ending the process: $e")
            Process.killProcess(Process.myPid())
        }
        overlay = null
        target = null
        main.removeCallbacks(watch)
        capture?.finish()
        capture = null
        runCatching { projection?.stop() }
        projection = null
        s.stopService(android.content.Intent(s, LiveService::class.java))
        prefs(s).edit().putBoolean("running", false).putString("lastEnd", reason).commit()
        s.note("live: ended, $reason" + (age?.let { ", overlay was up for %.2f s".format(it / 1000.0) } ?: ""))
        s.disableSelf()
    }

    fun inFront(app: String?, window: String?) {
        // The overlay's own views report themselves too. Only our activities are an app in front.
        if (app == "com.midframe.app" && window?.startsWith("com.midframe.app.") != true) return
        // vivo's status bar clock reports itself every minute. It is a text, not an app or a
        // window. The notification panel is reported by com.android.systemui and still counts.
        if (app == "com.vivo.systemuiplugin" && window == "android.widget.TextView") return
        front = app
        val s = service ?: return
        s.note("live: in front $app, $window")
        if (projection == null) return  // the limit test stays up over everything
        val t = target
        when {
            t == null && app in AllowList -> startCapture()
            t == null && app !in inBetween -> end("$app is not on the allow list")
            t != null && app != t -> end("$app came to the front")
        }
    }

    fun start(s: FrontAppService, p: MediaProjection, leaveStrip: Boolean) {
        begin(s)
        projection = p
        strip = leaveStrip
        sinceMs = now()
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = ifCurrent { end("Android stopped the capture") }
            override fun onCapturedContentVisibilityChanged(visible: Boolean) = ifCurrent {
                s.note("live: captured app visible: $visible")
                if (!visible && target != null) end("the captured app is not visible")
            }
            override fun onCapturedContentResize(w: Int, h: Int) = ifCurrent { s.note("live: captured app is ${w}x$h") }
            private fun ifCurrent(action: () -> Unit) { if (projection === p) action() }
        }, main)
        main.post(watch)
        s.note("live: started, in front $front")
        if (front in AllowList) startCapture()
        else if (front !in inBetween) end("$front is not on the allow list")
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()

    private fun startCapture() {
        val s = service ?: return
        val p = projection ?: return
        target = front
        sinceMs = now()
        // The games on the list are all in landscape. The capture is 720 high, like the engine's input.
        val screen = s.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode
        val long = max(screen.physicalWidth, screen.physicalHeight)
        val short = min(screen.physicalWidth, screen.physicalHeight)
        val name = "live_${target!!.substringAfterLast('.')}_${System.currentTimeMillis() / 1000}"
        s.note("live: capture starts over $target, $name")
        capture = LiveCapture(s.applicationContext, p, 720 * long / short / 2 * 2, 720, s.resources.configuration.densityDpi, name) { why ->
            main.post { if (projection === p) end(why) }
        }.also { it.start() }
    }

    /** Everything that can end a session by the clock. */
    private val watch = object : Runnable {
        override fun run() {
            if (projection == null) return
            main.postDelayed(this, 25)
            val c = capture
            val waited = now() - sinceMs
            if (c == null) {
                if (waited > WAIT_MS) end("no allowed app came to the front")
                return
            }
            if (c.lastFrameNs == 0L) {
                if (waited > FIRST_MS) end("no picture arrived")
                return
            }
            if (System.nanoTime() - c.lastFrameNs > SILENCE_MS * 1_000_000) return end("no new picture for $SILENCE_MS ms")
            val o = overlay ?: return showPicture(c)
            if (o.ageMs > RUN_MS) end("the run is complete")
            if (now() > nextNoteMs) {
                nextNoteMs = now() + 5000
                val hz = service?.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
                service?.note("live: %.0f s, screen at %.0f Hz".format(o.ageMs / 1000.0, hz ?: 0f))
            }
        }
    }

    private fun showPicture(c: LiveCapture) {
        val s = service ?: return
        val picture = SurfaceView(s).apply {
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.RGBX_8888)  // tells Android that nothing shines through
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) {
                    if (Build.VERSION.SDK_INT >= 31) h.surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
                    s.note("live: overlay picture is ${w}x$height")
                    c.setSurface(h.surface)
                }
                override fun surfaceDestroyed(h: SurfaceHolder) = c.setSurface(null)
            })
        }
        val frame = FrameLayout(s)
        // The control run leaves some lines at the bottom free, so the game itself stays on screen.
        frame.addView(picture, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = if (strip) 12 else 0 })
        overlay = Overlay(s, frame) { end("90 second limit") }
    }

    /**
     * Covers the screen with nothing but a countdown, to prove that the limit works.
     * With [hang] the main thread stops answering, so only the second timer is left.
     */
    fun testLimit(s: FrontAppService, hang: Boolean) {
        begin(s)
        val label = TextView(s).apply {
            setBackgroundColor(Color.BLACK)
            setTextColor(Color.WHITE)
            textSize = 28f
            gravity = Gravity.CENTER
        }
        val o = Overlay(s, label) { end("90 second limit") }
        overlay = o
        s.note("live: limit test started" + if (hang) ", main thread will hang" else "")
        main.post(object : Runnable {
            override fun run() {
                if (overlay !== o) return
                label.text = "Limit test\nThis goes away in ${(Overlay.LIMIT_MS - o.ageMs) / 1000} s"
                if (hang && o.ageMs > 5000) {
                    label.text = "Limit test\nThe app hangs on purpose.\nThis must go away within 85 s"
                    main.postDelayed({ while (true) Thread.sleep(1000) }, 200)
                    return
                }
                main.postDelayed(this, 200)
            }
        })
    }
}
