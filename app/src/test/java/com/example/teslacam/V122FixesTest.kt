package com.example.teslacam

import com.example.teslacam.briefing.BriefingComposer
import com.example.teslacam.briefing.BriefingInput
import com.example.teslacam.briefing.DepartureBriefingGate
import com.example.teslacam.briefing.DriveStartDetector
import com.example.teslacam.data.BackupCodec
import com.example.teslacam.data.BackupDecodeResult
import com.example.teslacam.data.BoardingAlertPolicy
import com.example.teslacam.service.MyTeslaService
import com.example.teslacam.service.ServiceStopPolicy
import com.example.teslacam.service.TripHistoryCodec
import com.example.teslacam.service.TripRecord
import com.example.teslacam.service.TripTracker
import com.example.teslacam.service.TtsEnginePolicy
import com.example.teslacam.service.TtsSettings
import com.example.teslacam.service.TtsTextPreprocessor
import com.example.teslacam.service.TtsVoiceSelector
import com.example.teslacam.tesla.TeslaAlertEvaluator
import com.example.teslacam.tesla.TeslaTirePressures
import com.example.teslacam.tesla.TeslaVehicleData
import com.example.teslacam.util.BluetoothEventDeduplicator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.2.2 회귀 테스트 — 브리핑 반복 발화·타이어 공기압 제외·TTS 자연화·알림 자동 활성화·
 * 수동 중지 주차 스냅샷·종료 배터리 보정·GPS 정확도 필터·안전 경고 분리.
 */
class V122FixesTest {

    // ------------------------------------------------------------------
    // 1. 브리핑 반복 발화 — 세션당 1회 · 30분 쿨다운
    // ------------------------------------------------------------------

    @Test
    fun `auto briefing speaks only once per driving session`() {
        val gate = DepartureBriefingGate(DepartureBriefingGate.DEFAULT_COOLDOWN_MS)
        assertEquals(DepartureBriefingGate.Decision.SPEAK, gate.decide(1_000L, 0L))
        // 30분이 아무리 지나도 같은 서비스 세션에서는 다시 울리지 않는다.
        assertEquals(
            DepartureBriefingGate.Decision.SKIP_ALREADY_SPOKEN,
            gate.decide(1_000L + 60L * 60L * 1000L, 1_000L)
        )
        assertTrue(gate.hasHandledThisSession)
    }

    @Test
    fun `auto briefing skips within 30 minute cooldown across service restart`() {
        val last = 10_000_000L
        val within = last + 29L * 60L * 1000L
        val gate = DepartureBriefingGate(DepartureBriefingGate.DEFAULT_COOLDOWN_MS)
        assertEquals(DepartureBriefingGate.Decision.SKIP_COOLDOWN, gate.decide(within, last))
        // 쿨다운으로 건너뛴 뒤 같은 인스턴스에서 또 시도해도 울리지 않는다.
        assertEquals(DepartureBriefingGate.Decision.SKIP_ALREADY_SPOKEN, gate.decide(within + 60_000L, last))
    }

    @Test
    fun `auto briefing is allowed again at the 30 minute boundary`() {
        val last = 10_000_000L
        val gate = DepartureBriefingGate(DepartureBriefingGate.DEFAULT_COOLDOWN_MS)
        assertEquals(
            DepartureBriefingGate.Decision.SPEAK,
            gate.decide(last + 30L * 60L * 1000L, last)
        )
    }

    @Test
    fun `manual briefing timestamp blocks an immediate auto briefing`() {
        // 수동 브리핑이 발화 시각을 lastDepartureBriefingAtMillis에 기록한 직후 출발한 경우.
        val manualAt = 50_000_000L
        val gate = DepartureBriefingGate(DepartureBriefingGate.DEFAULT_COOLDOWN_MS)
        assertEquals(DepartureBriefingGate.Decision.SKIP_COOLDOWN, gate.decide(manualAt + 5_000L, manualAt))
    }

