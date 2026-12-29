package com.example.teslacam.tesla

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * 로컬 파일 저장소.
 *
 * - `filesDir/last_parking_snapshot.json` — v1.3.0 ⑤ 마지막 주차 위치·차량 상태 스냅샷
 * - `filesDir/tesla_last_vehicle_data.json` — 절전 중 마지막 캐시 안내용 최근 `vehicle_data`
 *
 * 두 파일 모두 tmp 파일에 기록·fsync 후 rename 하는 원자적 저장을 사용한다.
 *
 * [업데이트 시 데이터 보존] 파일 이름(`last_parking_snapshot.json`·`tesla_last_vehicle_data.json`)과
 * 저장 위치(`filesDir`)는 버전 간 호환을 위해 바꾸지 않는다. versionCode/versionName에 따라 파일을
 * 지우는 로직이 없다. 서명이 같은 키로 덮어쓰기 업데이트하면 기존 스냅샷·캐시가 그대로 유지된다.
 */
class TeslaFileStore(context: Context) {

    private val dir = context.applicationContext.filesDir
    private val snapshotFile = File(dir, PARKING_SNAPSHOT_FILE)
    private val cacheFile = File(dir, VEHICLE_DATA_CACHE_FILE)

    @Synchronized
    fun saveParkingSnapshot(snapshot: ParkingSnapshot) {
        writeAtomically(snapshotFile, snapshot.toJson())
    }

    @Synchronized
    fun loadParkingSnapshot(): ParkingSnapshot? = try {
        if (!snapshotFile.exists()) null
        else ParkingSnapshot.fromJson(snapshotFile.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        Log.w(TAG, "주차 스냅샷 읽기 실패", e)
        null
    }

    @Synchronized
    fun saveCachedVehicleData(data: TeslaVehicleData) {
        writeAtomically(cacheFile, TeslaDataParser.serializeVehicleData(data))
    }

    @Synchronized
    fun loadCachedVehicleData(): TeslaVehicleData? = try {
        if (!cacheFile.exists()) null
        else TeslaDataParser.parseCachedVehicleData(cacheFile.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        Log.w(TAG, "차량 데이터 캐시 읽기 실패", e)
        null
    }

    @Synchronized
    fun clearCachedVehicleData() {
        runCatching { if (cacheFile.exists()) cacheFile.delete() }
    }

    private fun writeAtomically(file: File, content: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    Log.w(TAG, "파일 교체 실패: ${file.name}")
                    runCatching { tmp.delete() }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "파일 저장 실패: ${file.name}", e)
            runCatching { tmp.delete() }
        }
    }

    companion object {
        private const val TAG = "TeslaFileStore"
        const val PARKING_SNAPSHOT_FILE = "last_parking_snapshot.json"
        const val VEHICLE_DATA_CACHE_FILE = "tesla_last_vehicle_data.json"
    }
}
