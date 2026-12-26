package com.midframe.app

import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.view.MotionEvent

/**
 * Passes every finger on to the game. An app may not touch another display, the helper may: it gets the
 * event's times, and for each finger its number and its place as a share of the picture.
 */
object Touches {
    const val FINGERS = IBinder.FIRST_CALL_TRANSACTION
    const val FOCUS = FINGERS + 1

    /** From the helper, through [Bridge]. Null as long as no game runs. */
    @Volatile var game: IBinder? = null

    /** Makes MidFrame the app in front again, for the system. The game does not need that to get its touches. */
    fun takeFocus() {
        val data = Parcel.obtain()
        try {
            game?.transact(FOCUS, data, null, IBinder.FLAG_ONEWAY)
        } catch (gone: RemoteException) {
            game = null
        } finally {
            data.recycle()
        }
    }

    fun pass(e: MotionEvent, width: Int, height: Int) {
        val to = game ?: return
        val data = Parcel.obtain()
        try {
            data.writeLong(e.downTime)
            data.writeLong(e.eventTime)
            data.writeInt(e.action)
            data.writeInt(e.pointerCount)
            for (i in 0 until e.pointerCount) {
                data.writeInt(e.getPointerId(i))
                data.writeFloat(e.getX(i) / width)
                data.writeFloat(e.getY(i) / height)
                data.writeFloat(e.getPressure(i))
            }
            to.transact(FINGERS, data, null, IBinder.FLAG_ONEWAY)  // does not wait, and keeps the order
        } catch (gone: RemoteException) {
            game = null
        } finally {
            data.recycle()
        }
    }
}
