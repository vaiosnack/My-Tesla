package com.example.teslacam.tesla

/**
 * 차량 제어(명령)와 수동 새로고침이 공유하는 "깨우기 → 확인 → 명령 → 408 재시도" 순수 로직.
 * Android·네트워크 의존은 [TeslaRemoteGateway] 뒤로 숨겨 JVM 단위 테스트로 검증한다.
 */

/** 원격 명령 결과(UI 표시용). */
sealed class TeslaCommandResult {
    data class Success(val reason: String? = null) : TeslaCommandResult()
    /** 이미 원하는 상태(예: 트렁크가 이미 열려 있음)라 명령을 보내지 않았다. */
    data class AlreadyInState(val message: String) : TeslaCommandResult()
    object SignedCommandRequired : TeslaCommandResult()
    data class Error(val message: String) : TeslaCommandResult()
}

/** [TeslaRemoteCommandExecutor]가 쓰는 차량 API 창구. */
interface TeslaRemoteGateway {
    /** 설정된 차량(VIN/ID)의 현재 요약. 일치하는 차량이 없으면 null. */
    fun resolveVehicle(): TeslaVehicleSummary?

    /** `POST /wake_up`. 응답의 차량 상태 문자열(없으면 빈 문자열). 408은 "아직 깨는 중"으로 본다. */
    fun wakeUp(vehicleId: Long): String

    /** `GET /vehicle_data`(온라인일 때). 절전이면 `TeslaApiException(httpCode=408, errorCode="asleep")`. */
    fun vehicleData(vehicleId: Long): TeslaVehicleData

    /** 차량 명령 전송. */
    fun sendCommand(identifier: String, command: TeslaCommand, bodyJson: String): TeslaCommandOutcome
}

/**
 * 절전 차량을 `wake_up`으로 깨우고 온라인 상태가 될 때까지 폴링한다.
 * 기본값: 2초 간격, 최대 28초(약 25~30초).
 */
class TeslaWakePoller(
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val maxWaitMs: Long = DEFAULT_MAX_WAIT_MS
) {
    data class Outcome(val awake: Boolean, val state: String, val checks: Int)

    /**
     * @param wake wake_up 호출(응답의 state). 408 vehicle unavailable은 "아직 깨는 중"으로 넘어간다.
     * @param stateOf 현재 차량 상태 조회(GET vehicles 등).
     */
    fun wakeAndWait(wake: () -> String, stateOf: () -> String?): Outcome {
        val wakeState = try {
            wake().trim()
        } catch (e: TeslaApiException) {
            if (isAsleepError(e)) "" else throw e
        }
        if (isOnline(wakeState)) return Outcome(true, wakeState, 0)

        var lastState = wakeState
        var checks = 0

        fun readState(): String = try {
            stateOf()?.trim().orEmpty()
        } catch (e: TeslaApiException) {
            if (isAsleepError(e)) "" else throw e
        }

        // wake_up 직후 대기 없이 한 번 확인
        val first = readState()
        checks++
        if (first.isNotEmpty()) lastState = first
        if (isOnline(first)) return Outcome(true, first, checks)

        var waited = 0L
        while (waited < maxWaitMs) {
            sleep(intervalMs)
            waited += intervalMs
            val state = readState()
            checks++
            if (state.isNotEmpty()) lastState = state
            if (isOnline(state)) return Outcome(true, state, checks)
        }
        return Outcome(false, lastState.ifEmpty { STATE_OFFLINE }, checks)
    }

    companion object {
        const val STATE_ONLINE = "online"
        const val STATE_OFFLINE = "offline"
        const val DEFAULT_INTERVAL_MS = 2_000L
        const val DEFAULT_MAX_WAIT_MS = 28_000L

        fun isOnline(state: String?): Boolean =
            state?.trim()?.equals(STATE_ONLINE, ignoreCase = true) == true

        internal fun isAsleepError(e: TeslaApiException): Boolean =
            e.httpCode == 408 || e.errorCode.equals("asleep", ignoreCase = true)
    }
}

