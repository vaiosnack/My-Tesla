package com.example.teslacam.tesla

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.teslacam.R
import com.example.teslacam.ui.MainActivity
import com.example.teslacam.util.PermissionHelper

/** v1.3.0 테슬라 안전 경고·충전 미연결 알림 전용 채널과 알림. */
object TeslaNotifier {

    const val CHANNEL_SAFETY = "tesla_safety_channel"
    const val CHANNEL_CHARGE = "tesla_charge_channel"

    private const val TAG = "TeslaNotifier"
    private const val NOTIFICATION_ID_SAFETY = 2001
    private const val NOTIFICATION_ID_CHARGE = 2002
    private const val REQUEST_OPEN_TESLA = 2003

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val safety = NotificationChannel(
            CHANNEL_SAFETY,
            context.getString(R.string.tesla_safety_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.tesla_safety_channel_description)
        }
        val charge = NotificationChannel(
            CHANNEL_CHARGE,
            context.getString(R.string.tesla_charge_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.tesla_charge_channel_description)
        }
        manager.createNotificationChannel(safety)
        manager.createNotificationChannel(charge)
    }

    /** ② TPMS 저압·열림 경고 알림. */
    fun notifySafety(context: Context, message: String) {
        show(
            context = context,
            channelId = CHANNEL_SAFETY,
            notificationId = NOTIFICATION_ID_SAFETY,
            title = context.getString(R.string.tesla_safety_notification_title),
            message = message
        )
    }

    /** ③ 주차 후 충전 미연결 알림. */
    fun notifyChargeAlert(context: Context, message: String) {
        show(
            context = context,
            channelId = CHANNEL_CHARGE,
            notificationId = NOTIFICATION_ID_CHARGE,
            title = context.getString(R.string.tesla_charge_notification_title),
            message = message
        )
    }

    private fun show(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        message: String
    ) {
        if (!PermissionHelper.hasNotificationPermission(context)) return
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_TESLA,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_tesla)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            manager.notify(notificationId, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "알림 권한이 없어 테슬라 알림을 표시하지 못했습니다.")
        }
    }
}
