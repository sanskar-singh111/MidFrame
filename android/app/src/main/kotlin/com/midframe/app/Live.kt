package com.midframe.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.TextView

/** One live session at a time. Main thread only. */
@SuppressLint("StaticFieldLeak")  // the service is let go in end()
object Live {
    private val main = Handler(Looper.getMainLooper())
    private var service: FrontAppService? = null
    private var overlay: Overlay? = null
    val running get() = service != null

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
        overlay?.remove()
        overlay = null
        prefs(s).edit().putBoolean("running", false).putString("lastEnd", reason).commit()
        s.note("live: ended, $reason" + (age?.let { ", overlay was up for %.2f s".format(it / 1000.0) } ?: ""))
        s.disableSelf()
    }

    fun inFront(app: String?, window: String?) {
        service?.note("live: in front $app, $window")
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
