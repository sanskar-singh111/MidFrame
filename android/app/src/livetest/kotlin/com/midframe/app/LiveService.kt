package com.midframe.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder

/** Android wants a foreground service for screen capture. Its notification has the stop button. */
class LiveService : Service() {
    companion object {
        private const val STOP = "stop"
        private const val CHANNEL = "live"

        fun start(context: Context, result: Int, consent: Intent, mode: Live.Mode) {
            context.startForegroundService(Intent(context, LiveService::class.java)
                .putExtra("result", result).putExtra("consent", consent).putExtra("mode", mode.name))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == STOP) {
            Live.end("the stop button")
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Live test", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, LiveService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("MidFrame live test")
            .setContentText("Showing a captured game. Ends by itself.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        startForeground(1, notification, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)

        @Suppress("DEPRECATION")
        val consent = intent?.getParcelableExtra<Intent>("consent")
        val front = FrontAppService.instance
        if (consent == null || front == null || Live.running) {
            note("live: not started, the accessibility service is off or a test is running")
            if (!Live.running) stopSelf()
            return START_NOT_STICKY
        }
        val projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(intent.getIntExtra("result", 0), consent)
        Live.start(front, projection, Live.Mode.valueOf(intent.getStringExtra("mode")!!))
        return START_NOT_STICKY
    }
}
