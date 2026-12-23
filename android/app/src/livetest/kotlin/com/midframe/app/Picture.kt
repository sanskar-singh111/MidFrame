package com.midframe.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout

/**
 * What the overlay window holds: an opaque surface for the captured picture. There is more
 * than one way to get one, and this phone's refresh rate depends on which is used.
 */
class Picture(context: Context, private val way: Way, private val freeLines: Int, private val onSurface: (Surface?) -> Unit) : FrameLayout(context) {
    /** [busy]: the window itself also redraws on every refresh, an invisible pixel. */
    enum class Way(val child: Boolean, val busy: Boolean) {
        SURFACE_VIEW(false, false), CHILD(true, false), CHILD_BUSY(true, true), SURFACE_VIEW_BUSY(false, true), CHILD_REPEAT(true, false)
    }

    private var control: SurfaceControl? = null
    private var surface: Surface? = null

    init {
        if (!way.child) addView(SurfaceView(context).apply {
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.RGBX_8888)  // tells Android that nothing shines through
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) {
                    if (Build.VERSION.SDK_INT >= 31) h.surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
                    onSurface(h.surface)
                }
                override fun surfaceDestroyed(h: SurfaceHolder) = onSurface(null)
            })
        }, LayoutParams(-1, -1).apply { bottomMargin = freeLines })
        if (way.busy) addView(object : View(context) {
            override fun onDraw(canvas: Canvas) {
                canvas.drawColor(if (System.nanoTime() / 8_000_000 % 2 == 0L) Color.argb(1, 0, 0, 0) else Color.TRANSPARENT)
                postInvalidateOnAnimation()
            }
        }.apply { if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = 120f }, LayoutParams(1, 1))
    }

    // A surface of our own directly below the window, without a SurfaceView.
    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        if (way.child && Build.VERSION.SDK_INT >= 33) post { makeChild(w, h - freeLines) }
    }

    private fun makeChild(w: Int, h: Int) {
        if (Build.VERSION.SDK_INT < 33) return
        val root = rootSurfaceControl ?: return
        drop()
        val c = SurfaceControl.Builder().setName("MidFrame picture").setBufferSize(w, h).setFormat(PixelFormat.RGBX_8888).setOpaque(true).build()
        val t = root.buildReparentTransaction(c) ?: return
        t.setLayer(c, 1).setVisibility(c, true)
            .setFrameRate(c, 120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS).apply()
        control = c
        if (way == Way.CHILD_REPEAT) post(object : Runnable {
            override fun run() {  // ask again every second, as a video at a fixed 120 fps
                if (control !== c) return
                SurfaceControl.Transaction().use {
                    it.setFrameRate(c, 119f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS).apply()
                    it.setFrameRate(c, 120f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS).apply()
                }
                postDelayed(this, 1000)
            }
        })
        surface = Surface(c).also(onSurface)
    }

    private fun drop() {
        if (surface != null) onSurface(null)
        surface?.release()
        surface = null
        control?.let { c ->
            if (Build.VERSION.SDK_INT >= 29) SurfaceControl.Transaction().use { it.reparent(c, null).apply() }
            c.release()
        }
        control = null
    }

    override fun onDetachedFromWindow() {
        drop()
        super.onDetachedFromWindow()
    }
}
