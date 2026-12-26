package com.midframe.app

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.view.Surface

/**
 * Hands the surface for the game's pictures to the helper, which makes the virtual display, and takes the
 * helper's end for the touches. Only the USB shell gets through: whoever has the surface decides what MidFrame
 * shows, and whoever gets the touches sees what is typed.
 */
class Bridge : ContentProvider() {
    companion object {
        @Volatile var surface: Surface? = null
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (Binder.getCallingUid() != Process.SHELL_UID) throw SecurityException("only for the USB shell")
        val giveUp = System.nanoTime() + 5_000_000_000
        while (surface == null && System.nanoTime() < giveUp) Thread.sleep(20)
        extras?.getBinder("touches")?.let { Touches.game = it }
        return Bundle().apply { putParcelable("surface", surface) }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0
}
