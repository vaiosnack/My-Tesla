package com.example.teslacam.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.data.BoardingAlertPolicy
import com.example.teslacam.util.BluetoothConnectionChecker
import com.example.teslacam.util.PermissionHelper

/**
 * 재부팅 직후 「탑승 시 알림 자동 ON」이 켜져 있고 차량 블루투스가 이미 연결되어 있으면
 * (수동 중지 상태가 아닐 때) 알림을 ON으로 복원한다.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = AppPreferences(context)
        if (!prefs.autoAlertsOnBoard || prefs.autoStartManualStop) return
        if (!PermissionHelper.canAutoStart(context)) return
        if (!BluetoothConnectionChecker.isTargetDeviceConnected(context, prefs)) return

        // v1.2.2: 서비스 시작이 실제로 성공했을 때만 알림 스위치를 ON으로 저장한다.
        // v1.2.4: 재부팅 후에도 연결된 차량 BT를 확인했으므로 fromBtConnect=true로 시작한다.
        val started = AutoStartSupport.startServiceSafely(
            context,
            source = "BootReceiver",
            fromBtConnect = true
        )
        prefs.alertsEnabled = BoardingAlertPolicy.alertsEnabledAfterAutoStart(started)
        if (started) {
            Log.i(TAG, "재부팅 후 연결된 차량 블루투스 감지: 알림 ON · 서비스 시작")
        } else {
            Log.w(TAG, "재부팅 후 서비스 시작 실패 — 알림 OFF 유지")
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
