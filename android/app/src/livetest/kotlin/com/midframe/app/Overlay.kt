package com.midframe.app

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import kotlin.concurrent.thread

/**
 * A full-screen window above every app that lets all touches through. The only code in
 * the app that can cover the screen, so the time limit lives here and has no off switch.
 *
 * The limit is kept twice. The main thread asks for a normal end after [ASK_MS]. A thread
 * of its own ends the whole process at [LIMIT_MS] if the window is still there, which
 * works even if the main thread hangs: Android removes the windows of a dead process.
 */
class Overlay(service: FrontAppService, private val view: View, private val onLimit: () -> Unit) {
    companion object {
        const val ASK_MS = 89_000L
        const val LIMIT_MS = 90_000L
    }

    private val windows = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val ask = Runnable { onLimit() }
    private val startMs = SystemClock.elapsedRealtime()
    @Volatile private var gone = false
    val ageMs get() = SystemClock.elapsedRealtime() - startMs

    init {
        // Both timers run before the window exists, so it is never there without a limit.
        thread(name = "overlay limit", priority = Thread.MAX_PRIORITY) {
            while (!gone) {
                if (ageMs >= LIMIT_MS) Process.killProcess(Process.myPid())
                Thread.sleep(20)
            }
        }
        main.postDelayed(ask, ASK_MS)
        val params = LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED or LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.START
        params.title = "MidFrame overlay"
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            params.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            params.fitInsetsTypes = 0
        }
        // Surface.setFrameRate alone is not enough here: after some seconds vivo's system
        // drops the screen to 60 Hz. Asking for the display mode itself is the stronger wish.
        @Suppress("DEPRECATION") val display = windows.defaultDisplay
        display.supportedModes.filter { it.physicalWidth == display.mode.physicalWidth && it.physicalHeight == display.mode.physicalHeight }
            .maxByOrNull { it.refreshRate }?.let { params.preferredDisplayModeId = it.modeId }
        if (android.os.Build.VERSION.SDK_INT >= 35) params.isFrameRatePowerSavingsBalanced = false
        try {
            windows.addView(view, params)
        } catch (e: Exception) {
            gone = true
            main.removeCallbacks(ask)
            throw e
        }
    }

    fun remove() {
        if (gone) return
        main.removeCallbacks(ask)
        windows.removeViewImmediate(view)
        gone = true  // last, so the limit still holds if the removal fails
    }
}
