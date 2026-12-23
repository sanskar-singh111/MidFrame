package com.midframe.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.TextView

/** Finds out if live mode can work on this phone. A test, not the live mode itself. */
class LiveTestActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var message: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column {
            text("Live test").textSize = 22f
            status = text()
            text("\nWhy an accessibility service?\n" +
                "1. It tells this app which app is in front, so the test only runs over allowed offline games " +
                "and stops for every other app.\n" +
                "2. It is the only way to show a solid picture above a game and still let your touches through.\n\n" +
                "It cannot read what is on your screen. It turns itself off when a test ends, " +
                "so you have to turn it on again before each one.\n")
            button("Open accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            text("\nThe test: pick \"Share one app\" and choose the test game or Dead Trigger 2. The picture you then " +
                "see is a copy above the real game. It ends by itself after 65 seconds, or earlier if you open " +
                "another app, pull down the notifications or tap Stop there.\n")
            button("Live test, 60 seconds") { ask(Live.Mode.NORMAL) }
            button("Control: leave a strip of the game free") { ask(Live.Mode.STRIP) }
            button("Which drawing keeps 120 Hz?") { ask(Live.Mode.REFRESH) }
            button("Test the 90 second limit") { limit(false) }
            button("Same, with the app hanging") { limit(true) }
            message = text()
        }
    }

    private var mode = Live.Mode.NORMAL

    private fun ask(how: Live.Mode) {
        mode = how
        message.text = when {
            FrontAppService.instance == null -> "Turn the accessibility service on first."
            Live.running -> "A test is already running."
            Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                "The notification holds the stop button. Allow it, then start again."
            }
            else -> {
                @Suppress("DEPRECATION")
                startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 1)
                ""
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result == RESULT_OK && data != null) LiveService.start(this, result, data, mode)
        else message.text = "Capture was not allowed."
    }

    private fun limit(hang: Boolean) {
        val s = FrontAppService.instance
        message.text = when {
            s == null -> "Turn the accessibility service on first."
            Live.running -> "A test is already running."
            else -> { Live.testLimit(s, hang); "" }
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            status.text = "Accessibility service: ${if (FrontAppService.instance != null) "ON" else "OFF"}\n" +
                "Last test ended because: ${Live.lastEnd(this@LiveTestActivity)}"
            main.postDelayed(this, 300)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh.run()
    }

    override fun onPause() {
        main.removeCallbacks(refresh)
        super.onPause()
    }
}