/**
 * 원격 명령 실행기.
 *
 * 1. 서명 명령이 필요한 명령(`actuate_trunk` · `door_unlock` · `door_lock`)은 **프록시 URL**이 있거나 **가상 키
 *    개인키(PEM)가 저장돼 온디바이스 서명이 가능**할 때만 보낸다. 둘 다 없으면 보내지 않고 바로 안내한다.
 * 2. 차량이 절전/오프라인이면 `wake_up` 후 온라인이 될 때까지 폴링한다(이 실행기 안에서만 — 백그라운드 폴링은 깨우지 않음).
 * 3. 트렁크·프렁크는 현재 상태를 먼저 확인해 이미 원하는 상태면 명령을 보내지 않는다(반대 동작 방지).
 *    단, 상태 조회가 403 등으로 실패하면 확인을 건너뛰고 명령을 보낸다(조회 실패로 명령이 막히지 않게).
 *    도어 잠금/해제는 직전 명령 직후 차량 상태가 늦게 갱신될 수 있어 상태 가드 없이 항상 보낸다.
 * 4. 명령이 408(절전)을 돌려주면 짧게 쉬었다가 `wake_up` + 온라인 대기를 거쳐 한 번만 재시도한다.
 */
class TeslaRemoteCommandExecutor(
    private val gateway: TeslaRemoteGateway,
    private val proxyUrl: String,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    /** v1.2.0: 가상 키 개인키(PEM)가 저장돼 있어 프록시 없이도 직접 서명할 수 있는지. */
    private val directSigningAvailable: Boolean = false,
    private val onProgress: (String) -> Unit = {},
    private val bodyFor: (TeslaCommand) -> String = { it.fixedBody ?: "{}" },
    pollIntervalMs: Long = TeslaWakePoller.DEFAULT_INTERVAL_MS,
    wakeMaxWaitMs: Long = TeslaWakePoller.DEFAULT_MAX_WAIT_MS,
    private val retryBackoffMs: Long = DEFAULT_RETRY_BACKOFF_MS
) {
    private val wakePoller = TeslaWakePoller(sleep, pollIntervalMs, wakeMaxWaitMs)

    fun execute(command: TeslaCommand, targetTempC: Double? = null): TeslaCommandResult {
        val proxy = proxyUrl.trim().trimEnd('/')
        if (proxy.isNotEmpty() && !proxy.startsWith("https://", ignoreCase = true)) {
            return TeslaCommandResult.Error(PROXY_HTTPS_MESSAGE)
        }
        if (command.requiresProxy && proxy.isEmpty() && !directSigningAvailable) {
            return TeslaCommandResult.Error(SIGNED_COMMAND_REQUIRED_MESSAGE)
        }

        return try {
            val vehicle = gateway.resolveVehicle()
                ?: return TeslaCommandResult.Error(VEHICLE_NOT_FOUND_MESSAGE)

            if (!TeslaWakePoller.isOnline(vehicle.state)) {
                onProgress(WAKE_PROGRESS)
                val waking = wakePoller.wakeAndWait(
                    wake = { gateway.wakeUp(vehicle.id) },
                    stateOf = { gateway.resolveVehicle()?.takeIf { it.id == vehicle.id }?.state }
                )
                if (!waking.awake) return TeslaCommandResult.Error(WAKE_FAILED_MESSAGE)
            }

            checkStateGuard(command, vehicle.id)?.let { return it }

            val identifier = vehicle.vin.ifBlank { vehicle.id.toString() }
            val bodyJson = if (command == TeslaCommand.SET_TEMPS) bodyFor(command) else (command.fixedBody ?: "{}")

            onProgress(COMMAND_PROGRESS)
            var outcome = gateway.sendCommand(identifier, command, bodyJson)

            if (outcome.asleep) {
                // 408: 짧은 백오프 후 wake_up + 온라인 대기 → 한 번만 재시도한다.
                sleep(retryBackoffMs)
                onProgress(WAKE_PROGRESS)
                val retryWake = wakePoller.wakeAndWait(
                    wake = { gateway.wakeUp(vehicle.id) },
                    stateOf = { gateway.resolveVehicle()?.takeIf { it.id == vehicle.id }?.state }
                )
                if (!retryWake.awake) return TeslaCommandResult.Error(STILL_ASLEEP_MESSAGE)
                onProgress(COMMAND_PROGRESS)
                outcome = gateway.sendCommand(identifier, command, bodyJson)
            }

            when {
                outcome.signedCommandRequired -> TeslaCommandResult.SignedCommandRequired
                outcome.asleep -> TeslaCommandResult.Error(STILL_ASLEEP_MESSAGE)
                outcome.success -> {
                    onProgress(DONE_PROGRESS)
                    TeslaCommandResult.Success(outcome.reason)
                }
                else -> TeslaCommandResult.Error(
                    outcome.reason?.takeIf { it.isNotBlank() } ?: COMMAND_REJECTED_MESSAGE
                )
            }
        } catch (e: TeslaApiException) {
            // 401은 상위(토큰 갱신 재시도)에서 처리하도록 그대로 올린다.
            if (e.httpCode == 401) throw e
            if (TeslaWakePoller.isAsleepError(e)) TeslaCommandResult.Error(STILL_ASLEEP_MESSAGE)
            else TeslaCommandResult.Error(e.message ?: COMMAND_FAILED_MESSAGE)
        } catch (e: Exception) {
            TeslaCommandResult.Error(e.message ?: COMMAND_FAILED_MESSAGE)
        }
    }

    /**
     * 트렁크·프렁크는 현재 상태와 원하는 동작이 이미 같으면 명령을 보내지 않는다.
     *
     * v1.2.1: 상태 조회(`vehicle_data`)가 403·기타 오류로 실패해도 명령을 막지 않는다.
     * 401만 토큰 갱신 재시도를 위해 상위로 올린다. 상태를 모르면(null·조회 실패) 그대로 보낸다.
     */
    private fun checkStateGuard(command: TeslaCommand, vehicleId: Long): TeslaCommandResult? {
        val needsGuard = command == TeslaCommand.TRUNK_OPEN ||
            command == TeslaCommand.TRUNK_CLOSE ||
            command == TeslaCommand.FRUNK_OPEN
        if (!needsGuard) return null

        val data = try {
            gateway.vehicleData(vehicleId)
        } catch (e: TeslaApiException) {
            if (e.httpCode == 401) throw e
            // 절전(408)·403(스코프 부족)·서버 오류 등: 상태 미확인 → 명령을 그대로 보낸다.
            return null
        } catch (e: Exception) {
            return null
        }
        return when (command) {
            TeslaCommand.TRUNK_OPEN ->
                if (data.trunkOpen == true) TeslaCommandResult.AlreadyInState(ALREADY_OPEN_MESSAGE) else null
            TeslaCommand.TRUNK_CLOSE ->
                if (data.trunkOpen == false) TeslaCommandResult.AlreadyInState(ALREADY_CLOSED_MESSAGE) else null
            TeslaCommand.FRUNK_OPEN ->
                if (data.frunkOpen == true) TeslaCommandResult.AlreadyInState(ALREADY_OPEN_MESSAGE) else null
            else -> null
        }
    }

    companion object {
        const val DEFAULT_RETRY_BACKOFF_MS = 2_000L
        const val WAKE_PROGRESS = "차량 깨우는 중…"
        const val COMMAND_PROGRESS = "명령 실행 중…"
        const val DONE_PROGRESS = "완료"
        /** v1.2.0: 프록시도 없고 가상 키 개인키(PEM)도 저장되지 않았을 때. */
        const val SIGNED_COMMAND_REQUIRED_MESSAGE = "가상 키 개인키(PEM) 또는 프록시 URL 설정이 필요해요"
        const val PROXY_HTTPS_MESSAGE = "프록시 URL은 https:// 주소여야 해요"
        const val WAKE_FAILED_MESSAGE = "차량을 깨우지 못했어요. 잠시 후 다시 시도해 주세요."
        const val STILL_ASLEEP_MESSAGE = "차량이 아직 깨어나지 않았어요. 잠시 후 다시 시도해 주세요."
        const val VEHICLE_NOT_FOUND_MESSAGE = "차량 정보를 찾지 못했어요. 차량 VIN을 확인해 주세요."
        const val COMMAND_REJECTED_MESSAGE = "차량이 명령을 거부했어요."
        const val COMMAND_FAILED_MESSAGE = "명령을 보내지 못했어요."
        const val ALREADY_OPEN_MESSAGE = "이미 열려 있어요"
        const val ALREADY_CLOSED_MESSAGE = "이미 닫혀 있어요"
    }
}
