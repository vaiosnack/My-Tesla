package com.example.teslacam.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.teslacam.R
import com.example.teslacam.ui.MainActivity
import com.example.teslacam.util.PermissionHelper

/**
 * v1.3.3 — 차량 블루투스 연결 시 자동 시작이 막혔을 때 사용자에게 이유와 해결 방법을 알리는 알림.
 *
 * - Android 12+ 백그라운드 포그라운드 서비스 시작 제한(`ForegroundServiceStartNotAllowedException`)
 * - 위치 '항상 허용' 등 자동 시작에 필요한 권한 부족
 *
 * 크래시 없이 조용히 넘어가면 사용자는 "왜 자동으로 안 켜지지?"만 알 수 없으므로,
 * 원인별로 한 번씩(같은 사유는 60초에 1회로 제한) 알림을 띄운다.
 * 알림 권한(POST_NOTIFICATIONS)이 없으면 표시하지 못하므로 로그만 남긴다.
 */
object AutoStartNotifier {

    private const val TAG = "AutoStartNotifier"
    const val CHANNEL_ID = "auto_start_status_channel"
    private const val NOTIFICATION_ID = 2010
    private const val REQUEST_OPEN_APP = 2011
    private const val MIN_REPEAT_INTERVAL_MS = 60_000L

    /** v1.2.5: 차량 블루투스 연결 알림 전용 채널(헤드업 배너·기본 알림음/진동). */
    const val BT_CONNECTED_CHANNEL_ID = "bt_connected_channel"

    /** v1.2.5: 차량 블루투스 연결 알림 ID — 권한 부족 알림(2010)과 서로 덮어쓰지 않는다. */
    const val BT_CONNECTED_NOTIFICATION_ID = 2012
    private const val REQUEST_OPEN_APP_BT_CONNECTED = 2013

    private const val REASON_FGS_RESTRICTED = "fgs_restricted"
    private const val REASON_START_FAILED = "start_failed"
    private const val REASON_MISSING_PERMISSION = "missing_permission"

    private var lastReason: String? = null
    private var lastNotifiedAtMs: Long = 0L

    /** Android 12+ 백그라운드 시작 제한 등으로 서비스 시작이 거부된 경우. */
    fun notifyStartFailed(context: Context, blockedByAndroidRestriction: Boolean) {
        val messageRes = if (blockedByAndroidRestriction) {
            R.string.auto_start_failed_restricted_message
        } else {
            R.string.auto_start_failed_message
        }
        show(
            context = context,
            reason = if (blockedByAndroidRestriction) REASON_FGS_RESTRICTED else REASON_START_FAILED,
            title = context.getString(R.string.auto_start_failed_title),
            message = context.getString(messageRes)
        )
    }

    /** 자동 시작에 필요한 권한(위치 '항상 허용' 등)이 없어 건너뛴 경우. */
    fun notifyMissingPermissions(context: Context) {
        show(
            context = context,
            reason = REASON_MISSING_PERMISSION,
            title = context.getString(R.string.auto_start_missing_permission_title),
            message = context.getString(R.string.auto_start_missing_permission_message)
        )
    }

    /**
     * v1.2.5: 차량 블루투스가 연결될 때마다(1회성이 아니라 연결 → 해제 → 재연결 마다) 알림을 띄운다.
     *
     * - 60초 같은 반복 제한을 두지 않는다. 같은 연결의 ACL/A2DP/HEADSET 연속 중복은 호출 전
     *   BluetoothEventDeduplicator가 거른다.
     * - 채널 IMPORTANCE_HIGH(헤드업 배너) + setOnlyAlertOnce(false)라 다시 연결하면 매번
     *   배너·기본 알림음/진동으로 다시 알려 준다.
     * - POST_NOTIFICATIONS 권한이 없으면 로그만 남기고 안전하게 넘어간다.
     *
     * @param deviceName 알림에 보여 줄 실제 연결 기기 이름(예: "내 Tesla").
     */
    fun notifyBtConnected(context: Context, deviceName: String) {
        if (!PermissionHelper.hasNotificationPermission(context)) {
            Log.w(TAG, "알림 권한이 없어 차량 블루투스 연결 알림을 표시하지 못했습니다")
            return
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureBtConnectedChannel(manager, context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_APP_BT_CONNECTED,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = context.getString(R.string.bt_connected_notification_title)
        val message = context.getString(R.string.bt_connected_notification_message_format, deviceName)
        val notification = NotificationCompat.Builder(context, BT_CONNECTED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tesla)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        try {
            manager.notify(BT_CONNECTED_NOTIFICATION_ID, notification)
            Log.i(TAG, "차량 블루투스 연결 알림 표시: $message")
        } catch (e: SecurityException) {
            Log.w(TAG, "알림 권한이 없어 차량 블루투스 연결 알림을 표시하지 못했습니다", e)
        } catch (e: Exception) {
            Log.w(TAG, "차량 블루투스 연결 알림 표시 실패", e)
        }
    }

    @Synchronized
    private fun show(context: Context, reason: String, title: String, message: String) {
        val now = SystemClock.elapsedRealtime()
        if (reason == lastReason && lastNotifiedAtMs > 0L &&
            now >= lastNotifiedAtMs && now - lastNotifiedAtMs < MIN_REPEAT_INTERVAL_MS
        ) {
            return
        }
        if (!PermissionHelper.hasNotificationPermission(context)) {
            Log.w(TAG, "알림 권한이 없어 자동 시작 안내를 표시하지 못했습니다($reason)")
            return
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(manager, context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tesla)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
            lastReason = reason
            lastNotifiedAtMs = now
        } catch (e: SecurityException) {
            Log.w(TAG, "알림 권한이 없어 자동 시작 안내를 표시하지 못했습니다($reason)", e)
        } catch (e: Exception) {
            Log.w(TAG, "자동 시작 안내 알림 표시 실패", e)
        }
    }

    private fun ensureChannel(manager: NotificationManager, context: Context) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.auto_start_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.auto_start_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    /** v1.2.5: 연결 알림 채널은 IMPORTANCE_HIGH로 만들어 헤드업 배너·기본 소리/진동이 나게 한다. */
    private fun ensureBtConnectedChannel(manager: NotificationManager, context: Context) {
        if (manager.getNotificationChannel(BT_CONNECTED_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            BT_CONNECTED_CHANNEL_ID,
            context.getString(R.string.bt_connected_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.bt_connected_channel_description)
            enableVibration(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }
}
