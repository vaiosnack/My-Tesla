package com.example.teslacam.service

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * v1.4.0 ④ — 주행 요약 기록 로컬 저장소.
 *
 * - 위치: `filesDir/trip_history.json` (버전 간 파일 이름 유지 — 업데이트 시 기존 기록 보존)
 * - 최신 기록이 앞(index 0), 최대 [TripHistoryCodec.MAX_RECORDS](100)건 롤링 보관
 * - `.tmp` 기록 → fsync → rename 원자적 저장
 */
class TripHistoryStore private constructor(context: Context) {

    private val dir = context.applicationContext.filesDir
    private val file = File(dir, TripHistoryCodec.FILE_NAME)
    private val lock = Any()

    @Volatile
    private var cached: List<TripRecord>? = null

    fun getRecords(): List<TripRecord> = synchronized(lock) {
        cached ?: readFromDisk().also { cached = it }
    }

    fun latestRecord(): TripRecord? = getRecords().firstOrNull()

    /** 새 주행 기록을 저장하고 갱신된 목록을 돌려준다. */
    fun add(record: TripRecord): List<TripRecord> = synchronized(lock) {
        val current = cached ?: readFromDisk()
        val updated = TripHistoryCodec.appendRolling(current, record)
        cached = updated
        writeAtomically(TripHistoryCodec.toJson(updated))
        updated
    }

    /**
     * 주차 후 차량 상태 확인에서 얻은 종료 배터리%로 가장 최근 기록의 소모%를 보정한다.
     * 최근 기록이 없거나 오래됐으면(기본 30분 초과) 아무 것도 하지 않는다.
     */
    fun updateLatestBatteryEnd(
        batteryEndPercent: Int?,
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMs: Long = 30L * 60L * 1000L
    ): TripRecord? = synchronized(lock) {
        if (batteryEndPercent == null) return null
        val current = cached ?: readFromDisk()
        val latest = current.firstOrNull() ?: return null
        if (nowMillis - latest.endedAtMillis > maxAgeMs) return null
        val updated = TripHistoryCodec.withLatestBatteryEnd(current, batteryEndPercent)
        cached = updated
        writeAtomically(TripHistoryCodec.toJson(updated))
        updated.firstOrNull()
    }

    fun clear() = synchronized(lock) {
        cached = emptyList()
        writeAtomically(TripHistoryCodec.toJson(emptyList()))
    }

    /**
     * v1.5.0 ⑧: 백업 복원 — 검증된 주행 기록 목록으로 원자적으로 교체한다(tmp → fsync → rename).
     * 쓰기에 성공한 경우에만 메모리 캐시를 바꾸고 true를 돌려준다(실패 시 기존 데이터 유지).
     */
    fun replaceAll(records: List<TripRecord>): Boolean = synchronized(lock) {
        val limited = records.take(TripHistoryCodec.MAX_RECORDS)
        val ok = writeAtomically(TripHistoryCodec.toJson(limited))
        if (ok) cached = limited
        ok
    }

    private fun readFromDisk(): List<TripRecord> = try {
        if (!file.isFile || file.length() == 0L) emptyList()
        else TripHistoryCodec.fromJson(file.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        Log.w(TAG, "주행 기록 파일 읽기 실패", e)
        emptyList()
    }

    private fun writeAtomically(content: String): Boolean {
        try {
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
                try {
                    out.fd.sync()
                } catch (e: Exception) {
                    Log.w(TAG, "fsync 실패(무시하고 계속)", e)
                }
            }
            if (!tmp.renameTo(file)) {
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    Log.w(TAG, "파일 교체 실패: ${file.name}")
                    runCatching { tmp.delete() }
                    return false
                }
            }
            return true
        } catch (e: Exception) {
            Log.w(TAG, "주행 기록 파일 저장 실패", e)
            return false
        }
    }

    companion object {
        private const val TAG = "TripHistoryStore"

        @Volatile
        private var instance: TripHistoryStore? = null

        fun getInstance(context: Context): TripHistoryStore =
            instance ?: synchronized(this) {
                instance ?: TripHistoryStore(context.applicationContext).also { instance = it }
            }
    }
}