    @Test
    fun `service cooldown constant is 30 minutes`() {
        assertEquals(30L * 60L * 1000L, MyTeslaService.BRIEFING_COOLDOWN_MS)
        assertEquals(MyTeslaService.BRIEFING_COOLDOWN_MS, DepartureBriefingGate.DEFAULT_COOLDOWN_MS)
    }

    // ------------------------------------------------------------------
    // 1-3. 25초 폴백 — BT 끊김 시 차단, 실제 주행 속도로만
    // ------------------------------------------------------------------

    @Test
    fun `fallback does not fire when bluetooth is not connected`() {
        val detector = DriveStartDetector(speedThresholdKmh = 7.0, holdMs = 2_500L, fallbackMs = 25_000L)
        detector.arm(0L, allowFallback = false)
        assertFalse(detector.onTick(30_000L))
        assertFalse(detector.onTick(60_000L))
        assertFalse(detector.hasTriggered)
        // 실제 주행 속도가 유지되면 폴백 없이도 트리거된다.
        assertFalse(detector.onLocation(8.0, 61_000L))
        assertTrue(detector.onLocation(8.0, 63_600L))
    }

    @Test
    fun `fallback is allowed once bluetooth connects`() {
        val detector = DriveStartDetector()
        detector.arm(0L, allowFallback = false)
        assertFalse(detector.onTick(25_000L))
        detector.setFallbackAllowed(true)
        assertTrue(detector.onTick(25_500L))
    }

    // ------------------------------------------------------------------
    // 2. 브리핑에서 타이어 공기압 제외 · 안전 경고는 음성에서 분리
    // ------------------------------------------------------------------

    @Test
    fun `departure briefing omits tire pressure values`() {
        val data = TeslaVehicleData(
            batteryPercent = 78,
            batteryRangeKm = 350.0,
            tirePressuresPsi = TeslaTirePressures(
                frontLeftPsi = 42.1,
                frontRightPsi = 42.0,
                rearLeftPsi = 41.5,
                rearRightPsi = 42.1
            )
        )
        val briefing = TeslaAlertEvaluator.formatBriefing(data)!!
        assertEquals(
            "차량 상태를 확인했습니다. 배터리 78퍼센트, 주행 가능 거리 약 350킬로미터입니다.",
            briefing
        )
        assertFalse(briefing.contains("타이어"))
        assertFalse(briefing.contains("psi"))
    }

    @Test
    fun `briefing composer speech never includes safety warning`() {
        val speech = BriefingComposer.compose(
            BriefingInput(
                vehicleBriefing = "차량 상태를 확인했습니다. 배터리 80퍼센트입니다.",
                weatherBriefing = "오늘 날씨는 맑음입니다."
            )
        )
        assertFalse(speech.contains("타이어 공기압 경고"))
        assertFalse(speech.contains("차량 열림 경고"))
        // 저압 경고 자체는 safetyWarning으로 남아 푸시 알림으로 보낼 수 있다.
        val lowTireData = TeslaVehicleData(tirePressuresPsi = TeslaTirePressures(frontLeftPsi = 30.0))
        val warning = TeslaAlertEvaluator.buildSafetyWarning(lowTireData, 36.0)
        assertNotNull(warning)
        assertTrue(warning!!.contains("타이어 공기압 경고"))
    }

    // ------------------------------------------------------------------
    // 4. 알림 자동 활성화 — 수동 중지 존중 · 시작 실패 시 ON 금지 · 상태 동기화
    // ------------------------------------------------------------------

    @Test
    fun `connected profile events keep manual stop so alert stays off`() {
        val first = BoardingAlertPolicy.onConnectedEvent(
            autoAlertOnBoard = true,
            manualStopped = true,
            alreadyOn = false
        )
        assertEquals(BoardingAlertPolicy.BoardAction.KEEP_OFF, first.action)
        assertTrue(first.manualStoppedAfter)
        assertFalse(first.shouldStartService)

        // 같은 연결에서 A2DP/HEADSET 이벤트가 또 들어와도 수동 중지는 유지된다.
        val second = BoardingAlertPolicy.onConnectedEvent(
            autoAlertOnBoard = true,
            manualStopped = first.manualStoppedAfter,
            alreadyOn = false
        )
        assertEquals(BoardingAlertPolicy.BoardAction.KEEP_OFF, second.action)
        assertTrue(second.manualStoppedAfter)
    }

