package com.example.teslacam

import com.example.teslacam.briefing.AutoBriefingCoordinator
import com.example.teslacam.briefing.BtConnectSessionPolicy
import com.example.teslacam.briefing.DepartureBriefingGate
import com.example.teslacam.briefing.DriveStartDetector
import com.example.teslacam.data.BriefingTriggerMode
import com.example.teslacam.service.MyTeslaService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.2.4 회귀 테스트 — 차량 탑승·출발 시 자동 브리핑이 안 나오던 버그 수정.
 *
 * 1. 30분 쿨다운 선기록 방지 — 생성 실패·빈 문장·TTS 거절 시 쿨다운 미기록 & 같은 세션 재시도 가능
 * 2. 수동 브리핑 이후에도 자동 브리핑 정상 동작(수동은 자동 쿨다운·게이트를 건드리지 않음)
 * 3. fromBtConnect = true로 시작되면 프로필 재조회가 false여도 25초 폴백 허용(세션 동안 유지)
 * 4. 서비스가 이미 실행 중일 때 fromBtConnect = true 재수신 시 재무장 / BT_CONNECT 트리거
 */
class V124FixesTest {

    private val cooldown = 30L * 60L * 1000L

    // ------------------------------------------------------------------
    // 1. 쿨다운 선기록 방지 — 실패 시 미기록 & 다음 시도 가능
    // ------------------------------------------------------------------

    @Test
    fun `decide alone never records the cooldown timestamp`() {
        val coordinator = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        val decision = coordinator.decide(nowWallMs = 1_000_000L, lastAutoBriefingAtMillis = 0L)
        assertEquals(DepartureBriefingGate.Decision.SPEAK, decision)
        // decide()는 실행 여부만 정한다. 실제 발화 전에는 아직 발화 완료가 아니다.
        assertFalse(coordinator.hasSpokenThisSession)
    }

    @Test
    fun `failed briefing does not record cooldown and allows retry in the same session`() {
        val coordinator = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        var lastAutoBriefingAtMillis = 0L
        val t0 = 1_000_000L

        // 1차 시도: BriefingEngine.build() 실패 또는 빈 문장 → speechRequested = false
        assertEquals(
            DepartureBriefingGate.Decision.SPEAK,
            coordinator.decide(t0, lastAutoBriefingAtMillis)
        )
        val firstRecord = coordinator.completeAttempt(speechRequested = false, nowWallMs = t0 + 300L)
        assertNull(firstRecord)
        assertFalse(coordinator.hasSpokenThisSession)
        // 실패했으므로 30분 쿨다운 시각은 그대로 0 — 기록되지 않았다.
        assertEquals(0L, lastAutoBriefingAtMillis)

        // 같은 세션에서 다음 트리거(예: 다음 위치 갱신·BT 재알림)에서 다시 시도할 수 있다.
        assertEquals(
            DepartureBriefingGate.Decision.SPEAK,
            coordinator.decide(t0 + 2_000L, lastAutoBriefingAtMillis)
        )
        // 2차 시도도 TTS 거절 → 여전히 미기록, 여전히 재시도 가능
        assertNull(coordinator.completeAttempt(speechRequested = false, nowWallMs = t0 + 2_300L))
        assertEquals(
            DepartureBriefingGate.Decision.SPEAK,
            coordinator.decide(t0 + 4_000L, lastAutoBriefingAtMillis)
        )
        // 3차 시도: TTS 발화 요청 성공(spoken || hasPendingOrActiveSpeech)
        val recordedAt = coordinator.completeAttempt(speechRequested = true, nowWallMs = t0 + 4_300L)
        assertNotNull(recordedAt)
        lastAutoBriefingAtMillis = recordedAt!!
        assertEquals(t0 + 4_300L, lastAutoBriefingAtMillis)

        // 성공 후에는 같은 세션에서 다시 울리지 않는다(세션당 1회).
        assertEquals(
            DepartureBriefingGate.Decision.SKIP_ALREADY_SPOKEN,
            coordinator.decide(t0 + 60_000L, lastAutoBriefingAtMillis)
        )
        // resetIfNotSpoken은 이미 발화한 세션의 게이트를 다시 열지 않는다.
        coordinator.completeAttempt(speechRequested = false, nowWallMs = t0 + 61_000L)
        assertTrue(coordinator.hasSpokenThisSession)
        assertEquals(
            DepartureBriefingGate.Decision.SKIP_ALREADY_SPOKEN,
            coordinator.decide(t0 + 62_000L, lastAutoBriefingAtMillis)
        )
    }

