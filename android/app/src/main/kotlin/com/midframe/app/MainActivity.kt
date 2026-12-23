package com.midframe.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var chosen: TextView
    private val prefs by lazy { getSharedPreferences("main", MODE_PRIVATE) }
    private val video: Uri? get() = prefs.getString("video", null)?.let(Uri::parse)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        column {
            text("MidFrame").textSize = 24f
            text("Builds the frames between the frames of a video, 60 fps in, 120 fps out.")
            button("Self-test") { startActivity(Intent(this@MainActivity, SelfTestActivity::class.java)) }
            button("Pick a video") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), 1)
            }
            chosen = text()
            button("Benchmark") { open(BenchmarkActivity::class.java) }
            button("Play at 120 Hz") { open(PlayerActivity::class.java) }
            button("10 minute endurance run") { open(PlayerActivity::class.java, endurance = true) }
            button("Live test") { startActivity(Intent(this@MainActivity, LiveTestActivity::class.java)) }
        }
        showChosen()
    }

    private fun open(screen: Class<*>, endurance: Boolean = false) {
        val uri = video ?: return run { chosen.text = "Pick a video first." }
        startActivity(Intent(this, screen).setData(uri).putExtra("endurance", endurance))
    }

    private fun showChosen() {
        val name = video?.let { uri ->
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
        }
        if (name == null) prefs.edit().remove("video").apply()
        chosen.text = name ?: "No video picked."
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        // Keeps access to this one file after a restart.
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString("video", uri.toString()).apply()
        showChosen()
    }
}