    @Test
    fun `disconnect clears manual stop and next boarding auto starts`() {
        val disconnected = BoardingAlertPolicy.onDisconnectedEvent()
        assertFalse(disconnected.alertsEnabled)
        assertFalse(disconnected.manualStopped)
        val next = BoardingAlertPolicy.onConnectedEvent(
            autoAlertOnBoard = true,
            manualStopped = disconnected.manualStopped,
            alreadyOn = false
        )
        assertEquals(BoardingAlertPolicy.BoardAction.TURN_ON_AND_START, next.action)
        assertTrue(next.shouldStartService)
    }

    @Test
    fun `failed service start never leaves alerts enabled`() {
        assertFalse(BoardingAlertPolicy.alertsEnabledAfterAutoStart(false))
        assertTrue(BoardingAlertPolicy.alertsEnabledAfterAutoStart(true))
    }

    @Test
    fun `reconcile turns alerts off when service is not running`() {
        assertFalse(
            BoardingAlertPolicy.reconcileAlertsEnabled(
                alertsEnabled = true,
                serviceRunning = false,
                startPending = false
            )
        )
        // 시작 요청 직후 유예 구간·실제 실행 중에는 유지.
        assertTrue(BoardingAlertPolicy.reconcileAlertsEnabled(true, serviceRunning = false, startPending = true))
        assertTrue(BoardingAlertPolicy.reconcileAlertsEnabled(true, serviceRunning = true, startPending = false))
        assertFalse(BoardingAlertPolicy.reconcileAlertsEnabled(false, serviceRunning = true, startPending = false))
    }

    @Test
    fun `bluetooth deduplicator snapshot survives process restart`() {
        val car = "A4:C1:38:AB:CD:9F"
        val first = BluetoothEventDeduplicator()
        assertTrue(first.shouldHandleConnect(car, 1_000L))
        val snapshot = first.snapshot()

        val restarted = BluetoothEventDeduplicator().apply { restore(snapshot) }
        assertFalse(restarted.shouldHandleConnect(car, 1_500L))
        assertTrue(restarted.shouldHandleConnect(car, 6_000L))
    }

    // ------------------------------------------------------------------
    // 5. 수동 중지 시 주차 위치 스냅샷 저장 방지
    // ------------------------------------------------------------------

    @Test
    fun `manual stop skips parking snapshot on destroy`() {
        assertFalse(ServiceStopPolicy.shouldSaveParkingSnapshotOnDestroy(manualStopRequested = true))
        assertTrue(ServiceStopPolicy.shouldSaveParkingSnapshotOnDestroy(manualStopRequested = false))
    }

    // ------------------------------------------------------------------
    // 6. 종료 배터리 보정 — 늦게 도착한 확인이 새 주행을 덮어쓰지 않음
    // ------------------------------------------------------------------

    private fun trip(
        id: String,
        endedAt: Long,
        batteryStart: Int? = 80,
        batteryEnd: Int? = null
    ) = TripRecord(
        id = id,
        startedAtMillis = endedAt - 30L * 60L * 1000L,
        endedAtMillis = endedAt,
        durationMs = 30L * 60L * 1000L,
        distanceKm = 20.0,
        maxSpeedKmh = 90.0,
        avgSpeedKmh = 40.0,
        batteryStartPercent = batteryStart,
        batteryEndPercent = batteryEnd,
        batteryUsedPercent = null
    )