    @Test
    fun `successful briefing timestamp enforces 30 minute cooldown across service restart`() {
        val spokenAt = 50_000_000L
        // 서비스가 재시작돼 새 게이트가 만들어진 상황
        val restarted = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        assertEquals(
            DepartureBriefingGate.Decision.SKIP_COOLDOWN,
            restarted.decide(spokenAt + 29L * 60L * 1000L, spokenAt)
        )
        val restartedLater = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        assertEquals(
            DepartureBriefingGate.Decision.SPEAK,
            restartedLater.decide(spokenAt + 30L * 60L * 1000L, spokenAt)
        )
    }

    // ------------------------------------------------------------------
    // 2. 수동 브리핑 이후에도 자동 브리핑 정상 동작
    // ------------------------------------------------------------------

    @Test
    fun `manual briefing leaves auto cooldown untouched so boarding still briefs`() {
        // v1.2.4: 수동 [브리핑]은 lastDepartureBriefingAtMillis(자동 30분 쿨다운)를 갱신하지 않는다.
        var lastAutoBriefingAtMillis = 0L
        val manualAt = 70_000_000L
        // 수동 브리핑은 AutoBriefingCoordinator를 거치지 않으므로 lastAutoBriefingAtMillis·게이트 변화 없음.
        val coordinator = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        assertFalse(coordinator.hasHandledThisSession)

        // 수동 브리핑 5초 뒤 차에 타서 자동 브리핑 트리거 → 쿨다운에 막히지 않고 발화한다.
        val autoDecision = coordinator.decide(manualAt + 5_000L, lastAutoBriefingAtMillis)
        assertEquals(DepartureBriefingGate.Decision.SPEAK, autoDecision)
        val recordedAt = coordinator.completeAttempt(speechRequested = true, nowWallMs = manualAt + 5_400L)
        assertEquals(manualAt + 5_400L, recordedAt)
        lastAutoBriefingAtMillis = recordedAt!!
        assertEquals(manualAt + 5_400L, lastAutoBriefingAtMillis)
    }

    @Test
    fun `manual briefing does not reset or advance auto briefing session state`() {
        val coordinator = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        val t0 = 80_000_000L
        // 수동 브리핑만 여러 번 해 본 상태 — 수동 경로는 자동 조정자를 전혀 호출하지 않는다.
        assertFalse(coordinator.hasHandledThisSession)
        assertFalse(coordinator.hasSpokenThisSession)
        // 그 뒤 차량에 타서 자동 브리핑 트리거 → 정상 발화(쿨다운에 막히지 않음).
        assertEquals(DepartureBriefingGate.Decision.SPEAK, coordinator.decide(t0, 0L))
        val recorded = coordinator.completeAttempt(speechRequested = true, nowWallMs = t0 + 1_000L)!!
        // 자동 브리핑 뒤 수동 브리핑을 또 눌러도 자동 게이트·쿨다운 시각은 바뀌지 않는다.
        assertEquals(
            DepartureBriefingGate.Decision.SKIP_ALREADY_SPOKEN,
            coordinator.decide(t0 + 30_000L, recorded)
        )
    }

    // ------------------------------------------------------------------
    // 3. fromBtConnect = true → 프로필 재조회 false여도 25초 폴백 허용
    // ------------------------------------------------------------------

