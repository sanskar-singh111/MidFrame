package com.midframe.testgame

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.content.res.AssetManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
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
 * The icon "MidFrame in a game" starts it with MidFrame built in and a button to switch it.
 * measure.py starts it with one of these and works out the numbers:
 *
 *   --ez gate true             a different frame for every refresh at 120 Hz, no MidFrame
 *   --ez midframe true|false   60 fps with MidFrame built in, switched on or off
 *   --ez long true             with midframe: a 10 minute run that starts when the cable is pulled
 */
class GameActivity : Activity(), SurfaceHolder.Callback2 {
    private companion object {
        const val PLAIN = 0
        const val GATE = 1
        const val MIDFRAME = 2
        const val LONG_RUN_SECONDS = 600
        init { System.loadLibrary("testgame") }
    }

    private external fun start(surface: Surface, log: String, mode: Int, assets: AssetManager): Long
    private external fun setMidFrame(on: Boolean)
    private external fun setSecondsLeft(seconds: Int)
    private external fun press(x: Float, y: Float): Int
    private external fun stop(game: Long)
    private external fun count(tap: Int, swipe: Int, two: Int)

    private var game = 0L
    private var playingOn: Surface? = null
    private val counts = IntArray(3)
    private var downX = 0f
    private var downY = 0f
    private var fingers = 0
    private var moved = false
    private var mode = PLAIN
    private var midframe = true
    private val ui = Handler(Looper.getMainLooper())
    private var unpluggedFor = 0
    private var longRunEnds = 0L

    private fun file(name: String) = File(getExternalFilesDir(null), name)

    private fun readIntent() {
        for (name in listOf("frames.csv", "touches.csv", "state.csv")) file(name).delete()
        mode = when {
            intent.getBooleanExtra("gate", false) -> GATE
            intent.hasExtra("midframe") || intent.component?.shortClassName == ".MidFrameGame" -> MIDFRAME
            else -> PLAIN
        }
        midframe = intent.getBooleanExtra("midframe", true)
        setMidFrame(midframe)
        setSecondsLeft(if (intent.getBooleanExtra("long", false)) -2 else -1)
        unpluggedFor = 0
        longRunEnds = 0L
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        readIntent()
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
        if (intent.component != this.intent.component) {  // the other icon
            val surface = playingOn
            stopGame()
            setIntent(intent)
            readIntent()
            surface?.let { startGame(it) }  // else surfaceChanged is still to come
            return
        }
        if (!intent.getBooleanExtra("freeze", false) || game == 0L) return
        stopGame()
        file("touches.csv").appendText("${System.nanoTime()},frozen,0,clear\n")
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceRedrawNeeded(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        stopGame()
        startGame(holder.surface)
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) = stopGame()

    private fun startGame(surface: Surface) {
        playingOn = surface
        askForRate(surface, if (mode == PLAIN) 0f else 120f)
        game = start(surface, file("frames.csv").path, mode, assets)
        if (mode == MIDFRAME) ui.post(everySecond)
    }
    private fun stopGame() {
        ui.removeCallbacks(everySecond)
        if (game != 0L) stop(game)
        game = 0L
        playingOn = null
    }

    /** The same request the player makes. 0 means no wish. */
    private fun askForRate(surface: Surface, hz: Float) {
        if (Build.VERSION.SDK_INT >= 31) {
            surface.setFrameRate(hz, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
        } else if (Build.VERSION.SDK_INT >= 30) {
            surface.setFrameRate(hz, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        }
    }

    /** state.csv: time, MidFrame on, long run seconds left or -1, battery %, C, mV, uAh left, plugged, thermal status. */
    private val everySecond = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 1000)
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
            val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val now = SystemClock.elapsedRealtime()
            if (intent.getBooleanExtra("long", false) && longRunEnds == 0L) {
                unpluggedFor = if (plugged) 0 else unpluggedFor + 1
                if (unpluggedFor == 5) longRunEnds = now + LONG_RUN_SECONDS * 1000L
            }
            val left = if (longRunEnds > 0) maxOf(0L, (longRunEnds - now + 999) / 1000).toInt() else -1
            if (longRunEnds > 0) setSecondsLeft(left)
            val charge = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            val thermal = getSystemService(PowerManager::class.java).currentThermalStatus
            file("state.csv").appendText(listOf(System.nanoTime(), if (midframe) 1 else 0, left,
                100 * battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100),
                battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0, battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
                charge, if (plugged) 1 else 0, thermal).joinToString(",") + "\n")
            if (left == 0) {  // the last picture stays, nothing is drawn any more
                ui.removeCallbacks(this)
                ui.postDelayed({ stopGame() }, 500)
            }
        }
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
                val view = window.decorView
                val pressed = if (mode == MIDFRAME && kind == "tap") press(e.x / view.width, e.y / view.height) else -1
                if (pressed >= 0) {
                    midframe = pressed == 1
                    file("touches.csv").appendText("${System.nanoTime()},button,$pressed,clear\n")
                    return true
                }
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
