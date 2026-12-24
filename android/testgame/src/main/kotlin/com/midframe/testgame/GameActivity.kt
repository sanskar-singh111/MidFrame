package com.midframe.testgame

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import java.io.File
import kotlin.math.hypot

/**
 * Shows the scene and counts touches. frames.csv and touches.csv go to the app's own folder.
 *
 * "am start ... --ez gate true" asks for 120 Hz and draws a different frame for every refresh.
 * measure.py starts that and works out the numbers.
 */
class GameActivity : Activity(), SurfaceHolder.Callback2 {
    private companion object { init { System.loadLibrary("testgame") } }

    private external fun start(surface: Surface, log: String, gate: Boolean): Long
    private external fun stop(game: Long)
    private external fun count(tap: Int, swipe: Int, two: Int)

    private var game = 0L
    private val counts = IntArray(3)
    private var downX = 0f
    private var downY = 0f
    private var fingers = 0
    private var moved = false

    private fun file(name: String) = File(getExternalFilesDir(null), name)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        for (name in listOf("frames.csv", "touches.csv")) file(name).delete()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.takeSurface(this)
        window.decorView  // creates it, the next line needs it
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** "am start ... --ez freeze true" stops the picture, to see what the live test does then. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.getBooleanExtra("freeze", false) || game == 0L) return
        stop(game)
        game = 0L
        file("touches.csv").appendText("${System.nanoTime()},frozen,0,clear\n")
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceRedrawNeeded(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        surfaceDestroyed(holder)
        val gate = intent.getBooleanExtra("gate", false)
        if (gate) askFor120(holder.surface)
        game = start(holder.surface, file("frames.csv").path, gate)
    }
    /** The same request the player makes. */
    private fun askFor120(surface: Surface) {
        if (Build.VERSION.SDK_INT >= 31) {
            surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
        } else if (Build.VERSION.SDK_INT >= 30) {
            surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        }
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (game != 0L) stop(game)
        game = 0L
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                fingers = 1
                moved = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> fingers = maxOf(fingers, e.pointerCount)
            MotionEvent.ACTION_MOVE -> if (hypot(e.x - downX, e.y - downY) > 3 * ViewConfiguration.get(this).scaledTouchSlop) moved = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val kind = if (e.actionMasked == MotionEvent.ACTION_CANCEL) "cancelled"
                    else if (fingers > 1) "two" else if (moved) "swipe" else "tap"
                listOf("tap", "swipe", "two").indexOf(kind).let { if (it >= 0) counts[it]++ }
                count(counts[0], counts[1], counts[2])
                // Games may refuse touches that Android marks as covered, so log the marks too.
                val covered = e.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
                file("touches.csv").appendText("${System.nanoTime()},$kind,$fingers,${if (covered) "covered" else "clear"}\n")
            }
        }
        return true
    }
}