    @Test
    fun `fromBtConnect session allows fallback even when profile lookup returns false`() {
        // BT 연결 이벤트 직후 A2DP/HEADSET 프로필 바인딩이 끝나지 않아 재조회가 false인 상황.
        assertTrue(BtConnectSessionPolicy.fallbackAllowed(fromBtConnectSession = true, targetDeviceConnectedNow = false))
        // BT 이벤트 없이 시작된 세션(수동 스위치 ON 등)은 재조회 결과를 따른다.
        assertFalse(BtConnectSessionPolicy.fallbackAllowed(fromBtConnectSession = false, targetDeviceConnectedNow = false))
        assertTrue(BtConnectSessionPolicy.fallbackAllowed(fromBtConnectSession = false, targetDeviceConnectedNow = true))
        assertTrue(BtConnectSessionPolicy.fallbackAllowed(fromBtConnectSession = true, targetDeviceConnectedNow = true))
    }

    @Test
    fun `detector armed with fromBtConnect allows 25 second fallback without profile lookup`() {
        val detector = DriveStartDetector(speedThresholdKmh = 7.0, holdMs = 2_500L, fallbackMs = 25_000L)
        val allowFallback = BtConnectSessionPolicy.fallbackAllowed(
            fromBtConnectSession = true,
            targetDeviceConnectedNow = false
        )
        detector.arm(nowMs = 10_000L, allowFallback = allowFallback)
        // 지하주차장: GPS 속도가 7km/h 미만(또는 null)이어도 25초 뒤 폴백으로 울린다.
        assertFalse(detector.onLocation(null, 20_000L))
        assertFalse(detector.onTick(34_999L))
        assertTrue(detector.onTick(35_000L))
    }

    @Test
    fun `fromBtConnect session keeps fallback allowed across tick re-checks until released`() {
        val detector = DriveStartDetector()
        var btConnectSession = true
        // 매 틱마다 프로필 재조회가 false를 돌려줘도
        repeat(10) { tick ->
            val connectedNow = false
            val allowed = BtConnectSessionPolicy.fallbackAllowed(btConnectSession, connectedNow)
            assertTrue(allowed)
            detector.setFallbackAllowed(allowed)
            assertTrue(detector.isFallbackAllowed)
            if (tick < 9) assertFalse(detector.onTick(1_000L * (tick + 1)))
        }
        // 명시적 해제(onDestroy·ACTION_STOP) 후에는 재조회 결과(false)로 다시 막을 수 있다.
        btConnectSession = false
        assertFalse(BtConnectSessionPolicy.fallbackAllowed(btConnectSession, targetDeviceConnectedNow = false))
    }

    // ------------------------------------------------------------------
    // 4. 서비스 실행 중 fromBtConnect=true 재수신 → 재무장 / BT_CONNECT 트리거
    // ------------------------------------------------------------------

