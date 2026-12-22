package com.midframe.app

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

const val TAG = "MidFrame"

/** A plain scrolling column that stays clear of the system bars. */
fun Activity.column(build: LinearLayout.() -> Unit) {
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val list = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
        build()
    }
    setContentView(ScrollView(this).apply {
        addView(list)
        clipToPadding = false
        keepClearOfBars()
    })
}

fun View.keepClearOfBars() = setOnApplyWindowInsetsListener { v, insets ->
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(b.left, b.top, b.right, b.bottom)
    } else {
        @Suppress("DEPRECATION")
        v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
            insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
    }
    insets
}

fun LinearLayout.text(value: String = "", mono: Boolean = false) = TextView(context).also {
    it.text = value
    it.textSize = if (mono) 11f else 15f
    if (mono) it.typeface = Typeface.MONOSPACE
    it.setTextIsSelectable(mono)
    addView(it)
}

fun LinearLayout.button(label: String, onClick: () -> Unit) = Button(context).also {
    it.text = label
    it.isAllCaps = false
    it.setOnClickListener { onClick() }
    addView(it)
}

/**
 * Writes to the log and to report.txt in the app's own folder on shared storage.
 * Some phones hide app logs; adb can always read the file.
 */
fun Context.note(line: String) {
    line.lines().forEach { Log.i(TAG, it) }
    getExternalFilesDir(null)?.let { File(it, "report.txt").appendText(line + "\n") }
}

/** Shows a report on screen and notes it down. */
fun Activity.report(view: TextView, line: String) {
    note(line)
    runOnUiThread { view.append(line + "\n") }
}

val Activity.videoUri: Uri? get() = intent.data
