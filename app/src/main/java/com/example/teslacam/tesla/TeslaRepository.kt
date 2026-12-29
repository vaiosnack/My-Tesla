package com.example.teslacam.tesla

import android.content.Context
import com.example.teslacam.data.AppPreferences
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

/** 원터치 공조 명령 결과. */
sealed class TeslaCommandResult {
    data class Success(val reason: String? = null) : TeslaCommandResult()
    object SignedCommandRequired : TeslaCommandResult()
    data class Error(val message: String) : TeslaCommandResult()
}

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

    /** 연결 설정 삭제: 비밀값·캐시·연결 정보를 모두 지운다. 주차 스냅샷은 유지. */
    fun clearConfiguration() {
        prefs.clearTeslaConfig()
        secureStore.clearAll()
        fileStore.clearCachedVehicleData()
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
     * 출발/주차 확인용 차량 상태 조회.
     *
     * @param wakeIfAsleep true면 절전 상태 차량을 wake_up 후 최대 ~10초 기다려 조회한다(기본 OFF 권장).
     */
    fun fetchVehicleData(wakeIfAsleep: Boolean): TeslaFetchResult {
        return try {
            withAuthRetry { access ->
                val base = currentBaseUrl()
                val vehicles = http.getVehicles(base, access)
                val vehicle = resolveVehicle(vehicles)
                    ?: return@withAuthRetry TeslaFetchResult.Error(noMatchingVehicleMessage(vehicles))
                rememberVehicle(vehicle)

                if (vehicle.state.equals(STATE_ONLINE, ignoreCase = true)) {
                    val data = http.getVehicleData(base, access, vehicle.id)
                    fileStore.saveCachedVehicleData(data)
                    TeslaFetchResult.Online(vehicle, data)
                } else if (wakeIfAsleep) {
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

    /** 원터치 공조 명령 전송. 프록시 URL이 설정돼 있으면 그 주소로 보낸다. */
    fun sendCommand(command: TeslaCommand, targetTempC: Double? = null): TeslaCommandResult {
        return try {
            val proxyUrl = prefs.teslaCommandProxyUrl.trim().trimEnd('/')
            if (proxyUrl.isNotEmpty() && !proxyUrl.startsWith("https://", ignoreCase = true)) {
                return TeslaCommandResult.Error(
                    "명령 프록시 URL은 https:// 주소여야 합니다(앱은 평문 HTTP를 허용하지 않습니다)."
                )
            }
            val commandBase = if (proxyUrl.isNotEmpty()) proxyUrl else currentBaseUrl()
            val bodyJson = when (command) {
                TeslaCommand.CLIMATE_ON, TeslaCommand.CLIMATE_OFF -> "{}"
                TeslaCommand.SET_TEMPS -> {
                    val temp = (targetTempC ?: prefs.climateTargetTemp.toDouble())
                        .coerceIn(
                            AppPreferences.TESLA_CLIMATE_MIN_TEMP.toDouble(),
                            AppPreferences.TESLA_CLIMATE_MAX_TEMP.toDouble()
                        )
                    val formatted = String.format(Locale.US, "%.1f", temp)
                    "{\"driver_temp\":$formatted,\"passenger_temp\":$formatted}"
                }
            }
            withAuthRetry { access ->
                val identifier = ensureVehicleIdentifier(access)
                    ?: return@withAuthRetry TeslaCommandResult.Error(
                        "차량 VIN/ID가 없습니다. 「차량 목록 불러오기」로 차량을 선택해 주세요."
                    )
                try {
                    val outcome = http.sendCommand(commandBase, access, identifier, command, bodyJson)
                    when {
                        outcome.signedCommandRequired -> TeslaCommandResult.SignedCommandRequired
                        outcome.success -> TeslaCommandResult.Success(outcome.reason)
                        outcome.asleep -> TeslaCommandResult.Error(
                            "차량이 절전 상태입니다. 공조 명령을 보내려면 차량이 깨어 있어야 합니다."
                        )
                        else -> TeslaCommandResult.Error(
                            outcome.reason?.takeIf { it.isNotBlank() } ?: "차량이 명령을 거부했습니다."
                        )
                    }
                } catch (e: TeslaApiException) {
                    if (e.httpCode == 408) {
                        TeslaCommandResult.Error("차량이 절전 상태입니다. 잠시 후 다시 시도해 주세요.")
                    } else {
                        throw e
                    }
                }
            }
        } catch (e: TeslaApiException) {
            TeslaCommandResult.Error(e.message ?: "명령을 보내지 못했습니다.")
        } catch (e: Exception) {
            TeslaCommandResult.Error(e.message ?: "명령을 보내지 못했습니다.")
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

    private fun ensureVehicleIdentifier(accessToken: String): String? {
        val vin = prefs.teslaVehicleVin
        if (vin.isNotBlank()) return vin
        val id = prefs.teslaVehicleId
        if (id > 0L) return id.toString()
        // 아직 차량을 고르지 않았고 계정에 차량이 1대(또는 첫 차량)라면 자동으로 해석한다.
        val vehicles = http.getVehicles(currentBaseUrl(), accessToken)
        val vehicle = resolveVehicle(vehicles) ?: return null
        rememberVehicle(vehicle)
        return vehicle.vin.ifBlank { vehicle.id.toString() }
    }

    private fun wakeAndFetch(
        base: String,
        accessToken: String,
        vehicle: TeslaVehicleSummary
    ): TeslaFetchResult {
        try {
            http.wakeUp(base, accessToken, vehicle.id)
        } catch (e: TeslaApiException) {
            if (e.errorCode != "asleep" && e.httpCode != 408) throw e
        }
        var state = "waking"
        for (attempt in 0 until WAKE_POLL_ATTEMPTS) {
            if (attempt > 0) {
                try {
                    Thread.sleep(WAKE_POLL_INTERVAL_MS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            val vehicles = http.getVehicles(base, accessToken)
            val refreshed = vehicles.firstOrNull { it.id == vehicle.id }
            if (refreshed != null) {
                state = refreshed.state
                if (state.equals(STATE_ONLINE, ignoreCase = true)) {
                    val data = http.getVehicleData(base, accessToken, vehicle.id)
                    fileStore.saveCachedVehicleData(data)
                    return TeslaFetchResult.Online(refreshed, data)
                }
            }
        }
        return TeslaFetchResult.Asleep(state, fileStore.loadCachedVehicleData())
    }

    companion object {
        const val STATE_ONLINE = "online"
        private const val WAKE_POLL_ATTEMPTS = 4
        private const val WAKE_POLL_INTERVAL_MS = 3_000L

        @Volatile
        private var instance: TeslaRepository? = null

        fun getInstance(context: Context): TeslaRepository {
            return instance ?: synchronized(this) {
                instance ?: TeslaRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
