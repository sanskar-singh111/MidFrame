package com.midframe.app

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.midframe.shell.Host
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import kotlin.concurrent.thread

/**
 * Writes down what only the shell can see, so that a game can be measured without a computer. Runs in [GameService]'s process and writes into a
 * file that MidFrame has opened. One line each, times in ns. android/testgame/played.py reads it:
 *
 *   game|own <handed over> <on the display> <GPU done>    pictures of the game, and of MidFrame
 *   heat mValue=.. mName=..                               temperatures, every 10 seconds
 *   system ...                                            lines of the system's log about the GPU, crashes and apps that hang
 *   what,time,...                                         everything else: screen, focus, battery, fingers, shizuku, race, own icon, gone
 */
class GameLog(to: ParcelFileDescriptor) {
    private companion object {
        const val PROBLEMS = "GPU (fault|hang|reset)|kbase|DEVICE_LOST|CONTEXT_LOST|EGL_BAD|GL_OUT_OF_MEMORY|Fatal signal|FATAL EXCEPTION|ANR in|lost device|device lost"

        // SuperTuxKart's own log has this line for every race that has loaded. In the first seconds it can still be the log of the time before.
        const val KART_LOG = "/sdcard/Android/data/org.supertuxkart.stk/files/supertuxkart/home/supertuxkart/config-0.10/stdout.log"
        const val TRACK = "Track: Overall scene complexity"
    }

    private val out = PrintWriter(ParcelFileDescriptor.AutoCloseOutputStream(to).bufferedWriter())
    @Volatile private var open = true
    @Volatile private var fingers = 0
    private var system: java.lang.Process? = null

    @Synchronized private fun line(text: String) { if (open) out.println(text) }

    fun note(what: String, vararg more: Any) = line((listOf(what, System.nanoTime()) + more).joinToString(","))
    fun finger() { fingers++ }

    fun start(game: String, app: String) {
        thread(isDaemon = true, name = "log pictures") { pictures(game, app) }
        thread(isDaemon = true, name = "log screen") { screen() }
        thread(isDaemon = true, name = "log system") {
            val p = ProcessBuilder("logcat", "-b", "main,system,crash", "-T", "1", "-v", "monotonic", "-e", PROBLEMS).redirectErrorStream(true).start().also { system = it }
            try {
                p.inputStream.bufferedReader().forEachLine { line("system $it") }
            } catch (e: IOException) {
                // close() ends logcat while this waits for its next line
            }
        }
    }

    fun close() {
        system?.destroy()
        synchronized(this) { open = false; out.close() }
    }

    private fun screen() {
        var focus = ""
        var hz = 0
        while (open) {
            Host.focus().let { if (it != focus) { focus = it; note("focus", it) } }
            Host.hz().let { if (it != hz) { hz = it; note("screen", it) } }
            SystemClock.sleep(50)
        }
    }

    /** The system remembers the last 127 pictures of a layer: two seconds of the game, one of MidFrame. */
    private inner class Layer(private val name: String, private val owner: String) {
        private var layer: String? = null
        private var last = 0L
        private var quiet = 0

        private fun read(of: String) = Host.dump("SurfaceFlinger", "--latency", of).lineSequence().map { it.trim().split(Regex("\\s+")) }
            .filter { it.size == 3 }.map { v -> v.map { it.toLongOrNull() ?: 0 } }.filter { it[0] > 0 }.toList()

        fun poll() {
            val new = layer?.let { read(it) }.orEmpty().filter { it[0] > last && it[1] < Long.MAX_VALUE && it[2] < Long.MAX_VALUE }
            for (v in new) line("$name ${v[0]} ${v[1]} ${v[2]}")
            if (new.isNotEmpty()) { last = new.maxOf { it[0] }; quiet = 0 }
            else if (layer == null || quiet++ % 4 == 1) layer = find()  // none yet, or a new one since MidFrame was away
        }

        private fun find(): String? = Regex("RequestedLayerState\\{(.*?) parentId=").findAll(Host.dump("SurfaceFlinger", "--list")).map { it.groupValues[1] }
            .filter { owner in it && !it.startsWith("ActivityRecord") && !it.startsWith("Window:") && !it.startsWith("Task") }
            .maxByOrNull { l -> read(l).maxOfOrNull { it[0] } ?: 0 }
    }

    private fun pictures(game: String, app: String) {
        val theirs = Layer("game", "$game/")
        val ours = Layer("own", "$app/")
        shizuku()
        var turn = 0
        var races = 1
        while (open) {
            try {
                ours.poll()
                if (turn % 2 == 0) {
                    theirs.poll()
                    fingers.let { if (it > 0) note("fingers", it); fingers -= it }
                }
                if (turn % 20 == 0) state()
                if (turn > 10 && turn % 2 == 0 && game == "org.supertuxkart.stk") File(KART_LOG).readText().split(TRACK).size.let { if (it > races) note("race", it - 1); races = it }
                if (turn % 2 == 0) synchronized(this) { if (open) out.flush() }
            } catch (e: Exception) {
                note("error", "log", e)
            }
            turn++
            SystemClock.sleep(480)
        }
    }

    private fun state() {
        Host.dump("thermalservice").substringAfter("from HAL").substringBefore("cooling").lineSequence()
            .mapNotNull { Regex("mValue=[\\d.]+.*?mName=(GPU|SKIN|BATTERY)\\b").find(it)?.value }.forEach { line("heat $it") }
        val battery = Host.dump("battery")
        note("battery", Regex(" level: (\\d+)").find(battery)?.groupValues?.get(1) ?: "?", if ("powered: true" in battery) "cable" else "battery")
    }

    /** When Shizuku was started, in seconds since the phone was. */
    private fun shizuku() {
        val server = File("/proc").listFiles().orEmpty().firstOrNull { p -> p.name.all(Char::isDigit) && runCatching { File(p, "cmdline").readText().startsWith("shizuku_server") }.getOrDefault(false) } ?: return
        note("shizuku", File(server, "stat").readText().substringAfterLast(") ").split(" ")[19].toLong() / 100.0)
    }
}
