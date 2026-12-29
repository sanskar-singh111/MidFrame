package com.midframe.app

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.WindowInsets
import android.view.WindowManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Shows a game that runs on a virtual display behind this activity, with generated frames in between.
 * Draws straight into its own window, like [PlayerActivity]. With "game", a name of [GameService.GAMES], it starts that game itself with the
 * help of Shizuku, and with "log" it writes everything into a folder of its own, for [StartActivity]. Without "game" a computer does that over USB, through [Bridge]. For test scripts: "generate", "guard", "w" and "h"
 * of the game and the engine, and "budget", the time in ms from a picture's arrival until its generated
 * frame is planned for the screen.
 */
class GameWindowActivity : Activity(), SurfaceHolder.Callback2 {
    private var vsync: Vsync? = null
    private var game: GameWindow? = null
    private var guard: RefreshGuard? = null
    private var host: GameHost? = null
    private lateinit var folder: File

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            preferredDisplayModeId = mode120()
        }
        window.takeSurface(this)
        window.decorView  // creates it, the next line needs it
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        val files = getExternalFilesDir(null)!!
        val log = intent.getBooleanExtra("log", false)
        folder = if (log) File(files, "runs/" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())).apply { mkdirs() } else files
        for (old in listOf("window.csv", "window_gpu.csv", "refresh.csv", "host.csv")) File(folder, old).delete()
        intent.getStringExtra("game")?.let { host = GameHost(this, it, w, h, folder, log) }
    }

    /** For OxygenOS. It holds this window at 60 Hz, whatever Surface.setFrameRate asks for, but follows a preferred mode of the window. */
    @Suppress("DEPRECATION")
    private fun mode120(): Int {
        val now = windowManager.defaultDisplay.mode
        return windowManager.defaultDisplay.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .minByOrNull { abs(it.refreshRate - 120) }?.modeId ?: 0
    }

    private val w get() = intent.getIntExtra("w", 1600)
    private val h get() = intent.getIntExtra("h", 720)

    override fun onDestroy() {
        super.onDestroy()
        host?.close()
        host = null
    }

    /** For the game, as if it were in front. A swipe from the edge in the middle of a race must not end it. */
    @Deprecated("the new way does the same here")
    override fun onBackPressed() {
        if (host?.back() != true) finish()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val view = window.decorView
        // Otherwise moves are held back until the next refresh.
        if (e.actionMasked == MotionEvent.ACTION_DOWN && Build.VERSION.SDK_INT >= 30) view.requestUnbufferedDispatch(e)
        Touches.pass(e, view.width, view.height)
        return true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceRedrawNeeded(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        if (w < h || game != null) return  // still turning to landscape
        if (Build.VERSION.SDK_INT >= 31) {
            holder.surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
        } else if (Build.VERSION.SDK_INT >= 30) {
            holder.surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        }
        val v = Vsync().also { vsync = it }
        guard = RefreshGuard(folder, holder.surface, intent.getBooleanExtra("guard", true))
        game = GameWindow(this, folder, holder.surface, v, intent.getBooleanExtra("generate", true), intent.getIntExtra("budget", 21),
            this.w, this.h, intent.getIntExtra("recover", 15), host?.let { it::use } ?: { Bridge.surface = it }).apply { start() }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        guard?.close()
        guard = null
        game?.finish()
        game = null
        vsync?.close()
        vsync = null
    }
}
