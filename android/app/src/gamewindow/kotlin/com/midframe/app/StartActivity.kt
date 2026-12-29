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
 * Says in words if Shizuku is ready, with the steps to start it if it is not, and has one button for every game of [GameService.GAMES] that is installed.
 *
 * Writes steps.csv: the clock in ms, ms since the phone was started, what happened.
 */
class StartActivity : Activity() {
    private companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"
        const val RUNS = 10  // as many logs are kept

        // The names are those of Android and of Shizuku 13.6 in English.
        const val STEPS = """
The first start of Shizuku

1. Install Shizuku from the Play Store.
2. Switch on the developer options: open the phone's settings, look for the build number under "About phone" and tap it seven times. On some phones it has another name or place.
3. Connect to Wi-Fi. In the developer options switch on "USB debugging" and "Wireless debugging". On a OnePlus phone also switch on "Disable permission monitoring".
4. Open Shizuku and tap "Pairing". Allow its notifications, the code is typed in there.
5. In the settings tap the words "Wireless debugging", then "Pair device with pairing code". Leave the code on the screen, pull down the notifications and type it into the one from Shizuku.
6. Go back to Shizuku and tap "Start" under "Start via Wireless debugging". It says "Shizuku is running" at the top.
7. Come back here and tap "Allow MidFrame".
8. Switch "Wireless debugging" off again. Wi-Fi can go off too, Shizuku keeps running.

After every restart of the phone

Only steps 3 and 6 again, and then 8. Pairing and allowing are needed once.

If it does not work

Shizuku keeps searching for the pairing service: allow it to run in the background in the phone's battery settings. It does not start: switch "Wireless debugging" off and on again.
"""

        // The names are those of SuperTuxKart 1.5 in English.
        const val KART = """
If the picture of SuperTuxKart is mostly black

The game uses a graphics driver that does not work on your phone. Change it once, in the game's own menu:

1. Open SuperTuxKart by itself, without MidFrame.
2. In the main menu, not in a race, open Options (the wrench), then "Graphics", then "Custom settings...". If that page is mostly black too: "Graphics" is the third button on the left, "Custom settings..." is a little left of the middle, just below half the height.
3. Scroll down to "Render Driver", choose "OpenGL" and tap "Apply".
4. Close the game and start it here again.
"""
    }

    private enum class State(val words: String, val button: String?) {
        MISSING("Shizuku is not installed. MidFrame needs this free app to run a game behind it. The steps are below.", null),
        STOPPED("Shizuku is not running. It has to be started again after every restart of the phone. The steps are below.", "Open Shizuku"),
        REFUSED("Shizuku is running, but MidFrame is not allowed to use it yet.", "Allow MidFrame"),
        READY("Ready. Choose a game.", null),
    }

    private lateinit var says: TextView
    private lateinit var next: Button
    private lateinit var steps: TextView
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
            steps = text(STEPS)
            for ((name, activity) in GameService.GAMES) {
                val app = activity.substringBefore('/')
                val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)) } catch (e: PackageManager.NameNotFoundException) { continue }
                games += button("Play $label") { play(name) }
            }
            if (GameService.GAMES.getValue("stk").substringBefore('/').let { packageManager.getLaunchIntentForPackage(it) } != null) text(KART)
            if (games.isEmpty()) text("None of the games that MidFrame can start is installed.")
            text("\nThe home button pauses the game, the icon of MidFrame or of the game brings it back. To end it, quit it in its own menu.")
            text("\nWhat Shizuku changes on your phone\n\n" +
                "It gives the apps that you allow the same rights as a computer with USB debugging. Allow only apps that you trust.\n\n" +
                "When it starts, it gives itself the permission to change protected settings. It may also switch off the time after which Android " +
                "forgets computers that were allowed to debug. Stopping Shizuku does not undo either. Removing it takes the permission away, and the " +
                "time can be switched on again in the developer options.\n\n" +
                "Wireless debugging is only needed to start it. Switch it off afterwards.")
            text("\nLicences\n\nMidFrame: MIT License, Copyright (c) 2026 Sanskar Singh\nhttps://github.com/sanskar-singh111/MidFrame\n\n" +
                resources.openRawResource(R.raw.licences).bufferedReader().readText())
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
        steps.visibility = if (state == State.MISSING || state == State.STOPPED) TextView.VISIBLE else TextView.GONE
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
