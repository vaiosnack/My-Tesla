package com.example.teslacam.tesla

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.service.MyTeslaService
import com.example.teslacam.service.TripHistoryStore
import java.util.concurrent.Executors

/**
 * v1.3.0 ⑤ / ③ — 차량 블루투스 연결이 해제(주차)된 뒤 90초 시점에 차량 상태를 확인한다.
 *
 * 1. 테슬라 연동 중이고 ⑤가 켜져 있으면 주차 스냅샷에 배터리%·잠금·충전 상태·타이어 공기압(PSI)·
 *    실내/실외 온도·충전구 상태를 채운다.
 * 2. 테슬라 연동 중이고 ③이 켜져 있으면 배터리 < 임계치 AND 충전 중(Charging/Complete) 아님 →
 *    「테슬라 충전 알림」 채널로 `배터리 XX% · 충전기가 연결되지 않았습니다` 알림을 보낸다.
 *
 * v1.4.1 원칙:
 * - 폰 GPS 좌표·시각은 BT 해제 시점에 [ParkingSnapshotHelper]가 이미 저장한다.
 * - 이 수신기는 **성공 시에만** 차량 정보를 병합 보강한다. 실패·절전·오프라인이어도
 *   기존 폰 GPS 위치와 시각은 절대 덮어쓰거나 지우지 않고, 보강 상태만 `failed`로 남긴다.
 *
 * 차량이 절전 상태이면 깨우지 않고(wake 비용 방지) 조회를 생략한다.
 * 90초 안에 다시 차량에 타면 [cancelCheck]로 예약을 취소하고, 서비스가 실행 중이면 건너뛴다.
 */
class TeslaParkingCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PARKING_CHECK) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        executor.execute {
            try {
                runCheck(appContext)
            } catch (e: Exception) {
                Log.w(TAG, "주차 후 차량 상태 확인 실패: ${e.javaClass.simpleName}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun runCheck(context: Context) {
        if (MyTeslaService.isRunning()) return
        val prefs = AppPreferences(context)
        val fileStore = TeslaFileStore(context)
        val existingSnapshot = fileStore.loadParkingSnapshot()
        val attemptAt = System.currentTimeMillis()

        if (!prefs.teslaEnabled) {
            markMergeStatus(fileStore, existingSnapshot, ParkingSnapshot.VEHICLE_MERGE_SKIPPED, attemptAt)
            return
        }
        val wantSnapshot = prefs.parkingSnapshotEnabled
        val wantChargeAlert = prefs.chargeAlertEnabled
        if (!wantSnapshot && !wantChargeAlert) {
            markMergeStatus(fileStore, existingSnapshot, ParkingSnapshot.VEHICLE_MERGE_SKIPPED, attemptAt)
            return
        }

        val repository = TeslaRepository.getInstance(context)
        if (!repository.hasStoredCredentials()) {
            markMergeStatus(fileStore, existingSnapshot, ParkingSnapshot.VEHICLE_MERGE_SKIPPED, attemptAt)
            return
        }

        // 절전 차량은 깨우지 않는다(wake 비용 방지). 온라인일 때만 조회한다.
        val result = repository.fetchVehicleData(wakeIfAsleep = false)
        val data = (result as? TeslaFetchResult.Online)?.data
        if (data == null) {
            val state = (result as? TeslaFetchResult.Asleep)?.state
            Log.i(TAG, "주차 후 차량 상태 조회 생략: ${state ?: "조회 불가"}")
            // 실패해도 기존 폰 GPS 위치·시각은 그대로 두고 상태만 남긴다.
            markMergeStatus(fileStore, existingSnapshot, ParkingSnapshot.VEHICLE_MERGE_FAILED, attemptAt)
            return
        }

        // 성공 시에만 차량 정보를 병합 보강한다(위치·시각·메모 유지).
        if (wantSnapshot || existingSnapshot != null) {
            val merged = ParkingSnapshotMerger.applyVehicleResult(
                existing = existingSnapshot,
                data = data,
                failureStatus = ParkingSnapshot.VEHICLE_MERGE_FAILED,
                attemptAtMillis = attemptAt
            )
            if (merged != null) {
                fileStore.saveParkingSnapshot(merged)
            }
        }

        // v1.4.0 ④ / v1.2.2: 방금 끝난 주행 기록의 종료 배터리%를 차량 상태로 보정한다.
        // Doze 등으로 확인이 늦어져 그사이 새 주행이 기록됐을 수 있으므로,
        // 하차 시각 이전(여유 60초 포함)에 끝난 기록만 대상으로 한다.
        try {
            val disconnectAt = existingSnapshot?.btDisconnectedAtMillis
            TripHistoryStore.getInstance(context).updateLatestBatteryEnd(
                batteryEndPercent = data.batteryPercent,
                nowMillis = attemptAt,
                notAfterMillis = disconnectAt?.let { it + TRIP_END_TOLERANCE_MS }
            )
        } catch (e: Exception) {
            Log.w(TAG, "주행 기록 배터리 보정 실패: ${e.javaClass.simpleName}")
        }

        if (wantChargeAlert) {
            val alert = TeslaAlertEvaluator.evaluateParkingChargeAlert(
                data = data,
                thresholdPercent = prefs.chargeAlertThresholdPercent
            )
            if (alert != null) {
                TeslaNotifier.notifyChargeAlert(context, alert)
            }
        }
    }

    private fun markMergeStatus(
        fileStore: TeslaFileStore,
        existing: ParkingSnapshot?,
        status: String,
        attemptAtMillis: Long
    ) {
        if (existing == null) return
        // 상태만 기록하고 위치·시각·메모는 절대 건드리지 않는다.
        fileStore.saveParkingSnapshot(existing.withVehicleMergeStatus(status, attemptAtMillis))
    }

    companion object {
        private const val TAG = "TeslaParkingCheck"
        private const val ACTION_PARKING_CHECK = "com.example.teslacam.action.TESLA_PARKING_CHECK"
        private const val REQUEST_CODE = 2004

        /** BT 연결 해제 후 차량 상태를 확인할 때까지의 지연(90초). */
        const val PARKING_CHECK_DELAY_MS = 90_000L

        /** 하차 직후 서비스 onDestroy가 주행 기록을 쓴 시각 차이를 허용하는 여유(60초). */
        private const val TRIP_END_TOLERANCE_MS = 60_000L

        private val executor = Executors.newSingleThreadExecutor()

        private fun pendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, TeslaParkingCheckReceiver::class.java).apply {
                action = ACTION_PARKING_CHECK
            }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun scheduleCheck(context: Context, delayMs: Long = PARKING_CHECK_DELAY_MS) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            try {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + delayMs,
                    pendingIntent(context)
                )
            } catch (e: Exception) {
                Log.w(TAG, "주차 확인 알람 예약 실패: ${e.javaClass.simpleName}")
            }
        }

        fun cancelCheck(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            try {
                alarmManager.cancel(pendingIntent(context))
            } catch (e: Exception) {
                Log.w(TAG, "주차 확인 알람 취소 실패: ${e.javaClass.simpleName}")
            }
        }
    }
}
