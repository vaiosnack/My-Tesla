package com.example.teslacam.tesla

import com.example.teslacam.briefing.BriefingComposer
import com.example.teslacam.briefing.BriefingInput
import com.example.teslacam.briefing.BriefingResult
import com.example.teslacam.briefing.BriefingStatusText
import com.example.teslacam.service.TtsFeedback
import com.example.teslacam.tesla.vcp.VcpVcsec
import com.example.teslacam.tesla.vcp.VcpVcsecCommand
import com.example.teslacam.tesla.vcp.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.2.1 회귀 테스트: 도어 잠금 추가 · 트렁크/프렁크 상태 가드 완화 · rt int/bool 파싱 ·
 * 브리핑 결과 요약과 TTS 안내 문구.
 */
class V121FixesTest {

    private data class Sent(val command: TeslaCommand, val bodyJson: String)

    private class FakeGateway : TeslaRemoteGateway {
        var state: String = "online"
        var trunkOpen: Boolean? = false
        var frunkOpen: Boolean? = false
        var dataError: Exception? = null
        val vehicleDataCalls = mutableListOf<Long>()
        val commands = mutableListOf<Sent>()

        override fun resolveVehicle(): TeslaVehicleSummary =
            TeslaVehicleSummary(7L, "5YJ3E1EA7KF123456", "MyTesla", state)

        override fun wakeUp(vehicleId: Long): String = "online"

        override fun vehicleData(vehicleId: Long): TeslaVehicleData {
            vehicleDataCalls += vehicleId
            dataError?.let { throw it }
            return TeslaVehicleData(trunkOpen = trunkOpen, frunkOpen = frunkOpen)
        }

        override fun sendCommand(identifier: String, command: TeslaCommand, bodyJson: String): TeslaCommandOutcome {
            commands += Sent(command, bodyJson)
            return TeslaCommandOutcome(success = true)
        }
    }

    private fun executor(gateway: FakeGateway) = TeslaRemoteCommandExecutor(
        gateway = gateway,
        proxyUrl = "",
        directSigningAvailable = true,
        sleep = {}
    )

    // ------------------------------------------------------------------
    // 1. DOOR_LOCK 추가 · VCP 매핑
    // ------------------------------------------------------------------

    @Test
    fun `door lock command matches fleet api shape`() {
        assertEquals("door_lock", TeslaCommand.DOOR_LOCK.apiName)
        assertEquals("{}", TeslaCommand.DOOR_LOCK.fixedBody)
        assertTrue(TeslaCommand.DOOR_LOCK.requiresProxy)
        assertEquals("도어 잠금", TeslaCommand.DOOR_LOCK.labelKo)
        assertEquals("도어 해제", TeslaCommand.DOOR_UNLOCK.labelKo)
    }

    @Test
    fun `door lock vcsec payload is RKE_ACTION_LOCK one`() {
        assertEquals(1, VcpVcsec.RKE_ACTION_LOCK)
        assertEquals("1001", VcpVcsecCommand.DOOR_LOCK.payload().toHex())
        assertEquals("1000", VcpVcsecCommand.DOOR_UNLOCK.payload().toHex())
    }

    @Test
    fun `trunk and frunk payloads follow official vehicle-command mapping`() {
        // pkg/vehicle/actions.go: OpenTrunk/OpenFrunk = CLOSURE_MOVE_TYPE_MOVE(1), CloseTrunk = CLOSURE_MOVE_TYPE_CLOSE(4)
        assertEquals(1, VcpVcsec.CLOSURE_MOVE_TYPE_MOVE)
        assertEquals(4, VcpVcsec.CLOSURE_MOVE_TYPE_CLOSE)
        assertEquals("22022801", VcpVcsecCommand.TRUNK_OPEN.payload().toHex())
        assertEquals("22022804", VcpVcsecCommand.TRUNK_CLOSE.payload().toHex())
        assertEquals("22023001", VcpVcsecCommand.FRUNK_OPEN.payload().toHex())
    }

