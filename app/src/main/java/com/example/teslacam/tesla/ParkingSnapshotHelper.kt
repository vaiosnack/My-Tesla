package com.example.teslacam.tesla

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.location.Location
import android.util.Log
import com.example.teslacam.util.PermissionHelper
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 주행 서비스가 마지막으로 받은 GPS 위치(속도 포함)를 프로세스 메모리에 보관한다.
 * 블루투스 해제 순간의 신선한 정차 위치 후보로만 쓰고, 오래됐거나 주행 중 좌표는
 * [ParkingLocationSelector]가 걸러 저장하지 않는다.
 */
object LastLocationCache {
    @Volatile
    private var latest: PhoneLocationFix? = null

    fun record(
        lat: Double,
        lon: Double,
        accuracyMeters: Float?,
        speedMps: Double? = null,
        timeMillis: Long = System.currentTimeMillis()
    ) {
        val fix = PhoneLocationFix(lat, lon, accuracyMeters, timeMillis, speedMps)
        if (fix.isValid()) latest = fix
    }

    fun latest(): PhoneLocationFix? = latest?.takeIf { it.isValid() }

    fun clear() {
        latest = null
    }
}

/**
 * 주차 스냅샷 보강(순수 Kotlin, JVM 단위 테스트 대상).
 * 테슬라 조회 결과가 성공하면 차량 정보를 병합하고, 주차 상태의 차량 좌표가 있으면
 * [ParkingLocationSelector] 규칙 3에 따라 위치를 차량 좌표로 덮어쓴다.
 */
object ParkingSnapshotMerger {
    fun applyVehicleResult(
        existing: ParkingSnapshot?,
        data: TeslaVehicleData?,
        failureStatus: String,
        attemptAtMillis: Long
    ): ParkingSnapshot? {
        if (data != null) {
            val base = existing ?: ParkingSnapshot(savedAtMillis = attemptAtMillis)
            return base.withVehicleData(data, attemptAtMillis)
        }
        val base = existing ?: return null
        return base.withVehicleMergeStatus(failureStatus, attemptAtMillis)
    }
}

/**
 * 차량 블루투스 연결이 해제(주차)될 때 주차 위치를 저장한다.
 *
 * 예전 문제: 해제 순간 주행 중 받았던 오래된 캐시(도로 위 좌표)가 그대로 주차 위치로 저장됐다.
 * 이제는 해제 즉시 **폰에서 새 현재 위치(fresh single fix)** 를 짧은 타임아웃으로 요청하고,
 * [ParkingLocationSelector]로 **신선(≤60초) + 정차(speed < 2.0 m/s)** 인 좌표만 저장한다.
 * 이동 중(≥4.0 m/s)이거나 오래된(>120초) 캐시는 거부하고 기존 유효 주차 위치를 보존하거나
 * 「정확한 주차 위치 미확인」으로 표시한다.
 */
object ParkingSnapshotHelper {

    private const val TAG = "ParkingSnapshotHelper"
    private val executor = Executors.newSingleThreadExecutor()

    /** BT 해제 직후 이미 저장한 스냅샷을 서비스 onDestroy가 다시 덮어쓰지 않게 하는 창(ms). */
    const val DISCONNECT_DEDUP_WINDOW_MS = 15_000L

    /** getCurrentLocation 새 위치 요청 타임아웃(초). */
    private const val CURRENT_LOCATION_TIMEOUT_SECONDS = 3L

    /** 마지막 위치 보조 조회 타임아웃(초). */
    private const val LAST_LOCATION_TIMEOUT_SECONDS = 1L