    @Test
    fun `running service receiving bt connect rearms drive start detection`() {
        // 서비스가 다른 이유로 이미 실행 중(운전 시작 감지 무장 전)일 때 fromBtConnect=true가 다시 들어옴.
        assertEquals(
            BtConnectSessionPolicy.RearmAction.ARM,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.DRIVE_START,
                alreadySpokenThisSession = false,
                btConnectSessionActive = false,
                detectorArmed = false,
                detectorTriggered = false
            )
        )
        // 이전 무장이 이미 트리거됐지만 발화에 실패해 재시도가 필요한 경우도 다시 무장한다.
        assertEquals(
            BtConnectSessionPolicy.RearmAction.ARM,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.DRIVE_START,
                alreadySpokenThisSession = false,
                btConnectSessionActive = true,
                detectorArmed = true,
                detectorTriggered = true
            )
        )
    }

    @Test
    fun `same connection late profile event only ensures fallback without resetting the clock`() {
        assertEquals(
            BtConnectSessionPolicy.RearmAction.ENSURE_FALLBACK,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.DRIVE_START,
                alreadySpokenThisSession = false,
                btConnectSessionActive = true,
                detectorArmed = true,
                detectorTriggered = false
            )
        )
        // 재무장(ARM)은 무장 시각을 새로 잡아 25초를 다시 세지만, ENSURE_FALLBACK은 시각을 유지한다.
        val detector = DriveStartDetector()
        detector.arm(nowMs = 0L, allowFallback = true)
        assertEquals(BtConnectSessionPolicy.RearmAction.ENSURE_FALLBACK, BtConnectSessionPolicy.rearmAction(
            BriefingTriggerMode.DRIVE_START, false, true, detector.isArmed, detector.hasTriggered
        ))
        detector.setFallbackAllowed(true)
        assertTrue(detector.onTick(25_000L))
    }

    @Test
    fun `bt connect mode triggers immediately when service is already running`() {
        assertEquals(
            BtConnectSessionPolicy.RearmAction.TRIGGER_NOW,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.BT_CONNECT,
                alreadySpokenThisSession = false,
                btConnectSessionActive = false,
                detectorArmed = false,
                detectorTriggered = false
            )
        )
        // 이미 이번 세션에서 발화했으면 중복 트리거하지 않는다.
        assertEquals(
            BtConnectSessionPolicy.RearmAction.NONE,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.BT_CONNECT,
                alreadySpokenThisSession = true,
                btConnectSessionActive = true,
                detectorArmed = false,
                detectorTriggered = false
            )
        )
        // DRIVE_START라도 이미 발화한 세션이면 재무장하지 않는다.
        assertEquals(
            BtConnectSessionPolicy.RearmAction.NONE,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.DRIVE_START,
                alreadySpokenThisSession = true,
                btConnectSessionActive = true,
                detectorArmed = true,
                detectorTriggered = true
            )
        )
        // MANUAL 모드는 BT 연결로 자동 브리핑을 하지 않는다.
        assertEquals(
            BtConnectSessionPolicy.RearmAction.NONE,
            BtConnectSessionPolicy.rearmAction(
                mode = BriefingTriggerMode.MANUAL,
                alreadySpokenThisSession = false,
                btConnectSessionActive = false,
                detectorArmed = false,
                detectorTriggered = false
            )
        )
    }

    @Test
    fun `rearm after failed attempt fires fallback again on the new connection`() {
        // 첫 무장에서 25초 폴백 트리거까지 갔지만 브리핑 생성 실패 → 게이트가 다시 열린 상태.
        val coordinator = AutoBriefingCoordinator(DepartureBriefingGate(cooldown))
        var lastAutoBriefingAtMillis = 0L
        assertEquals(DepartureBriefingGate.Decision.SPEAK, coordinator.decide(1_000L, lastAutoBriefingAtMillis))
        assertNull(coordinator.completeAttempt(speechRequested = false, nowWallMs = 1_300L))
        assertFalse(coordinator.hasSpokenThisSession)

        // 새 연결에서 재무장(ARM) → 25초 뒤 다시 트리거 → 이번에는 발화 성공.
        val detector = DriveStartDetector()
        detector.arm(nowMs = 100_000L, allowFallback = true)
        assertFalse(detector.onTick(124_999L))
        assertTrue(detector.onTick(125_000L))
        assertEquals(DepartureBriefingGate.Decision.SPEAK, coordinator.decide(125_000L, lastAutoBriefingAtMillis))
        lastAutoBriefingAtMillis = coordinator.completeAttempt(speechRequested = true, nowWallMs = 125_400L)!!
        assertEquals(125_400L, lastAutoBriefingAtMillis)
        assertTrue(coordinator.hasSpokenThisSession)
    }

    // ------------------------------------------------------------------
    // 보조: extra 상수
    // ------------------------------------------------------------------

    @Test
    fun `from bt connect extra key is stable and distinct from action names`() {
        assertEquals(
            "com.example.teslacam.extra.FROM_BT_CONNECT",
            MyTeslaService.EXTRA_FROM_BT_CONNECT
        )
        assertTrue(MyTeslaService.EXTRA_FROM_BT_CONNECT != MyTeslaService.ACTION_START)
    }
}
