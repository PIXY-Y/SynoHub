package com.synohub.core.network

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

/**
 * Keeps the userspace EasyTier P2P process alive during background downloads and media playback.
 */
class EasyTierForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        gate.promoted { stopSelfResult(startId) }
        return START_NOT_STICKY // An orphan notification must not be restarted without a tunnel.
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            networkText("EasyTier P2P 通道", "EasyTier P2P tunnel"),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = networkText("保持远程直连 NAS 的 P2P 隧道活跃", "Keeps the remote P2P tunnel to your NAS active")
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("SynoHub · EasyTier P2P")
            .setContentText(networkText("无 TUN 直连隧道运行中", "Direct tunnel running (no TUN)"))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "synohub_easytier"
        private const val NOTIFICATION_ID = 1001
        private val gate = TunnelForegroundGate()

        fun start(context: Context) {
            gate.start { context.startForegroundService(Intent(context, EasyTierForegroundService::class.java)) }
        }

        fun stop(context: Context) {
            gate.stop { context.stopService(Intent(context, EasyTierForegroundService::class.java)) }
        }
    }
}