    @Test
    fun `door lock and unlock are sent as signed commands without state guard`() {
        val gateway = FakeGateway()
        val lockResult = executor(gateway).execute(TeslaCommand.DOOR_LOCK)
        val unlockResult = executor(gateway).execute(TeslaCommand.DOOR_UNLOCK)

        assertTrue(lockResult is TeslaCommandResult.Success)
        assertTrue(unlockResult is TeslaCommandResult.Success)
        assertTrue(gateway.vehicleDataCalls.isEmpty())
        assertEquals(listOf("door_lock", "door_unlock"), gateway.commands.map { it.command.apiName })
        assertEquals(listOf("{}", "{}"), gateway.commands.map { it.bodyJson })
    }

    // ------------------------------------------------------------------
    // 2. 트렁크 상태 가드 — 403 등 조회 실패에도 명령 전송
    // ------------------------------------------------------------------

    @Test
    fun `trunk open proceeds when vehicle data returns 403`() {
        val gateway = FakeGateway()
        gateway.dataError = TeslaApiException("차량 상태 조회 실패(HTTP 403)", 403, "forbidden")

        val result = executor(gateway).execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
        assertEquals(TeslaCommand.TRUNK_OPEN, gateway.commands[0].command)
    }

    @Test
    fun `trunk close proceeds when vehicle data returns 403`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = true
        gateway.dataError = TeslaApiException("차량 상태 조회 실패(HTTP 403)", 403, "forbidden")

