package com.moneroid.app.node

import android.app.ForegroundServiceStartNotAllowedException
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
import com.moneroid.app.AppGraph
import com.moneroid.app.MainActivity
import com.moneroid.app.R

/**
 * Keeps the app process running while a wallet syncs in the background, with a "Syncing…"
 * notification (FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC,
 * POST_NOTIFICATIONS). It runs only while blocks remain; when the sync ends it stops, and
 * a backgrounded wallet then locks. The notification names no wallet and no amount.
 */
class SyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.sync_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(getString(R.string.sync_notification))
            .setContentIntent(open)
            .setOngoing(true)
            .setLocalOnly(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
        startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        return START_NOT_STICKY
    }

    /** Android 15+: data-sync services have a daily time limit. A backgrounded wallet locks. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppGraph.endBackgroundSync(this)
        stopSelf()
    }

    companion object {
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, SyncService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed from the background (Android 12+): the sync goes on while the
                // process lives; the wallet locks when it ends.
                if (Build.VERSION.SDK_INT >= 31 && e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SyncService::class.java))
        }
    }
}
