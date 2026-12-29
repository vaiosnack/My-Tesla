package com.example.teslacam.util

/**
 * v1.3.3 — 같은 차량 블루투스 연결/해제에 대해 ACL·A2DP·HEADSET 브로드캐스트가
 * 짧은 시간 안에 여러 번 도착하는 것을 하나의 사건으로 묶는 중복 방어기 (순수 Kotlin).
 *
 * - 연결: 같은 기기의 연결 이벤트가 [connectWindowMs] 안에 다시 오면 중복으로 보고 무시한다.
 *   (ACL_CONNECTED 직후 A2DP·HEADSET STATE_CONNECTED가 잇달아 와도 시작 처리는 한 번)
 * - 해제: 같은 기기의 해제 이벤트가 [disconnectWindowMs] 안에 다시 오면 중복으로 보고 무시한다.
 *   (ACL_DISCONNECTED 뒤 A2DP·HEADSET STATE_DISCONNECTED가 와도 중지·주차 스냅샷·90초 확인 예약은 한 번)
 * - 해제를 처리하면 연결 중복 창을 지우고, 연결을 처리하면 해제 중복 창을 지워
 *   "연결 → 해제 → 곧바로 재연결" 같은 정상 전환이 중복으로 잘못 버려지지 않게 한다.
 *
 * 시각은 호출자가 넣어 주므로(프로덕션: `SystemClock.elapsedRealtime()`) JVM 단위 테스트에서
 * 가짜 시각으로 검증할 수 있다. 브로드캐스트 수신기는 이벤트마다 새 인스턴스가 만들어지므로
 * v1.2.2부터는 [Snapshot]으로 상태를 SharedPreferences에 저장해 프로세스가 재시작돼도
 * 직전 중복 창(ACL/A2DP/HEADSET 연속 이벤트)이 유지되게 한다.
 */
class BluetoothEventDeduplicator(
    private val connectWindowMs: Long = DEFAULT_CONNECT_WINDOW_MS,
    private val disconnectWindowMs: Long = DEFAULT_DISCONNECT_WINDOW_MS
) {
    /** 프로세스 재시작에도 유지할 중복 방어 상태. */
    data class Snapshot(
        val lastConnectKey: String? = null,
        val lastConnectAtMs: Long = NONE,
        val lastDisconnectKey: String? = null,
        val lastDisconnectAtMs: Long = NONE
    )

    private var lastConnectKey: String? = null
    private var lastConnectAtMs: Long = NONE
    private var lastDisconnectKey: String? = null
    private var lastDisconnectAtMs: Long = NONE

    /**
     * 이 연결 이벤트를 처리해야 하면 true, 같은 기기의 직전 연결 처리 직후([connectWindowMs] 이내)의
     * 중복이면 false. true를 돌려준 뒤에는 호출자가 실제 시작 처리를 수행한다.
     */
    @Synchronized
    fun shouldHandleConnect(deviceKey: String, nowMs: Long): Boolean {
        if (isDuplicate(deviceKey, nowMs, lastConnectKey, lastConnectAtMs, connectWindowMs)) {
            return false
        }
        lastConnectKey = deviceKey
        lastConnectAtMs = nowMs
        // 새 연결을 받아들였으므로 직전 해제 중복 창은 더 이상 유효하지 않다.
        lastDisconnectKey = null
        lastDisconnectAtMs = NONE
        return true
    }

    /**
     * 이 해제 이벤트를 처리해야 하면 true, 같은 기기의 직전 해제 처리 직후([disconnectWindowMs] 이내)의
     * 중복이면 false.
     */
    @Synchronized
    fun shouldHandleDisconnect(deviceKey: String, nowMs: Long): Boolean {
        if (isDuplicate(deviceKey, nowMs, lastDisconnectKey, lastDisconnectAtMs, disconnectWindowMs)) {
            return false
        }
        lastDisconnectKey = deviceKey
        lastDisconnectAtMs = nowMs
        // 해제를 받아들였으므로 직전 연결 중복 창은 더 이상 유효하지 않다(곧바로 재연결돼도 새 연결로 처리).
        lastConnectKey = null
        lastConnectAtMs = NONE
        return true
    }

    /** 모든 기록을 지운다(테스트·디버그용). */
    @Synchronized
    fun reset() {
        lastConnectKey = null
        lastConnectAtMs = NONE
        lastDisconnectKey = null
        lastDisconnectAtMs = NONE
    }

    /** 현재 상태를 저장할 수 있는 스냅샷으로 돌려준다. */
    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        lastConnectKey = lastConnectKey,
        lastConnectAtMs = lastConnectAtMs,
        lastDisconnectKey = lastDisconnectKey,
        lastDisconnectAtMs = lastDisconnectAtMs
    )

    /** 저장해 둔 스냅샷으로 상태를 복원한다. */
    @Synchronized
    fun restore(snapshot: Snapshot) {
        lastConnectKey = snapshot.lastConnectKey
        lastConnectAtMs = snapshot.lastConnectAtMs
        lastDisconnectKey = snapshot.lastDisconnectKey
        lastDisconnectAtMs = snapshot.lastDisconnectAtMs
    }

    private fun isDuplicate(
        key: String,
        nowMs: Long,
        lastKey: String?,
        lastAtMs: Long,
        windowMs: Long
    ): Boolean {
        if (lastKey != key || lastAtMs == NONE) return false
        val elapsed = nowMs - lastAtMs
        // 시계가 뒤로 간 경우(elapsed < 0)에는 중복으로 단정하지 않고 다시 처리한다.
        return elapsed in 0 until windowMs
    }

    companion object {
        /** 같은 연결의 ACL·A2DP·HEADSET 이벤트를 하나로 묶는 창. */
        const val DEFAULT_CONNECT_WINDOW_MS = 5_000L

        /** 같은 해제의 ACL·A2DP·HEADSET 이벤트를 하나로 묶는 창. */
        const val DEFAULT_DISCONNECT_WINDOW_MS = 10_000L

        private const val NONE_VALUE = Long.MIN_VALUE

        /** 아직 기록이 없음을 뜻하는 시각 값. Snapshot 기본값과 SharedPreferences 저장에도 쓴다. */
        const val NONE = NONE_VALUE
    }
}
