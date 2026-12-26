package com.midframe.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.io.File

/**
 * Says in words if Shizuku is ready, and has one button for every game of [GameService.GAMES] that is installed.
 *
 * Writes steps.csv: the clock in ms, ms since the phone was started, what happened.
 */
class StartActivity : Activity() {
    private companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"
        const val RUNS = 10  // as many logs are kept
    }

    private enum class State(val words: String, val button: String?) {
        MISSING("Shizuku is not installed. MidFrame needs this free app to run a game behind it. You find it in the Play Store.", null),
        STOPPED("Shizuku is not running. It has to be started again after every restart of the phone. Open it and start it there with wireless debugging, " +
            "then come back here.", "Open Shizuku"),
        REFUSED("Shizuku is running, but MidFrame is not allowed to use it yet.", "Allow MidFrame"),
        READY("Ready. Choose a game.", null),
    }

    private lateinit var says: TextView
    private lateinit var next: Button
    private val games = ArrayList<Button>()
    private var last: State? = null

    private val changed = Shizuku.OnBinderReceivedListener { runOnUiThread(::show) }
    private val gone = Shizuku.OnBinderDeadListener { runOnUiThread(::show) }
    private val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread(::show) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column {
            says = text()
            next = button("") { if (last == State.STOPPED) openShizuku() else Shizuku.requestPermission(1) }
            for ((name, activity) in GameService.GAMES) {
                val app = activity.substringBefore('/')
                val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)) } catch (e: PackageManager.NameNotFoundException) { continue }
                games += button("Play $label") { play(name) }
            }
            if (games.isEmpty()) text("None of the games that MidFrame can start is installed.")
            text("\nThe home button pauses the game, the icon of MidFrame or of the game brings it back. To end it, quit it in its own menu.")
            text("\nWhat Shizuku changes on your phone\n\n" +
                "It gives the apps that you allow the same rights as a computer with USB debugging. Allow only apps that you trust.\n\n" +
                "When it starts, it gives itself the permission to change protected settings. It may also switch off the time after which Android " +
                "forgets computers that were allowed to debug. Stopping Shizuku does not undo either. Removing it takes the permission away, and the " +
                "time can be switched on again in the developer options.\n\n" +
                "Wireless debugging is only needed to start it. Switch it off afterwards.")
        }
        note("start screen opened")
        Shizuku.addBinderReceivedListener(changed)
        Shizuku.addBinderDeadListener(gone)
        Shizuku.addRequestPermissionResultListener(answered)
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeBinderReceivedListener(changed)
        Shizuku.removeBinderDeadListener(gone)
        Shizuku.removeRequestPermissionResultListener(answered)
    }

    private fun look() = when {
        runCatching { packageManager.getPackageInfo(SHIZUKU, 0) }.isFailure -> State.MISSING
        !Shizuku.pingBinder() -> State.STOPPED
        Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.REFUSED
        else -> State.READY
    }

    private fun show() {
        val state = look()
        if (state != last) note("Shizuku: ${state.name.lowercase()}")
        last = state
        says.text = state.words
        next.text = state.button
        next.visibility = if (state.button == null) Button.GONE else Button.VISIBLE
        for (b in games) b.isEnabled = state == State.READY
    }

    private fun openShizuku() {
        note("open Shizuku")
        packageManager.getLaunchIntentForPackage(SHIZUKU)?.let(::startActivity)
    }

    private fun play(name: String) {
        note("play $name")
        File(getExternalFilesDir(null), "runs").listFiles()?.sorted()?.dropLast(RUNS - 1)?.forEach { it.deleteRecursively() }
        startActivity(Intent(this, GameWindowActivity::class.java).putExtra("game", name).putExtra("log", true))
    }

    private fun note(what: String) = File(getExternalFilesDir(null), "steps.csv").appendText("${System.currentTimeMillis()},${SystemClock.elapsedRealtime()},$what\n")
}
