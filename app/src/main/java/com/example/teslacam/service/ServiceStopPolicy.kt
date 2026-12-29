package com.example.teslacam.service

/**
 * v1.2.2: 주행 서비스 종료 시 주차 위치 스냅샷을 저장할지 판단하는 순수 Kotlin 규칙.
 *
 * - 사용자가 알림의 「중지」(ACTION_STOP)를 누르거나 스위치를 직접 끈 경우(수동 중지)에는
 *   차 안에서 주행 중이던 좌표가 주차 위치로 잘못 저장되지 않도록 스냅샷 저장을 건너뛴다.
 * - 실제 차량 블루투스 해제·자연 종료일 때만 저장한다.
 */
object ServiceStopPolicy {
    fun shouldSaveParkingSnapshotOnDestroy(manualStopRequested: Boolean): Boolean = !manualStopRequested
}