    @Test
    fun `delayed parking check does not overwrite a newer trip`() {
        val now = 1_800_000_000_000L
        val disconnectAt = now - 10L * 60L * 1000L
        val oldTrip = trip("trip_old", endedAt = disconnectAt + 5_000L)
        val newTrip = trip("trip_new", endedAt = now - 2L * 60L * 1000L)
        val records = listOf(newTrip, oldTrip)

        val updated = TripHistoryCodec.withLatestBatteryEnd(
            records = records,
            batteryEndPercent = 70,
            nowMillis = now,
            notAfterMillis = disconnectAt + 60_000L
        )

        assertEquals("trip_new", updated[0].id)
        assertNull(updated[0].batteryEndPercent)
        assertEquals("trip_old", updated[1].id)
        assertEquals(70, updated[1].batteryEndPercent)
        assertEquals(10, updated[1].batteryUsedPercent)
    }

    @Test
    fun `battery end update skips a trip that is already corrected`() {
        val now = 1_800_000_000_000L
        val done = trip("trip_done", endedAt = now - 60_000L, batteryEnd = 55)
        val updated = TripHistoryCodec.withLatestBatteryEnd(listOf(done), 70, now)
        assertEquals(55, updated.first().batteryEndPercent)
        assertEquals(listOf(done), updated)
    }

    @Test
    fun `battery end update ignores trips older than 15 minutes`() {
        val now = 1_800_000_000_000L
        val old = trip("trip_old", endedAt = now - 16L * 60L * 1000L)
        val updated = TripHistoryCodec.withLatestBatteryEnd(listOf(old), 70, now)
        assertEquals(listOf(old), updated)
        assertNull(TripHistoryCodec.selectBatteryEndTarget(listOf(old), now))
    }

    @Test
    fun `battery end update corrects the recent trip when no newer trip exists`() {
        val now = 1_800_000_000_000L
        val recent = trip("trip_recent", endedAt = now - 90_000L)
        val updated = TripHistoryCodec.withLatestBatteryEnd(listOf(recent), 72, now)
        assertEquals(72, updated.first().batteryEndPercent)
        assertEquals(8, updated.first().batteryUsedPercent)
    }

    // ------------------------------------------------------------------
    // 7. GPS 정확도 필터
    // ------------------------------------------------------------------

    @Test
    fun `low accuracy gps fix is excluded from trip distance`() {
        val tracker = TripTracker()
        tracker.start(0L, batteryStartPercent = 80)
        tracker.onLocation(37.5561, 126.8504, 0f, 1_000L, accuracyMeters = 5f)
        // 정확도 120m 저정밀 좌표(지하주차장·기지국 등) — 거리 누적에서 제외돼야 한다.
        tracker.onLocation(37.7000, 126.8504, 100f, 11_000L, accuracyMeters = 120f)
        // 약 111m 북쪽의 정밀 좌표만 누적된다.
        tracker.onLocation(37.5571, 126.8504, 30f, 21_000L, accuracyMeters = 8f)
        val record = tracker.finish(31_000L)!!
        assertTrue("distance=${record.distanceKm}", record.distanceKm in 0.10..0.13)
    }

    @Test
    fun `gps accuracy at threshold is accepted and just above is ignored`() {
        val now = 1_800_000_000_000L
        val accepted = TripTracker()
        accepted.start(now)
        accepted.onLocation(37.5561, 126.8504, 0f, now + 1_000L, accuracyMeters = 50f)
        accepted.onLocation(37.5571, 126.8504, 30f, now + 11_000L, accuracyMeters = 50f)
        val okRecord = accepted.finish(now + 21_000L)!!
        assertTrue(okRecord.distanceKm > 0.1)

        val filtered = TripTracker()
        filtered.start(now)
        filtered.onLocation(37.5561, 126.8504, 0f, now + 1_000L, accuracyMeters = 5f)
        filtered.onLocation(37.6600, 126.8504, 30f, now + 11_000L, accuracyMeters = 50.1f)
        filtered.onLocation(37.6571, 126.8504, 30f, now + 21_000L, accuracyMeters = 5f)
        // 50.1m 좌표는 무시되므로 두 번째 정밀 좌표까지 약 11km가 한 번에 누적되는 대신
        // 비현실적 속도로 판단돼 버려진다(저정밀 좌표로 인한 거리 오염 없음).
        val filteredRecord = filtered.finish(now + 31_000L)
        if (filteredRecord != null) {
            assertTrue(filteredRecord.distanceKm < 1.0)
        }
    }

