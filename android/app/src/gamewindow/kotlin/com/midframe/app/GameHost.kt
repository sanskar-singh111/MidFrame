package com.midframe.app

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.view.Surface
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MidFrame's end of [GameService]: asks Shizuku to start it, gives it the surface for the game's pictures and has it start the
 * game. When MidFrame leaves the screen its surface goes away and so does the display's, which makes the system pause the game.
 * When MidFrame comes back the same game gets the new surface.
 *
 * Writes host.csv into [folder]: time in ns, what happened. With [log] the helper writes helper.log there, see [GameLog].
 */
class GameHost(private val activity: Activity, private val game: String, private val w: Int, private val h: Int, private val folder: File, private val log: Boolean) {
    private val worker = Executors.newSingleThreadExecutor()
    private val alive = Binder()  // the service ends when this one's process does
    private val file = File(folder, "host.csv")
    @Volatile private var service: IBinder? = null
    @Volatile private var closed = false
    private val lock = Any()
    private var surface: Surface? = null
    private var given: Surface? = null
    private var opened = false
    @Volatile private var started = false
    private val stopped = AtomicBoolean()

    // A name of its own for every start. Otherwise a quick second start would get the helper of the first one, which is just ending.
    private val args = Shizuku.UserServiceArgs(ComponentName(activity.packageName, GameService::class.java.name))
        .daemon(false).processNameSuffix("game").tag("game ${System.nanoTime()}").version(1)
    private val connected = CountDownLatch(1)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = binder
            connected.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            release()
            if (!closed) stop("the game has ended")
        }
    }

    /** The surface for the game, from the drawing thread. With null the old one is out of use when this returns. */
    fun use(s: Surface?) {
        try {
            synchronized(lock) {
                surface = s
                if (opened) return hand()
            }
            if (s != null) worker.execute {
                try {
                    open()
                } catch (e: Exception) {
                    stop("$e")
                }
            }
        } catch (e: Exception) {  // the service is gone, or MidFrame is closed
            stop("$e")
        }
    }

    /** The back key belongs to the game. False if there is none yet. */
    fun back(): Boolean = opened && try { ask(GameService.BACK); true } catch (e: Exception) { false }

    /** Gives the display what [surface] is now, if it has something else. */
    private fun hand() {
        val s = surface
        if (s === given) return
        note(ask(GameService.SURFACE) { it.writeInt(if (s == null) 0 else 1); s?.writeToParcel(it, 0) })
        given = s
    }

    private fun open() {
        if (service == null) connect()
        synchronized(lock) {
            if (opened) return
            val s = surface ?: return  // gone again in the meantime, the next surface tries again
            note(ask(GameService.OPEN) { it.writeStrongBinder(alive); s.writeToParcel(it, 0); it.writeInt(w); it.writeInt(h) })
            given = s
            opened = true
        }
        Touches.game = service
        if (log) ParcelFileDescriptor.open(File(folder, "helper.log"), ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY).use { fd ->
            note(ask(GameService.LOG) { fd.writeToParcel(it, 0) })
        }
        note(ask(GameService.START) { it.writeString(game) })
        started = true
    }

    private fun connect() {
        val there = CountDownLatch(1)
        val heard = Shizuku.OnBinderReceivedListener { there.countDown() }
        Shizuku.addBinderReceivedListenerSticky(heard)
        val runs = there.await(5, TimeUnit.SECONDS)
        Shizuku.removeBinderReceivedListener(heard)
        check(runs) { "Shizuku is not running" }
        check(allowed()) { "Shizuku does not allow MidFrame" }
        activity.runOnUiThread { Shizuku.bindUserService(args, connection) }
        check(connected.await(20, TimeUnit.SECONDS)) { "the helper did not start" }
        note("connected, Wi-Fi ${wifi()}")
    }

    private fun wifi() = if (Settings.Global.getInt(activity.contentResolver, Settings.Global.WIFI_ON, 0) == 0) "off" else "on"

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

    private fun ask(code: Int, fill: (Parcel) -> Unit = {}): String {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            fill(data)
            val answer = if (service?.transact(code, data, reply, 0) == true) reply.readString() ?: "" else "failed: the helper is gone"
            check(!answer.startsWith("failed")) { answer }
            return answer
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun note(what: String) = file.appendText("${System.nanoTime()},$what\n")

    private fun stop(why: String) {
        if (stopped.getAndSet(true)) return
        note("stopped: $why")
        activity.note("game window: $why")
        activity.runOnUiThread {
            if (!started) Toast.makeText(activity, "The game could not be started. " + why.substringAfter(": "), Toast.LENGTH_LONG).show()
            activity.finish()
        }
    }

    /** No more touches for our game. Another start may have put its own there already. */
    private fun release() {
        if (Touches.game === service) Touches.game = null
        service = null
    }

    /** MidFrame is closed for good. */
    fun close() {
        closed = true
        note("closed, Wi-Fi ${wifi()}")
        try {
            if (service != null) note(ask(GameService.CLOSE))
            release()
            Shizuku.unbindUserService(args, connection, true)
        } catch (e: Exception) {
            note("$e")
        }
        worker.shutdown()
    }
}
