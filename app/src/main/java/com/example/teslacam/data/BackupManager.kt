package com.example.teslacam.data

import android.content.Context
import com.example.teslacam.service.TripHistoryStore

/** 백업 복원 적용 결과. */
data class BackupApplyResult(
    val success: Boolean,
    val message: String
)

/**
 * 설정·주행기록 JSON 백업/복원을 실제 저장소와 연결한다(Android 쪽 창구).
 *
 * - 내보내기: [BackupCodec.encode]가 허용 목록(일반 설정)만 골라 JSON 문자열을 만든다.
 *   테슬라 Client Secret·Refresh/Access Token은 애초에 들어가지 않는다.
 * - 가져오기: [BackupCodec.decode]로 전체를 먼저 검증한 뒤에만 적용한다.
 *   검증 실패 시 기존 설정·주행 기록은 전혀 건드리지 않는다.
 * - 파일 교체는 각 저장소의 `tmp → fsync → rename` 원자적 쓰기를 그대로 사용한다.
 */
class BackupManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = AppPreferences(appContext)
    private val tripStore = TripHistoryStore.getInstance(appContext)

    fun exportJson(nowMillis: Long = System.currentTimeMillis()): String = BackupCodec.encode(
        allPrefs = prefs.snapshotAllForBackup(),
        trips = tripStore.getRecords(),
        exportedAtMillis = nowMillis,
        appVersion = appVersionName()
    )

    fun decode(json: String?): BackupDecodeResult = BackupCodec.decode(json)

    fun applyDecoded(data: BackupData): BackupApplyResult {
        val tripsOk = tripStore.replaceAll(data.tripRecords)
        if (!tripsOk) {
            return BackupApplyResult(
                success = false,
                message = "복원 중 저장 오류가 발생했습니다. 기존 데이터를 유지하려면 다시 시도해 주세요."
            )
        }
        prefs.applyBackupSettings(data.settings)
        return BackupApplyResult(
            success = true,
            message = "복원 완료 · 설정 ${data.settings.totalCount}개 · 주행 기록 ${data.tripRecords.size}건"
        )
    }

    private fun appVersionName(): String = try {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        info.versionName ?: ""
    } catch (e: Exception) {
        ""
    }
}
