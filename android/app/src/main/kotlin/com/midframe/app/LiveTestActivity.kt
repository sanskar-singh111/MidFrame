package com.midframe.app

import android.app.Activity
import android.content.Intent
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
            button("Test the 90 second limit") { limit(false) }
            button("Same, with the app hanging") { limit(true) }
            message = text()
        }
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