    // ------------------------------------------------------------------
    // 8. TTS — 음성 점수화 · 엔진 정책 · 속도/피치 · 문장 호흡
    // ------------------------------------------------------------------

    private fun voice(
        name: String,
        lang: String = "ko",
        country: String = "KR",
        quality: Int = TtsVoiceSelector.QUALITY_NORMAL,
        network: Boolean = false
    ) = TtsVoiceSelector.VoiceCandidate(
        name = name,
        language = lang,
        country = country,
        quality = quality,
        requiresNetwork = network
    )

    @Test
    fun `voice scoring prefers high quality local offline and network when online`() {
        val localHigh = voice("ko-kr-x-local-high", quality = TtsVoiceSelector.QUALITY_HIGH)
        val networkVeryHigh = voice("ko-kr-x-network-high", quality = TtsVoiceSelector.QUALITY_VERY_HIGH, network = true)
        val localNormal = voice("ko-kr-x-local-normal", quality = TtsVoiceSelector.QUALITY_NORMAL)
        val english = voice("en-us-x", lang = "en", country = "US", quality = TtsVoiceSelector.QUALITY_VERY_HIGH)
        val voices = listOf(localNormal, localHigh, english, networkVeryHigh)

        assertEquals(localHigh.name, TtsVoiceSelector.selectBest(voices, networkAvailable = false)?.name)
        assertEquals(networkVeryHigh.name, TtsVoiceSelector.selectBest(voices, networkAvailable = true)?.name)
        assertEquals(-1, TtsVoiceSelector.score(english, true))
    }

    @Test
    fun `network voice excluded when offline and preferred voice falls back safely`() {
        val local = voice("ko-kr-x-local", quality = TtsVoiceSelector.QUALITY_HIGH)
        val network = voice("ko-kr-x-network", quality = TtsVoiceSelector.QUALITY_VERY_HIGH, network = true)
        val voices = listOf(local, network)

        // 사용자가 네트워크 음성을 골라 두었어도 오프라인이면 로컬 음성으로 폴백.
        assertEquals(network.name, TtsVoiceSelector.pickPreferred(voices, network.name, networkAvailable = true)?.name)
        assertEquals(local.name, TtsVoiceSelector.pickPreferred(voices, network.name, networkAvailable = false)?.name)
        // 존재하지 않는 음성 이름이면 자동 선택으로 폴백.
        assertEquals(local.name, TtsVoiceSelector.pickPreferred(voices, "missing-voice", networkAvailable = false)?.name)
    }

    @Test
    fun `voice quality and korean locale affect score`() {
        val koKr = voice("ko-KR", country = "KR", quality = TtsVoiceSelector.QUALITY_HIGH)
        val koOther = voice("ko-other", country = "XX", quality = TtsVoiceSelector.QUALITY_HIGH)
        assertTrue(TtsVoiceSelector.score(koKr, true) > TtsVoiceSelector.score(koOther, true))
        assertEquals(-1, TtsVoiceSelector.score(voice("en", lang = "en"), true))
    }

