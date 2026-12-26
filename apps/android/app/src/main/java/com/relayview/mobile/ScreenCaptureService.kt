package com.relayview.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps an OS-visible media-projection foreground service active while the
 * Activity's WebRTC capturer uses the single-use MediaProjection grant.
 *
 * The MediaProjection result Intent is intentionally NOT consumed here.
 * ScreenCapturerAndroid consumes it once in the same process.
 */
class ScreenCaptureService : Service() {
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Active screen sharing", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("RelayView screen sharing")
            .setContentText("Your screen is being shared. Return to RelayView to stop.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.relayview.mobile.START_CAPTURE"
        const val ACTION_STOP = "com.relayview.mobile.STOP_CAPTURE"
        private const val CHANNEL_ID = "relayview_screen"
        private const val NOTIFICATION_ID = 2401
    }
}