        val result = executor(gateway).execute(TeslaCommand.TRUNK_CLOSE)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
        assertEquals(TeslaCommand.TRUNK_CLOSE, gateway.commands[0].command)
    }

    @Test
    fun `trunk open proceeds when vehicle data throws unexpected error`() {
        val gateway = FakeGateway()
        gateway.dataError = IllegalStateException("boom")

        val result = executor(gateway).execute(TeslaCommand.TRUNK_OPEN)

        assertTrue(result is TeslaCommandResult.Success)
        assertEquals(1, gateway.commands.size)
    }

    @Test
    fun `vehicle data 401 is still propagated for token refresh retry`() {
        val gateway = FakeGateway()
        gateway.dataError = TeslaApiException("인증 실패(HTTP 401)", 401, "unauthorized")

        val thrown = try {
            executor(gateway).execute(TeslaCommand.TRUNK_OPEN)
            null
        } catch (e: TeslaApiException) {
            e
        }

        assertEquals(401, thrown?.httpCode)
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `trunk guard still blocks opposite action when state is known`() {
        val gateway = FakeGateway()
        gateway.trunkOpen = true
        val open = executor(gateway).execute(TeslaCommand.TRUNK_OPEN)
        assertTrue(open is TeslaCommandResult.AlreadyInState)
        assertTrue(gateway.commands.isEmpty())

        val gateway2 = FakeGateway()
        gateway2.trunkOpen = false
        val close = executor(gateway2).execute(TeslaCommand.TRUNK_CLOSE)
        assertTrue(close is TeslaCommandResult.AlreadyInState)
        assertTrue(gateway2.commands.isEmpty())
    }

    // ------------------------------------------------------------------
    // 3. TeslaDataParser — rt/ft int(0/1) · bool · string
    // ------------------------------------------------------------------

    private fun vehicleDataWith(rtField: String, ftField: String = rtField): TeslaVehicleData? {
        val json = """
            {"response":{"vehicle_state":{"rt":$rtField,"ft":$ftField,"df":$rtField}}}
        """.trimIndent()
        return TeslaDataParser.parseVehicleDataResponse(json)
    }

    @Test
    fun `rt parsed when fleet api returns int zero or one`() {
        assertEquals(false, vehicleDataWith("0")?.trunkOpen)
        assertEquals(true, vehicleDataWith("1")?.trunkOpen)
        assertEquals(false, vehicleDataWith("0")?.frunkOpen)
        assertEquals(true, vehicleDataWith("1")?.frunkOpen)
        assertEquals(true, vehicleDataWith("1")?.doorOpenFrontLeft)
    }

    @Test
    fun `rt parsed when fleet api returns boolean or string`() {
        assertEquals(true, vehicleDataWith("true")?.trunkOpen)
        assertEquals(false, vehicleDataWith("false")?.trunkOpen)
        assertEquals(true, vehicleDataWith("\"1\"")?.trunkOpen)
        assertEquals(false, vehicleDataWith("\"0\"")?.trunkOpen)
        assertEquals(true, vehicleDataWith("\"true\"")?.trunkOpen)
        assertEquals(false, vehicleDataWith("\"false\"")?.trunkOpen)
    }

    @Test
    fun `missing or null rt stays null`() {
        val json = """{"response":{"vehicle_state":{"rt":null}}}"""
        assertNull(TeslaDataParser.parseVehicleDataResponse(json)?.trunkOpen)
        val json2 = """{"response":{"vehicle_state":{}}}"""
        assertNull(TeslaDataParser.parseVehicleDataResponse(json2)?.trunkOpen)
    }

    @Test
    fun `snapshot cache round trip accepts numeric boolean`() {
        val snapshot = ParkingSnapshot(savedAtMillis = 1L, locked = true)
        val json = snapshot.toJson()
        assertEquals(true, ParkingSnapshot.fromJson(json)?.locked)
    }

    // ------------------------------------------------------------------
    // 4. 브리핑 결과 요약 · 미리보기 · TTS 문구
    // ------------------------------------------------------------------

    @Test
    fun `briefing result summarizes included sources`() {
        val result = BriefingResult(
            speech = "브리핑 문장",
            safetyWarning = null,
            vehicleIncluded = true,
            iceIncluded = false,
            weatherIncluded = true,
            newsCount = 3,
            economyCount = 2
        )
        assertEquals("차량 · 날씨 · 뉴스 3 · 경제 2", result.sourceSummary)
        assertEquals("브리핑 준비됨 · 차량 · 날씨 · 뉴스 3 · 경제 2", BriefingStatusText.ready(result))
        assertEquals("브리핑 재생 중 · 차량 · 날씨 · 뉴스 3 · 경제 2", BriefingStatusText.playing(result))
    }

    @Test
    fun `empty briefing result reports none`() {
        val result = BriefingResult(speech = "", safetyWarning = null)
        assertFalse(result.hasSpeech)
        assertEquals("없음", result.sourceSummary)
        assertEquals(BriefingStatusText.NO_CONTENT, BriefingStatusText.NO_CONTENT)
    }

    @Test
    fun `composer keeps partial sources when some items are missing`() {
        val speech = BriefingComposer.compose(
            BriefingInput(
                vehicleBriefing = null,
                weatherBriefing = null,
                newsTitles = listOf("뉴스 하나"),
                economyTitles = emptyList()
            )
        )
        assertTrue(speech.contains("최신 뉴스 1건입니다."))
        assertTrue(speech.contains("뉴스 하나"))
    }

    @Test
    fun `briefing preview collapses whitespace and truncates`() {
        assertEquals("첫 문장 둘째 문장", TtsFeedback.preview("  첫 문장\n\n둘째   문장 "))
        val long = "가".repeat(300)
        val preview = TtsFeedback.preview(long, maxChars = 20)
        assertEquals(20, preview.length)
        assertTrue(preview.endsWith("…"))
    }

    @Test
    fun `tts feedback messages carry failure reason`() {
        assertEquals("음성 엔진 오류: 초기화 실패 (-1)", TtsFeedback.initFailed(-1))
        assertEquals("음성 엔진 오류: 재생 요청이 거절됐어요 (-1)", TtsFeedback.speakRejected(-1))
        assertEquals("음성 재생 오류 (-3)", TtsFeedback.playbackFailed(-3))
        assertEquals("브리핑 재생 중", TtsFeedback.briefingStatus("브리핑 재생 중", mediaVolumeZero = false))
        assertTrue(
            TtsFeedback.briefingStatus("브리핑 재생 중", mediaVolumeZero = true)
                .contains("미디어 볼륨이 꺼져 있어요")
        )
    }
}