    @Test
    fun `engine policy prefers google tts when installed`() {
        val google = TtsEnginePolicy.GOOGLE_TTS_PACKAGE
        val samsung = "com.samsung.android.sdk.samsungtts"
        assertEquals(google, TtsEnginePolicy.resolveEnginePackage(TtsEnginePolicy.PREF_AUTO, listOf(samsung, google)))
        assertNull(TtsEnginePolicy.resolveEnginePackage(TtsEnginePolicy.PREF_AUTO, listOf(samsung)))
        assertNull(TtsEnginePolicy.resolveEnginePackage(TtsEnginePolicy.PREF_SYSTEM, listOf(samsung, google)))
        assertEquals(google, TtsEnginePolicy.resolveEnginePackage(google, listOf(samsung, google)))
        assertNull(TtsEnginePolicy.resolveEnginePackage(google, listOf(samsung)))
        assertEquals(samsung, TtsEnginePolicy.resolveEnginePackage(samsung, listOf(samsung, google)))
    }

    @Test
    fun `speech rate and pitch clamp to natural range`() {
        assertEquals(0.90f, TtsVoiceSelector.clampRate(0.5f), 0.0001f)
        assertEquals(1.20f, TtsVoiceSelector.clampRate(2.0f), 0.0001f)
        assertEquals(0.96f, TtsVoiceSelector.clampRate(Float.NaN), 0.0001f)
        assertEquals(0.90f, TtsVoiceSelector.clampPitch(0.1f), 0.0001f)
        assertEquals(1.10f, TtsVoiceSelector.clampPitch(3f), 0.0001f)
        assertEquals(1.00f, TtsVoiceSelector.clampPitch(Float.NaN), 0.0001f)

        val defaults = TtsSettings()
        assertEquals(0.96f, defaults.speechRate, 0.0001f)
        assertEquals(1.00f, defaults.pitch, 0.0001f)
        assertEquals(TtsEnginePolicy.PREF_AUTO, defaults.enginePreference)
        assertEquals("", defaults.voiceName)

        val clamped = TtsSettings(speechRate = 9f, pitch = -1f, voiceName = "  ko-x  ").clamped()
        assertEquals(1.20f, clamped.speechRate, 0.0001f)
        assertEquals(0.90f, clamped.pitch, 0.0001f)
        assertEquals("ko-x", clamped.voiceName)
    }

    @Test
    fun `text preprocessor expands units and adds natural breaths`() {
        assertEquals(
            "배터리 78퍼센트, 주행 가능 거리 350킬로미터입니다.",
            TtsTextPreprocessor.prepare("배터리 78%, 주행 가능 거리 350km입니다.")
        )
        assertEquals(
            "기온 3.5도, 속도 12킬로미터 매 시, 공기압 42 피에스아이.",
            TtsTextPreprocessor.prepare("기온 3.5°C, 속도 12km/h, 공기압 42psi.")
        )
        // 마침표·쉼표 뒤 공백이 없어도 호흡을 넣는다. 소수점·천 단위 쉼표는 건드리지 않는다.
        assertEquals(
            "첫째, 뉴스입니다. 둘째, 1,000원 소식입니다.",
            TtsTextPreprocessor.prepare("첫째,뉴스입니다.둘째,1,000원 소식입니다.")
        )
        assertEquals("", TtsTextPreprocessor.prepare("   "))
    }

    @Test
    fun `tts settings are included in backup allowlist`() {
        val json = BackupCodec.encode(
            allPrefs = mapOf(
                "tts_speech_rate" to 0.96f,
                "tts_pitch" to 1.02f,
                "tts_voice_name" to "ko-kr-x-network",
                "tts_engine_preference" to TtsEnginePolicy.GOOGLE_TTS_PACKAGE
            ),
            trips = emptyList(),
            exportedAtMillis = 1_800_000_000_000L,
            appVersion = "1.2.2"
        )
        val decoded = BackupCodec.decode(json) as BackupDecodeResult.Success
        assertEquals(0.96f, decoded.data.settings.floats["tts_speech_rate"]!!, 0.0001f)
        assertEquals(1.02f, decoded.data.settings.floats["tts_pitch"]!!, 0.0001f)
        assertEquals("ko-kr-x-network", decoded.data.settings.strings["tts_voice_name"])
        assertEquals(TtsEnginePolicy.GOOGLE_TTS_PACKAGE, decoded.data.settings.strings["tts_engine_preference"])
    }
}
