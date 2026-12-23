package com.midframe.app

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/**
 * The player, and the 10 minute endurance run, which is the same playback with a log.
 *
 * Video goes straight into this activity's own window, the way native games
 * draw. With a SurfaceView, vivo's Funtouch OS takes picture plus sound for an
 * ordinary video and drops the screen to 60 Hz three seconds after a touch,
 * whatever Surface.setFrameRate asks for. The controls need a window of their
 * own because of this, a dialog that belongs to the activity.
 */
class PlayerActivity : Activity(), SurfaceHolder.Callback2 {
    private val endurance by lazy { intent.getBooleanExtra("endurance", false) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var toggle: Switch
    private lateinit var controls: Dialog
    private var surface: Surface? = null
    private var vsync: Vsync? = null
    private var player: Player? = null
    private var log: EnduranceLog? = null
    private var size = 720
    private var seconds = 0
    private var missed = 0
    private var dropped = 0
    private var unpluggedFor = 0
    private var finished = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        size = intent.getIntExtra("size", size)  // for test scripts
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (isWide(this, videoUri!!)) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.takeSurface(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            keepClearOfBars()
            val row = LinearLayout(context)
            toggle = Switch(context).apply {
                text = "Generated frames "
                isChecked = true
                isEnabled = !endurance
                setOnCheckedChangeListener { _, on ->
                    player?.generate = on
                    resetCounts()
                }
            }
            row.addView(toggle)
            if (!endurance) {
                lateinit var pick: android.widget.Button
                pick = row.button("Engine ${size}p") {
                    size = when (size) { 540 -> 720; 720 -> 1080; else -> 540 }
                    pick.text = "Engine ${size}p"
                    restart()
                }
            }
            addView(row)
            status = text(mono = true)
            status.setTextIsSelectable(false)
            status.setShadowLayer(4f, 0f, 0f, 0xff000000.toInt())
        }
        controls = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar).apply {
            setContentView(panel)
            window!!.apply {
                setBackgroundDrawable(null)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
                setGravity(Gravity.TOP or Gravity.START)
                setLayout(-2, -2)
            }
            show()
        }
        window.decorView  // creates it, the next line needs it
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onDestroy() {
        controls.dismiss()
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceRedrawNeeded(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        surface = holder.surface
        askFor120(holder.surface)
        if (finished) return
        if (vsync == null) {
            vsync = Vsync()
            ui.postDelayed(everySecond, 1000)
        }
        if (endurance) {
            if (log == null) status.text = "Unplug the phone. The run starts by itself 5 seconds later."
        } else {
            restart()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        ui.removeCallbacksAndMessages(null)
        stopPlayer()
        surface = null
        vsync?.close()
        vsync = null
        log?.let {
            it.close()
            log = null
            finished = true
            status.text = "The run was interrupted. Saved so far: ${it.name}"
        }
    }

    private fun askFor120(surface: Surface) {
        if (Build.VERSION.SDK_INT >= 31) {
            surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
        } else if (Build.VERSION.SDK_INT >= 30) {
            surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        }
    }

    private fun restart() {
        stopPlayer()
        resetCounts()
        player = Player(this, videoUri!!, surface ?: return, vsync ?: return, size) { failure ->
            ui.post { if (failure != null) status.text = "Playback failed: $failure" }
        }.apply {
            generate = toggle.isChecked
            start()
        }
    }

    private fun stopPlayer() {
        player?.close()
        player = null
    }

    private fun resetCounts() {
        seconds = 0
        missed = 0
        dropped = 0
    }

    private val everySecond = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 1000)
            tick()
        }
    }

    private fun tick() {
        val hz = vsync?.hz ?: return
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val batteryC = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val batteryPercent = battery?.let { 100 * it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100) } ?: 0
        if (endurance && player == null && !finished) {
            unpluggedFor = if (plugged) 0 else unpluggedFor + 1
            if (unpluggedFor >= 5) {
                log = EnduranceLog(this)
                restart()
            } else if (unpluggedFor > 0) {
                status.text = "Unplugged. Starting in ${5 - unpluggedFor}..."
            } else {
                status.text = "Unplug the phone. The run starts by itself 5 seconds later."
            }
            return
        }
        val p = player ?: return
        if (!p.isAlive) return
        seconds++
        val r = p.take()
        // The first two seconds are start-up and are not counted.
        if (seconds <= 2) return
        missed += r.missed
        dropped += r.dropped
        val line = "%s\nscreen %.1f Hz%s, shown %d fps (%d generated)\nmissed %d, dropped %d in %d s\nengine %.2f ms median, %.2f p95; picture-sound %+.1f ms; thermal %d; battery %.1f C".format(
            p.info, hz, if (hz < 115) " (the phone is holding it below 120)" else "", r.shown, r.generatedShown, missed, dropped, seconds - 2,
            r.engineMs.median(), r.engineMs.percentile(0.95), r.soundErrorMs.median(), power.currentThermalStatus, batteryC)
        status.text = line
        val l = log
        if (l == null) {
            note("player: " + line.replace('\n', '|') + " clockSteps ${r.clockSteps} copy %.2f draw %.2f probe %.4f".format(r.copyMs.median(), r.drawMs.median(), r.probeMs.median()))
            return
        }
        val headroom = if (Build.VERSION.SDK_INT >= 30) power.getThermalHeadroom(10) else Float.NaN
        l.add(r, hz, power.currentThermalStatus, headroom, batteryC, batteryPercent, plugged)
        status.append("\nendurance ${l.rows} of ${EnduranceLog.SECONDS} s")
        if (l.rows >= EnduranceLog.SECONDS) {
            finished = true
            stopPlayer()
            l.close()
            log = null
            status.text = l.summary() + "\nYou can plug the phone back in."
            note(l.summary())
        }
    }
}
