package com.midframe.app

import android.content.Context
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import com.midframe.shell.Host
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs in a process of Shizuku with the rights of the USB shell, see docs/GAME_WINDOW.md, step 5. It answers only MidFrame itself,
 * and can only do what is listed here. It ends with MidFrame, however that ends: then the game and its display are gone too.
 */
class GameService(app: Context) : Binder() {
    companion object {
        const val FINGERS = Touches.FINGERS
        const val FOCUS = Touches.FOCUS
        const val OPEN = FOCUS + 1     // the display, with MidFrame's surface
        const val START = OPEN + 1     // a game of the list below on it
        const val SURFACE = START + 1  // another surface, or none while MidFrame is not to be seen
        const val CLOSE = SURFACE + 1
        const val DESTROY = 16777115   // Shizuku's own number

        /** The only apps that can be started. Offline games, no online games. */
        val GAMES = mapOf(
            "test" to "com.midframe.testgame/.GameActivity",
            "stk" to "org.supertuxkart.stk/.SuperTuxKartActivity",
            "tps" to "com.midframe.tpsdemo/com.godot.game.GodotAppLauncher",
        )
        const val GAME_HZ = 60f
        const val GOODBYE_MS = 2000L   // for the game to end by itself after its display is gone
    }

    private val uid = app.applicationInfo.uid
    private var display: VirtualDisplay? = null
    @Volatile private var id = 0
    private var w = 0
    private var h = 0
    private var area = 0
    private var game: String? = null
    private var ended = false
    private var awake: PowerManager.WakeLock? = null

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val caller = getCallingUid()
        if (code == DESTROY && (caller == uid || caller == Process.myUid())) {
            thread { end() }
            return true
        }
        if (code !in FINGERS..CLOSE) return super.onTransact(code, data, reply, flags)
        if (caller != uid) throw SecurityException("only for MidFrame")
        val answer = try {
            when (code) {
                FINGERS -> { if (id > 0) Host.send(Host.finger(data, w, h), id, 0); "" }
                FOCUS -> { Host.focusFront(); "" }
                OPEN -> open(data.readStrongBinder(), Surface.CREATOR.createFromParcel(data), data.readInt(), data.readInt())
                START -> start(data.readString()!!)
                SURFACE -> surface(if (data.readInt() == 1) Surface.CREATOR.createFromParcel(data) else null)
                else -> { thread { end() }; "closing" }
            }
        } catch (e: Throwable) {
            "failed: " + generateSequence(e) { it.cause }.joinToString("; ")
        }
        reply?.writeString(answer)
        return true
    }

    /** [alive] dies with MidFrame. */
    @Synchronized private fun open(alive: IBinder, surface: Surface, width: Int, height: Int): String {
        check(display == null) { "there is a display already" }
        alive.linkToDeath({ end() }, 0)
        w = width
        h = height
        val context = Host.context()
        Host.connect()
        display = Host.display(context, surface, w, h, 320 * h / 720, Host.flags(true), 0f).also { id = it.display.displayId }
        SystemClock.sleep(300)  // until the window system knows the display
        area = Host.area(id, GAME_HZ)
        awake = Host.awake(context, id).apply { acquire() }
        return "display $id, place $area, process ${Process.myPid()} of user ${Process.myUid()}"
    }

    /** Not synchronized: it takes as long as the game does to draw, and MidFrame may have to take its surface back in the meantime. */
    private fun start(name: String): String {
        val activity = GAMES[name] ?: return "failed: not on the list"
        check(id > 0) { "no display" }
        game = activity.substringBefore('/')
        run("am", "force-stop", game!!)
        // Not in the list of recent apps: the player would open it there on the phone's own screen, without MidFrame.
        val said = run("am", "start", "-W", "--activity-exclude-from-recents", "--display", "$id", "--task-display-area-feature-id", "$area", "-n", activity)
        return if ("Status: ok" in said) "started $name" else "failed: ${said.trim()}"
    }

    @Synchronized private fun surface(surface: Surface?): String {
        val d = display ?: return "failed: no display"
        if (surface == null) awake?.release()
        d.surface = surface
        if (surface != null) {
            awake?.acquire()
            Host.wake(id)
        }
        return if (surface == null) "no surface" else "surface"
    }

    @Synchronized private fun end() {
        if (ended) return
        ended = true
        id = 0
        try {
            display?.release()  // the system ends the game's screen, as if the player had closed it
            game?.let {
                SystemClock.sleep(GOODBYE_MS)
                // Not if it has a screen: MidFrame may have started it again already. "am kill" would check that, but leaves games that had sound.
                if (" $it/" !in run("dumpsys", "activity", "activities")) run("am", "force-stop", it)
            }
        } finally {
            exitProcess(0)
        }
    }

    private fun run(vararg command: String): String {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().also { p.waitFor() }
    }
}
