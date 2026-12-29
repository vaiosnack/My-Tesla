package com.example.teslacam.briefing

/**
 * 「운전 시작」 브리핑 트리거 감지기(순수 Kotlin — JVM 단위 테스트 대상).
 *
 * - 차량 블루투스가 연결된 상태에서 [arm]으로 무장한다.
 * - GPS 속도가 [speedThresholdKmh](기본 7 km/h, 5~10 범위) 이상으로 [holdMs](기본 2.5초, 2~3초 범위) 동안
 *   유지되면 한 번만 트리거한다. 속도가 기준 아래로 떨어지면 유지 시간을 처음부터 다시 잰다.
 * - 지하주차장처럼 GPS를 받지 못하거나 속도가 오르지 않으면 무장 시각부터 [fallbackMs](25초) 뒤
 *   폴백으로 한 번 트리거한다.
 */
class DriveStartDetector(
    private val speedThresholdKmh: Double = DEFAULT_SPEED_THRESHOLD_KMH,
    private val holdMs: Long = DEFAULT_HOLD_MS,
    private val fallbackMs: Long = DEFAULT_FALLBACK_MS
) {
    private var armed = false
    private var armedAtMs = 0L
    private var aboveSinceMs: Long? = null
    private var triggered = false

    val isArmed: Boolean get() = armed
    val hasTriggered: Boolean get() = triggered

    /** 차량 블루투스 연결(운전 시작 대기) 시 호출. 이전 상태는 초기화된다. */
    fun arm(nowMs: Long) {
        armed = true
        armedAtMs = nowMs
        aboveSinceMs = null
        triggered = false
    }

    fun disarm() {
        armed = false
        aboveSinceMs = null
        triggered = false
    }

    /**
     * GPS 위치 한 건(속도 km/h, null이면 속도를 알 수 없음)을 전달한다.
     * 이번 호출로 브리핑을 시작해야 하면 true.
     */
    fun onLocation(speedKmh: Double?, nowMs: Long): Boolean {
        if (!armed || triggered) return false
        if (speedKmh != null && speedKmh.isFinite() && speedKmh >= speedThresholdKmh) {
            val since = aboveSinceMs
            if (since == null) {
                aboveSinceMs = nowMs
            } else if (nowMs - since >= holdMs) {
                triggered = true
                return true
            }
        } else {
            aboveSinceMs = null
        }
        return onTick(nowMs)
    }

    /** 위치 갱신이 없을 때도 시간 경과(25초 폴백)를 확인한다. 브리핑을 시작해야 하면 true. */
    fun onTick(nowMs: Long): Boolean {
        if (!armed || triggered) return false
        if (nowMs - armedAtMs >= fallbackMs) {
            triggered = true
            return true
        }
        return false
    }

    companion object {
        const val DEFAULT_SPEED_THRESHOLD_KMH = 7.0
        const val MIN_SPEED_THRESHOLD_KMH = 5.0
        const val MAX_SPEED_THRESHOLD_KMH = 10.0
        const val DEFAULT_HOLD_MS = 2_500L
        const val MIN_HOLD_MS = 2_000L
        const val MAX_HOLD_MS = 3_000L
        const val DEFAULT_FALLBACK_MS = 25_000L
    }
}
