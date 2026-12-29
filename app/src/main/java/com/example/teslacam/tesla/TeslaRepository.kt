package com.example.teslacam.tesla

import android.content.Context
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.tesla.vcp.TeslaVcpSessionClient
import com.example.teslacam.tesla.vcp.VcpCommandOutcome
import com.example.teslacam.tesla.vcp.VcpErrors
import com.example.teslacam.tesla.vcp.VcpKeyParseResult
import com.example.teslacam.tesla.vcp.VcpKeyParser
import com.example.teslacam.tesla.vcp.VcpVcsecCommand
import java.util.Locale

/** `vehicle_data` 조회 결과(절전/캐시 포함). */
sealed class TeslaFetchResult {
    data class Online(
        val vehicle: TeslaVehicleSummary,
        val data: TeslaVehicleData
    ) : TeslaFetchResult()

    data class Asleep(
        val state: String,
        val cached: TeslaVehicleData?
    ) : TeslaFetchResult()

    data class Error(val message: String) : TeslaFetchResult()
}

/** 「연결 상태 확인(즉시 조회)」 결과. */
data class TeslaConnectionCheck(
    val success: Boolean,
    val vehicle: TeslaVehicleSummary?,
    val data: TeslaVehicleData?,
    val message: String
)

/**
 * v1.3.0 테슬라 선택 기능의 Android 쪽 창구(싱글턴).
 *
 * - OAuth 토큰 갱신·회전은 [TeslaAuthManager]가 동기화해 처리하고, refresh/access token은
 *   [TeslaSecureStore](Android Keystore AES-GCM)에만 저장한다.
 * - 모든 네트워크 호출은 블로킹이므로 호출자가 백그라운드 실행기에서 불러야 한다.
 */
class TeslaRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = AppPreferences(appContext)
    private val secureStore = TeslaSecureStore(appContext)
    private val fileStore = TeslaFileStore(appContext)
    private val http = TeslaHttpClient()

    // v1.2.0: 온디바이스 직접 서명 클라이언트(프로세스 메모리 캐시 — PEM/VIN이 바뀌면 새로 만든다).
    private var vcpClient: TeslaVcpSessionClient? = null
    private var vcpClientPem: String? = null
    private var vcpClientVin: String? = null

    private val tokenStore = object : TeslaTokenStore {
        override var refreshToken: String
            get() = secureStore.getSecret(TeslaSecureStore.KEY_REFRESH_TOKEN)
            set(value) {
                secureStore.putSecret(TeslaSecureStore.KEY_REFRESH_TOKEN, value)
            }

        override var accessToken: String
            get() = secureStore.getSecret(TeslaSecureStore.KEY_ACCESS_TOKEN)
            set(value) {
                secureStore.putSecret(TeslaSecureStore.KEY_ACCESS_TOKEN, value)
            }

        override var accessTokenExpiresAtMillis: Long
            get() = prefs.teslaAccessTokenExpiresAt
            set(value) {
                prefs.teslaAccessTokenExpiresAt = value
            }
    }

    private val authManager = TeslaAuthManager(
        store = tokenStore,
        fetcher = { clientId, clientSecret, refreshToken ->
            http.fetchToken(clientId, clientSecret, refreshToken)
        }
    )

    /** Client ID·Client Secret·Refresh Token이 모두 저장돼 있는지(연동 ON 여부와 무관). */
    fun hasStoredCredentials(): Boolean =
        prefs.teslaClientId.isNotBlank() &&
            secureStore.hasSecret(TeslaSecureStore.KEY_CLIENT_SECRET) &&
            secureStore.hasSecret(TeslaSecureStore.KEY_REFRESH_TOKEN)

    fun hasStoredClientSecret(): Boolean =
        secureStore.hasSecret(TeslaSecureStore.KEY_CLIENT_SECRET)

    fun hasStoredRefreshToken(): Boolean =
        secureStore.hasSecret(TeslaSecureStore.KEY_REFRESH_TOKEN)

    /** refresh token을 새로 입력했을 때 캐시된 access token을 버린다. */
    fun onRefreshTokenChanged() {
        authManager.invalidateAccessToken()
        tokenStore.accessToken = ""
        prefs.teslaAccessTokenExpiresAt = 0L
    }

    /** v1.2.0: 가상 키 개인키(PEM)가 암호화 저장돼 있는지. */
    fun hasStoredPrivateKeyPem(): Boolean =
        secureStore.hasSecret(TeslaSecureStore.KEY_VEHICLE_PRIVATE_KEY_PEM)

    /** PEM·VIN이 바뀌면 세션을 버리고 새 서명 클라이언트를 만든다. PEM 해석 실패 시 null. */
    @Synchronized
    private fun vcpClientFor(pem: String, vin: String): TeslaVcpSessionClient? {
        val cached = vcpClient
        if (cached != null && vcpClientPem == pem && vcpClientVin == vin) return cached
        val parsed = VcpKeyParser.parsePem(pem)
        if (parsed !is VcpKeyParseResult.Success) {
            vcpClient = null
            vcpClientPem = null
            vcpClientVin = null
            return null
        }
        return TeslaVcpSessionClient(parsed.key, vin).also {
            vcpClient = it
            vcpClientPem = pem
            vcpClientVin = vin
        }
    }

    /** 연결 설정 삭제: 비밀값·캐시·연결 정보를 모두 지운다. 주차 스냅샷은 유지. */
    @Synchronized
    fun clearConfiguration() {
        prefs.clearTeslaConfig()
        secureStore.clearAll()
        fileStore.clearCachedVehicleData()
        vcpClient = null
        vcpClientPem = null
        vcpClientVin = null
    }

    fun loadParkingSnapshot(): ParkingSnapshot? = fileStore.loadParkingSnapshot()

    /** v1.4.0 ⑥: 마지막 주차 스냅샷에 한 줄 주차 메모를 저장한다. 스냅샷이 없으면 null. */
    fun saveParkingNote(note: String): ParkingSnapshot? {
        val existing = fileStore.loadParkingSnapshot() ?: return null
        val updated = existing.copy(note = ParkingSnapshot.sanitizeNote(note))
        fileStore.saveParkingSnapshot(updated)
        return updated
    }

    /** 차량 목록 조회(예외: [TeslaApiException]). */
    fun listVehicles(): List<TeslaVehicleSummary> = withAuthRetry { access ->
        http.getVehicles(prefs.teslaRegionKey.let { TeslaRegion.fromKey(it).apiBaseUrl }, access)
    }

    /**
     * 연결 상태 즉시 조회: 토큰 갱신(필요 시) → 차량 목록 → 온라인이면 vehicle_data.
     * 차량이 절전 상태이면 깨우지 않고 생략한다.
     */
    fun checkConnection(): TeslaConnectionCheck {
        return try {
            withAuthRetry { access ->
                val base = currentBaseUrl()
                val vehicles = http.getVehicles(base, access)
                val vehicle = resolveVehicle(vehicles)
                    ?: return@withAuthRetry TeslaConnectionCheck(
                        success = false,
                        vehicle = null,
                        data = null,
                        message = noMatchingVehicleMessage(vehicles)
                    )
                rememberVehicle(vehicle)
                if (vehicle.state.equals(STATE_ONLINE, ignoreCase = true)) {
                    val data = http.getVehicleData(base, access, vehicle.id)
                    fileStore.saveCachedVehicleData(data)
                    val name = vehicle.displayName.ifBlank { vehicle.vin.ifBlank { "차량" } }
                    val message = "연결됨 · $name (${vehicle.vin})\n" +
                        TeslaStatusFormatter.formatVehicleDataSummary(data)
                    TeslaConnectionCheck(true, vehicle, data, message)
                } else {
                    TeslaConnectionCheck(
                        success = true,
                        vehicle = vehicle,
                        data = null,
                        message = "차량이 절전(${vehicle.state.ifBlank { "알 수 없음" }}) 상태입니다. " +
                            "깨우지 않고 상태 조회를 생략했습니다."
                    )
                }
            }
        } catch (e: TeslaApiException) {
            TeslaConnectionCheck(false, null, null, "연결 실패: ${e.message}")
        } catch (e: Exception) {
            TeslaConnectionCheck(false, null, null, "연결 실패: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 차량 상태 조회.
     *
     * @param wakeIfAsleep true면 절전 상태 차량을 wake_up 후 최대 ~28초 기다려 조회한다.
     *   사용자가 직접 누른 수동 새로고침에서만 true를 쓴다(백그라운드 폴링은 항상 false — 절전 차량을 깨우지 않음).
     * @param onProgress 진행 문구 콜백(예: `차량 깨우는 중…`).
     */
    fun fetchVehicleData(
        wakeIfAsleep: Boolean,
        onProgress: ((String) -> Unit)? = null
    ): TeslaFetchResult {
        return try {
            withAuthRetry { access ->
                val base = currentBaseUrl()
                val vehicles = http.getVehicles(base, access)
                val vehicle = resolveVehicle(vehicles)
                    ?: return@withAuthRetry TeslaFetchResult.Error(noMatchingVehicleMessage(vehicles))
                rememberVehicle(vehicle)

                if (vehicle.state.equals(STATE_ONLINE, ignoreCase = true)) {
                    val data = try {
                        http.getVehicleData(base, access, vehicle.id)
                    } catch (e: TeslaApiException) {
                        if (e.httpCode == 401) throw e
                        if (wakeIfAsleep && (e.errorCode == "asleep" || e.httpCode == 408)) {
                            onProgress?.invoke(PROGRESS_WAKING)
                            return@withAuthRetry wakeAndFetch(base, access, vehicle)
                        }
                        throw e
                    }
                    fileStore.saveCachedVehicleData(data)
                    TeslaFetchResult.Online(vehicle, data)
                } else if (wakeIfAsleep) {
                    onProgress?.invoke(PROGRESS_WAKING)
                    wakeAndFetch(base, access, vehicle)
                } else {
                    TeslaFetchResult.Asleep(vehicle.state, fileStore.loadCachedVehicleData())
                }
            }
        } catch (e: TeslaApiException) {
            if (e.errorCode == "asleep" || e.httpCode == 408) {
                TeslaFetchResult.Asleep("offline", fileStore.loadCachedVehicleData())
            } else {
                TeslaFetchResult.Error(e.message ?: "테슬라 상태를 확인하지 못했습니다.")
            }
        } catch (e: Exception) {
            TeslaFetchResult.Error(e.message ?: "테슬라 상태를 확인하지 못했습니다.")
        }
    }

    /**
     * 차량 명령 전송.
     *
     * - 프록시 URL이 설정돼 있으면 명령은 그 주소로 보낸다(기존 동작).
     * - 프록시가 없고 서명 명령(`actuate_trunk` · `door_unlock` · `door_lock`)이면 저장된 가상 키 개인키(PEM)로
     *   **휴대폰에서 직접 서명**(`POST /api/1/vehicles/{vin}/signed_command`)해 보낸다. 서버·프록시 불필요.
     * - 프록시도 PEM도 없으면 실행기가 `가상 키 개인키(PEM) 또는 프록시 URL 설정이 필요해요`로 안내한다.
     *
     * 절전 차량이면 먼저 wake_up 후 온라인이 될 때까지 기다리고(폴링), 명령이 408을 돌려주면
     * 짧은 백오프 후 한 번 재시도한다. 진행 문구는 [onProgress]로 전달한다.
     */
    fun sendCommand(
        command: TeslaCommand,
        targetTempC: Double? = null,
        onProgress: (String) -> Unit = {}
    ): TeslaCommandResult {
        val proxyUrl = prefs.teslaCommandProxyUrl.trim().trimEnd('/')
        val pemSaved = hasStoredPrivateKeyPem()
        return try {
            withAuthRetry { access ->
                val base = currentBaseUrl()
                val commandBase = if (proxyUrl.isNotEmpty()) proxyUrl else base
                val gateway = object : TeslaRemoteGateway {
                    override fun resolveVehicle(): TeslaVehicleSummary? {
                        val vehicles = http.getVehicles(base, access)
                        return resolveVehicle(vehicles)?.also { rememberVehicle(it) }
                    }

                    override fun wakeUp(vehicleId: Long): String =
                        http.wakeUp(base, access, vehicleId)

                    override fun vehicleData(vehicleId: Long): TeslaVehicleData =
                        http.getVehicleData(base, access, vehicleId).also { fileStore.saveCachedVehicleData(it) }

                    override fun sendCommand(
                        identifier: String,
                        command: TeslaCommand,
                        bodyJson: String
                    ): TeslaCommandOutcome {
                        if (proxyUrl.isNotEmpty() || !command.requiresProxy) {
                            return http.sendCommand(commandBase, access, identifier, command, bodyJson)
                        }
                        return sendSignedVcsecCommand(base, access, identifier, command)
                    }
                }
                val executor = TeslaRemoteCommandExecutor(
                    gateway = gateway,
                    proxyUrl = proxyUrl,
                    directSigningAvailable = pemSaved,
                    onProgress = onProgress,
                    bodyFor = { c -> buildCommandBody(c, targetTempC) }
                )
                executor.execute(command)
            }
        } catch (e: TeslaApiException) {
            TeslaCommandResult.Error(e.message ?: "명령을 보내지 못했습니다.")
        } catch (e: Exception) {
            TeslaCommandResult.Error(e.message ?: "명령을 보내지 못했습니다.")
        }
    }

    /** v1.2.0: 저장된 가상 키 개인키(PEM)로 VCSEC 명령을 온디바이스 서명해 `/signed_command`로 보낸다. */
    private fun sendSignedVcsecCommand(
        base: String,
        accessToken: String,
        vin: String,
        command: TeslaCommand
    ): TeslaCommandOutcome {
        val vcpCommand = when (command) {
            TeslaCommand.DOOR_UNLOCK -> VcpVcsecCommand.DOOR_UNLOCK
            TeslaCommand.DOOR_LOCK -> VcpVcsecCommand.DOOR_LOCK
            TeslaCommand.TRUNK_OPEN -> VcpVcsecCommand.TRUNK_OPEN
            TeslaCommand.TRUNK_CLOSE -> VcpVcsecCommand.TRUNK_CLOSE
            TeslaCommand.FRUNK_OPEN -> VcpVcsecCommand.FRUNK_OPEN
            else -> return TeslaCommandOutcome(success = false, reason = VcpErrors.REJECTED)
        }
        val pem = secureStore.getSecret(TeslaSecureStore.KEY_VEHICLE_PRIVATE_KEY_PEM)
        if (pem.isBlank()) {
            return TeslaCommandOutcome(success = false, reason = VcpErrors.NO_KEY_OR_PROXY)
        }
        val client = vcpClientFor(pem, vin)
            ?: return TeslaCommandOutcome(success = false, reason = VcpErrors.INVALID_STORED_PEM)
        return when (val outcome = client.sendVcsecCommand(vcpCommand) { routable ->
            http.sendSignedCommand(base, accessToken, vin, routable)
        }) {
            is VcpCommandOutcome.Success -> TeslaCommandOutcome(success = true)
            VcpCommandOutcome.Asleep -> TeslaCommandOutcome(
                success = false,
                reason = "차량이 절전 상태이거나 응답하지 않습니다.",
                httpCode = 408,
                asleep = true
            )
            is VcpCommandOutcome.Failure -> TeslaCommandOutcome(success = false, reason = outcome.message)
        }
    }

    private fun buildCommandBody(command: TeslaCommand, targetTempC: Double?): String {
        return when (command) {
            TeslaCommand.SET_TEMPS -> {
                val temp = (targetTempC ?: prefs.climateTargetTemp.toDouble())
                    .coerceIn(
                        AppPreferences.TESLA_CLIMATE_MIN_TEMP.toDouble(),
                        AppPreferences.TESLA_CLIMATE_MAX_TEMP.toDouble()
                    )
                val formatted = String.format(Locale.US, "%.1f", temp)
                "{\"driver_temp\":$formatted,\"passenger_temp\":$formatted}"
            }
            else -> command.fixedBody ?: "{}"
        }
    }

    // ---------------------------------------------------------------------
    // 내부 도우미
    // ---------------------------------------------------------------------

    private inline fun <T> withAuthRetry(block: (accessToken: String) -> T): T {
        val firstAccess = getAccessToken(forceRefresh = false)
        return try {
            block(firstAccess)
        } catch (e: TeslaApiException) {
            if (e.httpCode == 401) {
                authManager.invalidateAccessToken()
                val secondAccess = getAccessToken(forceRefresh = true)
                block(secondAccess)
            } else {
                throw e
            }
        }
    }

    private fun getAccessToken(forceRefresh: Boolean): String {
        val clientId = prefs.teslaClientId
        val clientSecret = secureStore.getSecret(TeslaSecureStore.KEY_CLIENT_SECRET)
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw TeslaApiException("Client ID와 Client Secret을 저장해 주세요.")
        }
        try {
            return authManager.getAccessToken(clientId, clientSecret, forceRefresh).accessToken
        } catch (e: TeslaAuthException) {
            throw TeslaApiException(e.message ?: "토큰 갱신에 실패했습니다.", e.httpCode)
        }
    }

    private fun currentBaseUrl(): String = TeslaRegion.fromKey(prefs.teslaRegionKey).apiBaseUrl

    private fun resolveVehicle(vehicles: List<TeslaVehicleSummary>): TeslaVehicleSummary? {
        if (vehicles.isEmpty()) return null
        val vin = prefs.teslaVehicleVin
        val id = prefs.teslaVehicleId
        if (vin.isNotBlank()) {
            vehicles.firstOrNull { it.vin.equals(vin, ignoreCase = true) }?.let { return it }
        }
        if (id > 0L) {
            vehicles.firstOrNull { it.id == id }?.let { return it }
        }
        // 사용자가 VIN/ID를 지정하지 않았을 때만 첫 차량을 기본으로 사용한다.
        if (vin.isBlank() && id <= 0L) return vehicles.first()
        return null
    }

    private fun rememberVehicle(vehicle: TeslaVehicleSummary) {
        if (prefs.teslaVehicleVin.equals(vehicle.vin, ignoreCase = true) &&
            prefs.teslaVehicleId == vehicle.id &&
            prefs.teslaVehicleInput.isNotBlank()
        ) {
            return
        }
        prefs.setTeslaVehicle(vehicle.vin, vehicle.id)
    }

    private fun noMatchingVehicleMessage(vehicles: List<TeslaVehicleSummary>): String {
        return if (vehicles.isEmpty()) {
            "계정에 등록된 차량이 없습니다. Tesla 앱에서 차량 연결 상태를 확인해 주세요."
        } else {
            "입력한 차량(VIN/ID)과 일치하는 차량이 없습니다. 「차량 목록 불러오기」로 다시 선택해 주세요."
        }
    }

    private fun wakeAndFetch(
        base: String,
        accessToken: String,
        vehicle: TeslaVehicleSummary
    ): TeslaFetchResult {
        val poller = TeslaWakePoller(
            intervalMs = WAKE_POLL_INTERVAL_MS,
            maxWaitMs = WAKE_MAX_WAIT_MS
        )
        val outcome = try {
            poller.wakeAndWait(
                wake = { http.wakeUp(base, accessToken, vehicle.id) },
                stateOf = { http.getVehicles(base, accessToken).firstOrNull { it.id == vehicle.id }?.state }
            )
        } catch (e: TeslaApiException) {
            if (e.httpCode == 401) throw e
            return TeslaFetchResult.Asleep("offline", fileStore.loadCachedVehicleData())
        }
        if (!outcome.awake) {
            return TeslaFetchResult.Asleep(outcome.state, fileStore.loadCachedVehicleData())
        }
        return try {
            val data = http.getVehicleData(base, accessToken, vehicle.id)
            fileStore.saveCachedVehicleData(data)
            TeslaFetchResult.Online(vehicle.copy(state = TeslaWakePoller.STATE_ONLINE), data)
        } catch (e: TeslaApiException) {
            if (e.httpCode == 401) throw e
            if (e.errorCode == "asleep" || e.httpCode == 408) {
                TeslaFetchResult.Asleep("offline", fileStore.loadCachedVehicleData())
            } else {
                TeslaFetchResult.Error(e.message ?: "테슬라 상태를 확인하지 못했습니다.")
            }
        }
    }

    companion object {
        const val STATE_ONLINE = "online"
        const val PROGRESS_WAKING = "차량 깨우는 중…"
        private const val WAKE_POLL_INTERVAL_MS = TeslaWakePoller.DEFAULT_INTERVAL_MS
        private const val WAKE_MAX_WAIT_MS = TeslaWakePoller.DEFAULT_MAX_WAIT_MS

        @Volatile
        private var instance: TeslaRepository? = null

        fun getInstance(context: Context): TeslaRepository {
            return instance ?: synchronized(this) {
                instance ?: TeslaRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