    /**
     * BT 해제 시 즉시 호출한다(백그라운드 실행기에서 새 현재 위치를 짧게 요청).
     * 저장이 끝나면 [pendingResult]를 finish한다.
     */
    fun saveOnBtDisconnect(
        context: Context,
        pendingResult: BroadcastReceiver.PendingResult? = null,
        vehicleCheckPending: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                val freshFix = requestFreshLocation(appContext)
                val candidate = freshFix ?: LastLocationCache.latest()
                captureAndSave(
                    appContext = appContext,
                    phoneFix = candidate,
                    nowMillis = nowMillis,
                    vehicleCheckPending = vehicleCheckPending
                )
            } catch (e: Exception) {
                Log.w(TAG, "BT 해제 주차 스냅샷 저장 실패: ${e.javaClass.simpleName}")
            } finally {
                pendingResult?.finish()
            }
        }
    }

    /**
     * 주행 서비스가 종료될 때 호출한다. BT 해제로 곧바로 저장한 직후라면 중복 저장하지 않는다.
     * 서비스가 마지막으로 받은 위치도 같은 선별 규칙(신선·정차)을 통과할 때만 저장한다.
     */
    fun saveOnServiceDestroy(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        try {
            val store = TeslaFileStore(appContext)
            val existing = store.loadParkingSnapshot()
            val disconnectedAt = existing?.btDisconnectedAtMillis
            if (disconnectedAt != null && nowMillis - disconnectedAt in 0..DISCONNECT_DEDUP_WINDOW_MS) {
                return
            }
            captureAndSave(
                appContext = appContext,
                phoneFix = LastLocationCache.latest(),
                nowMillis = nowMillis,
                vehicleCheckPending = false
            )
        } catch (e: Exception) {
            Log.w(TAG, "서비스 종료 주차 스냅샷 저장 실패: ${e.javaClass.simpleName}")
        }
    }

    private fun captureAndSave(
        appContext: Context,
        phoneFix: PhoneLocationFix?,
        nowMillis: Long,
        vehicleCheckPending: Boolean
    ): ParkingSnapshot {
        val store = TeslaFileStore(appContext)
        val existing = store.loadParkingSnapshot()
        val existingLoc = existing?.takeIf { it.hasLocation() && it.latitude != null && it.longitude != null }
            ?.let { it.latitude!! to it.longitude!! }
        val decision = ParkingLocationSelector.decide(
            existingLocation = existingLoc,
            phoneFix = phoneFix,
            teslaData = null,
            nowMillis = nowMillis
        )
        val note = ParkingSnapshot.sanitizeNote(existing?.note)
        val mergeStatus = if (vehicleCheckPending) {
            ParkingSnapshot.VEHICLE_MERGE_PENDING
        } else {
            ParkingSnapshot.VEHICLE_MERGE_SKIPPED
        }
        val snapshot = when (decision.reason) {
            ParkingLocationSelector.Reason.ACCEPTED_PHONE_FRESH_STOPPED -> ParkingSnapshot(
                savedAtMillis = nowMillis,
                latitude = decision.latitude,
                longitude = decision.longitude,
                accuracyMeters = decision.accuracyMeters,
                note = note,
                btDisconnectedAtMillis = nowMillis,
                locationSource = decision.source,
                vehicleMergeStatus = mergeStatus
            )
            ParkingLocationSelector.Reason.KEPT_PREVIOUS -> existing!!.copy(
                note = note,
                btDisconnectedAtMillis = nowMillis,
                vehicleMergeStatus = mergeStatus,
                vehicleMergeAttemptAtMillis = null
            )
            else -> ParkingSnapshot(
                savedAtMillis = nowMillis,
                note = note,
                btDisconnectedAtMillis = nowMillis,
                locationSource = ParkingSnapshot.LOCATION_SOURCE_UNCONFIRMED,
                vehicleMergeStatus = mergeStatus
            )
        }
        store.saveParkingSnapshot(snapshot)
        return snapshot
    }

    /** 폰에서 새 현재 위치를 한 번 요청한다(짧은 타임아웃). 실패하면 마지막 위치를 1초만 확인한다. */
    @SuppressLint("MissingPermission")
    private fun requestFreshLocation(context: Context): PhoneLocationFix? {
        if (!PermissionHelper.hasFineLocation(context) && !PermissionHelper.hasCoarseLocation(context)) {
            return null
        }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val token = CancellationTokenSource()
        try {
            val current = try {
                Tasks.await(
                    client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, token.token),
                    CURRENT_LOCATION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
            } catch (e: Exception) {
                if (e is InterruptedException) Thread.currentThread().interrupt()
                null
            }
            if (current != null) return current.toPhoneFix()
            val last = try {
                Tasks.await(client.lastLocation, LAST_LOCATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: Exception) {
                if (e is InterruptedException) Thread.currentThread().interrupt()
                null
            }
            return last?.toPhoneFix()
        } finally {
            token.cancel()
        }
    }

    private fun Location.toPhoneFix(): PhoneLocationFix? {
        val fixTime = if (time > 0L) time else System.currentTimeMillis()
        val speed = if (hasSpeed()) speed.toDouble() else null
        val fix = PhoneLocationFix(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = if (hasAccuracy()) accuracy else null,
            timeMillis = fixTime,
            speedMps = speed
        )
        return fix.takeIf { it.isValid() }
    }
}
