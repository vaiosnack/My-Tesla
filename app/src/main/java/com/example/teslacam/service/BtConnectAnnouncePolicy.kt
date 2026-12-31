package com.example.teslacam.service

/**
 * v1.2.5: 차량 블루투스 연결 알림 + 음성 안내 정책(순수 Kotlin, JVM 단위 테스트 대상).
 *
 * - [BluetoothEventDeduplicator.shouldHandleConnect]를 통과한 **매 실제 차량 BT 연결마다**
 *   (연결 → 해제 → 재연결 포함) 푸시 알림과 음성 안내를 한 번씩 낸다.
 * - 한 연결에서 두 번 말하지 않는다: 서비스가 인계받으면([Speaker.SERVICE]) 서비스의 TtsHelper만,
 *   서비스를 시작/전달할 수 없으면([Speaker.RECEIVER]) Receiver의 짧은 fallback TTS만 발화한다.
 * - A2DP 연결 직후 오디오 라우팅이 차량 오디오로 붙을 시간을 주려고 [ANNOUNCE_DELAY_MS]만큼 늦춰 발화한다.
 * - BT_CONNECT 자동 브리핑이 같은 순간에 준비되면 연결 안내를 먼저 큐에 넣고 브리핑은
 *   `QUEUE_ADD`로 이어 말해, 브리핑의 `QUEUE_FLUSH`가 연결 안내를 자르지 않게 한다.
 */
object BtConnectAnnouncePolicy {

    /** A2DP 연결 직후 차량 오디오 라우팅을 기다리는 지연(ms). */
    const val ANNOUNCE_DELAY_MS = 1_200L

    /**
     * Receiver fallback TTS의 최대 대기(초기화 + 지연 + 발화 + 종료).
     * `goAsync()` 브로드캐스트 ANR 한도(약 10초)보다 짧게 잡아 어떤 경우에도 `finish()`한다.
     */
    const val RECEIVER_TIMEOUT_MS = 8_000L

    /** Receiver fallback TTS 완료 여부를 확인하는 폴링 간격(ms). */
    const val POLL_INTERVAL_MS = 200L

    /**
     * 연결 안내 요청 뒤 이 시간 안에 준비된 브리핑은 연결 안내 뒤에 이어 말한다(QUEUE_ADD).
     * 연결 안내 한 문장(약 2초) + 지연(1.2초) 뒤에도 여유 있게 남는 창.
     */
    const val ANNOUNCEMENT_WINDOW_MS = 12_000L

    /** 음성 안내를 실제로 말하는 주체. */
    enum class Speaker { SERVICE, RECEIVER }

    /**
     * @param serviceWillHandle 서비스가 실행 중이거나 `fromBtConnect=true`로 시작 요청이 전달돼
     *                          서비스 TtsHelper가 안내를 맡을 수 있으면 true.
     */
    fun speaker(serviceWillHandle: Boolean): Speaker =
        if (serviceWillHandle) Speaker.SERVICE else Speaker.RECEIVER

    /** 연결 안내가 아직 대기·재생 중일 수 있으면 브리핑은 큐에 붙여(QUEUE_ADD) 말한다. */
    fun briefingShouldQueueAfterAnnouncement(announcementInWindow: Boolean): Boolean =
        announcementInWindow

    /** Receiver fallback TTS가 타임아웃 전인지. */
    fun hasTimeLeft(elapsedMs: Long): Boolean = elapsedMs < RECEIVER_TIMEOUT_MS

    /** 연결 지연이 지나 이제 발화를 요청할 차례인지. */
    fun shouldSpeakNow(elapsedMs: Long): Boolean = elapsedMs >= ANNOUNCE_DELAY_MS

    /**
     * 이번 연결에서 연결 안내를 요청한 시각([announcementRequestedAtMs], 없으면 0)이
     * 아직 브리핑을 이어 말해야 하는 창 안인지.
     */
    fun isAnnouncementWindow(announcementRequestedAtMs: Long, nowMs: Long): Boolean =
        announcementRequestedAtMs > 0L &&
            nowMs - announcementRequestedAtMs in 0 until ANNOUNCEMENT_WINDOW_MS
}
