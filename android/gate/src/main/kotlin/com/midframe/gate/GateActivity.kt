package com.midframe.gate

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One button. It asks Shizuku for permission, starts [GateService] in Shizuku's process and prints one line for each question.
 * The class stays there between two presses, so the second press shows if it survived. Everything is also added to gate.txt.
 */
class GateActivity : Activity() {
    private companion object {
        const val SECONDS = 60
        const val GOAL = 57.0
    }

    private lateinit var text: TextView
    private lateinit var button: Button
    private lateinit var spinner: Spinner
    private val file by lazy { File(getExternalFilesDir(null), "gate.txt") }
    private val kept by lazy { getSharedPreferences("gate", Context.MODE_PRIVATE) }
    @Volatile private var service: IBinder? = null
    private var no = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { preferredDisplayModeId = display!!.supportedModes.maxBy { it.refreshRate }.modeId }
        button = Button(this).apply { text = "Run the gate"; setOnClickListener { start() } }
        text = TextView(this).apply { textSize = 13f; setTextIsSelectable(true) }
        spinner = Spinner(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 120, 40, 40)
            addView(button)
            addView(spinner, LinearLayout.LayoutParams.MATCH_PARENT, 60)
            addView(ScrollView(context).apply { addView(text) })
        })
    }

    /** Draws something new for every refresh, as MidFrame would. Otherwise the phone may slow its screen down. */
    private class Spinner(context: Context) : View(context) {
        private val paint = Paint().apply { color = Color.GREEN }
        @Volatile var n = 0
            private set
        override fun onDraw(c: Canvas) {
            c.drawRect((n * 8 % width).toFloat(), 0f, (n * 8 % width + 40).toFloat(), height.toFloat(), paint)
            n++
            postInvalidateOnAnimation()
        }
    }

    private fun say(line: String) {
        file.appendText(line + "\n")
        runOnUiThread { text.append(line + "\n") }
    }

    private fun answer(question: String, yes: Boolean, detail: String) {
        if (!yes) no++
        say("${if (yes) "YES" else "NO "}  $question\n     $detail")
    }

    private fun start() {
        button.isEnabled = false
        text.text = ""
        thread {
            no = 0
            try {
                gate()
            } catch (e: Throwable) {
                answer("it ran to the end", false, "$e")
            }
            say(if (no == 0) "every answer is yes\n" else "$no answers are no\n")
            runOnUiThread { button.isEnabled = true }
        }
    }

    private fun gate() {
        val cable = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        say("${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}, ${if (cable) "with" else "without"} cable")
        val there = Shizuku.pingBinder()
        answer("Shizuku runs", there, if (there) "server ${Shizuku.getVersion()}.${Shizuku.getServerPatchVersion()}, user ${Shizuku.getUid()}, ${Shizuku.getSELinuxContext()}" else "no connection")
        if (!there) return
        val allowed = allowed()
        answer("it allows this app", allowed, if (allowed) "permission given" else "permission refused")
        if (!allowed || !connect()) return

        val hello = ask(GateService.HELLO)
        answer("our class runs as the shell", hello.startsWith("uid 2000,"), hello)
        val process = Regex("process \\d+, Shizuku's process \\d+").find(hello)?.value ?: ""
        val before = kept.getString("process", "")
        say(if (before == process) "     the same processes as at the last press, so both kept running" else "     new processes since the last press")
        kept.edit().putString("process", process).apply()

        val numbers = ArrayList<Pair<Long, Int>>()
        val hands = HandlerThread("pictures").apply { start() }
        ImageReader.newInstance(GateService.W, GateService.H, PixelFormat.RGBA_8888, 4).use { reader ->
            reader.setOnImageAvailableListener({ r ->
                r.acquireNextImage()?.use { val p = it.planes[0]; synchronized(numbers) { numbers.add(System.nanoTime() to GateService.number(p.buffer, p.rowStride)) } }
            }, Handler(hands.looper))
            val made = ask(GateService.DISPLAY) { reader.surface.writeToParcel(it, 0) }
            answer("it makes the same display", made.contains("the system says 0x1fdcb ") && made.contains("STEAL_TOP_FOCUS_DISABLED"), made)
            if (made.startsWith("failed")) return
            try {
                val game = ask(GateService.GAME)
                Thread.sleep(3000)
                val begin = System.nanoTime()
                val drawn = IntArray(SECONDS + 1)
                for (s in 0..SECONDS) { if (s > 0) Thread.sleep(1000); drawn[s] = spinner.n }
                val rates = (1..SECONDS).map { drawn[it] - drawn[it - 1] }
                val end = System.nanoTime()
                val seen = synchronized(numbers) { numbers.filter { it.first in begin..end && it.second >= 0 } }
                val perSecond = seen.distinctBy { it.second }.size / ((end - begin) / 1e9)
                val slowest = (0 until SECONDS).minOf { s -> seen.filter { (it.first - begin) / 1_000_000_000 == s.toLong() }.distinctBy { it.second }.size }
                answer("the test game runs in the place at 60 Hz", game.endsWith("started") && perSecond >= GOAL,
                    "$game; %.2f different pictures per second for $SECONDS s, slowest second $slowest; this screen %d to %d Hz".format(Locale.US, perSecond, rates.min(), rates.max()))
                val swipe = ask(GateService.SWIPE)
                answer("a swipe arrives, and the focus is ours again", swipe.contains("saw: swipe;") && swipe.contains("at the end 0,$packageName/"), swipe)
            } finally {
                say("     display: ${ask(GateService.CLOSE)}")
                hands.quitSafely()
            }
        }
    }

    private fun allowed(): Boolean {
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
        val done = CountDownLatch(1)
        val heard = Shizuku.OnRequestPermissionResultListener { _, _ -> done.countDown() }
        Shizuku.addRequestPermissionResultListener(heard)
        Shizuku.requestPermission(1)
        done.await(60, TimeUnit.SECONDS)
        Shizuku.removeRequestPermissionResultListener(heard)
        return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }

    private fun connect(): Boolean {
        if (service?.pingBinder() == true) return true
        val done = CountDownLatch(1)
        val args = Shizuku.UserServiceArgs(ComponentName(packageName, GateService::class.java.name)).daemon(true).processNameSuffix("gate").tag("gate").version(BuildConfig.VERSION_CODE)
        runOnUiThread {
            Shizuku.bindUserService(args, object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) { service = binder; done.countDown() }
                override fun onServiceDisconnected(name: ComponentName) { service = null }
            })
        }
        val ok = done.await(20, TimeUnit.SECONDS)
        if (!ok) answer("our class starts", false, "no answer for 20 s")
        return ok
    }

    private fun ask(code: Int, fill: (Parcel) -> Unit = {}): String {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            fill(data)
            val binder = service ?: return "failed: the class is gone"
            if (!binder.transact(code, data, reply, 0)) return "failed: not understood"
            return reply.readString() ?: "failed: no answer"
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
