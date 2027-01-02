package com.androidcode.app.termux

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.androidcode.app.R
import com.androidcode.app.ui.MainActivity

/**
 * Foreground service that keeps the app process (and its PTY sessions) alive
 * while terminal sessions are running in the background.
 */
class TermuxService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Terminal sessions", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val count = TerminalSessions.sessions.size
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java)
                .putExtra("screen", "terminal")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(if (count == 1) "1 terminal session running" else "$count terminal sessions running")
            .setContentText("Tap to return to the Aurora Code terminal")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        when {
            Build.VERSION.SDK_INT >= 34 -> startForeground(
                2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
            Build.VERSION.SDK_INT >= 29 -> startForeground(
                2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            else -> startForeground(2, notification)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        active = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "terminal_sessions"
        private var active = false

        fun update(context: Context, count: Int) {
            val app = context.applicationContext
            if (count > 0) {
                val intent = Intent(app, TermuxService::class.java)
                runCatching {
                    if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent)
                    active = true
                }
            } else {
                stop(app)
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            if (active) {
                active = false
                runCatching { app.stopService(Intent(app, TermuxService::class.java)) }
            }
        }
    }
}
