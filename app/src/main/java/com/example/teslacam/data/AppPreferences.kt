package com.example.teslacam.data

import android.content.Context
import android.content.SharedPreferences
import com.example.teslacam.service.TtsEnginePolicy
import com.example.teslacam.service.TtsSettings
import com.example.teslacam.service.TtsVoiceSelector
import com.example.teslacam.tesla.TpmsUnitMigrator
import com.example.teslacam.util.BluetoothEventDeduplicator
import java.util.Locale

/**
 * 마이테슬라 설정값(알림 스위치, 브리핑 시작 시점, 기능 ON/OFF와 기준값, 블루투스 기기, 테슬라 연결 정보)을
 * SharedPreferences에 보관한다.
 *
 * [업데이트 시 데이터 보존] SharedPreferences 이름(`teslacam_prefs`)과 기존 키 이름은 버전 간 호환을 위해
 * 바꾸지 않는다. versionCode/versionName을 근거로 값을 지우거나 clear()하는 코드를 두지 않으므로,
 * 서명이 같은 키로 덮어쓰기 업데이트하면 이전 버전의 입력값이 그대로 유지된다.
 * 비밀값(Client Secret · Refresh/Access Token)은 [com.example.teslacam.tesla.TeslaSecureStore]에만 저장한다.
 */
class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // 예전에 bar 단위로 저장된 타이어 저압 기준값을 PSI로 1회 환산한다.
        migrateTpmsUnitIfNeeded()
    }

    // ---------------------------------------------------------------------
    // 알림 스위치 · 브리핑 시작 시점
    // ---------------------------------------------------------------------

    /** 알림 스위치. 기본값 OFF. 탑승 시 자동 ON / 하차 시 자동 OFF(A설정이 켜져 있을 때). */
    var alertsEnabled: Boolean
        get() = prefs.getBoolean(KEY_ALERTS_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ALERTS_ENABLED, value).apply()
        }

    /** 탑승 시 알림 자동 ON (차량 블루투스 연결 시). 기본 true. */
    var autoAlertsOnBoard: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_START_ENABLED, value).apply()
        }

    /** 사용자가 직접 알림을 끈 상태 — 같은 블루투스 연결이 유지되는 동안 자동으로 다시 켜지 않는다. */
    var autoStartManualStop: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_MANUAL_STOP, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_START_MANUAL_STOP, value).apply()
        }

    /** 브리핑 시작 시점. 기본 「운전 시작」. */
    var briefingTriggerMode: BriefingTriggerMode
        get() = BriefingTriggerMode.fromKey(prefs.getString(KEY_BRIEFING_TRIGGER_MODE, BriefingTriggerMode.DEFAULT.key))
        set(value) {
            prefs.edit().putString(KEY_BRIEFING_TRIGGER_MODE, value.key).apply()
        }

    /** 마지막 자동 브리핑 시각(ms). 같은 출발에서 곧바로 재시작돼도 중복 브리핑하지 않는 쿨다운에 쓴다. */
    var lastDepartureBriefingAtMillis: Long
        get() = prefs.getLong(KEY_LAST_DEPARTURE_BRIEFING_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_DEPARTURE_BRIEFING_AT, value).apply()
        }

    // ---------------------------------------------------------------------
    // 기능 ON/OFF + 기준값
    // ---------------------------------------------------------------------

    /** 차량 상태 브리핑(배터리·주행가능거리·타이어·열림 경고). 기본 true. */
    var vehicleBriefingEnabled: Boolean
        get() = prefs.getBoolean(KEY_TESLA_START_BRIEFING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_START_BRIEFING, value).apply()
        }

    /** 날씨 브리핑. 기본 true. */
    var weatherBriefingEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEATHER_BRIEFING_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_WEATHER_BRIEFING_ENABLED, value).apply()
        }

    /** 최신뉴스 브리핑. 기본 true. */
    var newsBriefingEnabled: Boolean
        get() = prefs.getBoolean(KEY_NEWS_BRIEFING_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NEWS_BRIEFING_ENABLED, value).apply()
        }

    /** 최신뉴스 건수. 기본 3, 1~10. */
    var newsBriefingCount: Int
        get() = prefs.getInt(KEY_NEWS_BRIEFING_COUNT, DEFAULT_NEWS_COUNT)
            .coerceIn(MIN_NEWS_COUNT, MAX_NEWS_COUNT)
        set(value) {
            prefs.edit().putInt(KEY_NEWS_BRIEFING_COUNT, value.coerceIn(MIN_NEWS_COUNT, MAX_NEWS_COUNT)).apply()
        }

    /** 경제뉴스 브리핑. 기본 true. */
    var economyBriefingEnabled: Boolean
        get() = prefs.getBoolean(KEY_ECONOMY_BRIEFING_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ECONOMY_BRIEFING_ENABLED, value).apply()
        }

    /** 경제뉴스 건수. 기본 3, 1~10. */
    var economyBriefingCount: Int
        get() = prefs.getInt(KEY_ECONOMY_BRIEFING_COUNT, DEFAULT_NEWS_COUNT)
            .coerceIn(MIN_NEWS_COUNT, MAX_NEWS_COUNT)
        set(value) {
            prefs.edit().putInt(KEY_ECONOMY_BRIEFING_COUNT, value.coerceIn(MIN_NEWS_COUNT, MAX_NEWS_COUNT)).apply()
        }

    /** 결빙 주의 안내. 기본 true. */
    var iceWarningEnabled: Boolean
        get() = prefs.getBoolean(KEY_ICE_WARNING_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ICE_WARNING_ENABLED, value).apply()
        }

    /** 결빙 주의 기준 온도(°C). 기본 3.0, -20.0~10.0. */
    var iceWarningThresholdC: Float
        get() = prefs.getFloat(KEY_ICE_WARNING_THRESHOLD_C, DEFAULT_ICE_WARNING_THRESHOLD_C)
            .let { if (it.isFinite()) it else DEFAULT_ICE_WARNING_THRESHOLD_C }
            .coerceIn(MIN_ICE_WARNING_THRESHOLD_C, MAX_ICE_WARNING_THRESHOLD_C)
        set(value) {
            val safe = if (value.isFinite()) value else DEFAULT_ICE_WARNING_THRESHOLD_C
            prefs.edit()
                .putFloat(KEY_ICE_WARNING_THRESHOLD_C, safe.coerceIn(MIN_ICE_WARNING_THRESHOLD_C, MAX_ICE_WARNING_THRESHOLD_C))
                .apply()
        }

    /** 타이어 저압 경고. 기본 true. (기존 키 `tesla_safety_check` 유지) */
    var tpmsWarningEnabled: Boolean
        get() = prefs.getBoolean(KEY_TESLA_SAFETY_CHECK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_SAFETY_CHECK, value).apply()
        }

    /** 타이어 저압 기준(PSI). 기본 36.0, 20~60. */
    var tpmsMinPsi: Float
        get() {
            migrateTpmsUnitIfNeeded()
            val raw = runCatching {
                prefs.getFloat(KEY_TESLA_TPMS_MIN_PSI, DEFAULT_TESLA_TPMS_MIN_PSI)
            }.getOrElse { DEFAULT_TESLA_TPMS_MIN_PSI }
            return raw.coerceIn(TESLA_TPMS_MIN_PSI_FLOOR, TESLA_TPMS_MIN_PSI_CEIL)
        }
        set(value) {
            prefs.edit()
                .putFloat(KEY_TESLA_TPMS_MIN_PSI, value.coerceIn(TESLA_TPMS_MIN_PSI_FLOOR, TESLA_TPMS_MIN_PSI_CEIL))
                .putBoolean(KEY_TESLA_TPMS_UNIT_MIGRATED, true)
                .apply()
        }

    /** 충전 미연결 알림. 기본 true. */
    var chargeAlertEnabled: Boolean
        get() = prefs.getBoolean(KEY_TESLA_LOW_BATTERY_ALERT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_LOW_BATTERY_ALERT, value).apply()
        }

    /** 충전 미연결 알림 기준 배터리 %. 기본 30, 1~99. */
    var chargeAlertThresholdPercent: Int
        get() = prefs.getInt(KEY_TESLA_LOW_BATTERY_THRESHOLD, DEFAULT_TESLA_LOW_BATTERY_THRESHOLD)
            .coerceIn(1, 99)
        set(value) {
            prefs.edit().putInt(KEY_TESLA_LOW_BATTERY_THRESHOLD, value.coerceIn(1, 99)).apply()
        }

    /** 주차 스냅샷 저장(BT 해제 시). 기본 true. */
    var parkingSnapshotEnabled: Boolean
        get() = prefs.getBoolean(KEY_TESLA_PARKING_SNAPSHOT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_PARKING_SNAPSHOT, value).apply()
        }

    /** 원터치 공조 목표 온도(°C). 기본 22.0, 16.0~28.0. */
    var climateTargetTemp: Float
        get() = prefs.getFloat(KEY_TESLA_CLIMATE_TEMP, DEFAULT_TESLA_CLIMATE_TEMP)
            .coerceIn(TESLA_CLIMATE_MIN_TEMP, TESLA_CLIMATE_MAX_TEMP)
        set(value) {
            prefs.edit()
                .putFloat(KEY_TESLA_CLIMATE_TEMP, value.coerceIn(TESLA_CLIMATE_MIN_TEMP, TESLA_CLIMATE_MAX_TEMP))
                .apply()
        }

    /** 절전 상태 차량을 깨워서 조회할지. 기본 false. */
    var teslaWakeUpOnConnect: Boolean
        get() = prefs.getBoolean(KEY_TESLA_WAKE_UP, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_WAKE_UP, value).apply()
        }

    // ---------------------------------------------------------------------
    // v1.2.2: TTS(음성) 설정 — 말하기 속도 · 피치 · 음성 · 엔진
    // ---------------------------------------------------------------------

    /** 말하기 속도(0.90~1.20). 기본 0.96. */
    var ttsSpeechRate: Float
        get() = TtsVoiceSelector.clampRate(prefs.getFloat(KEY_TTS_SPEECH_RATE, TtsVoiceSelector.DEFAULT_SPEECH_RATE))
        set(value) {
            prefs.edit().putFloat(KEY_TTS_SPEECH_RATE, TtsVoiceSelector.clampRate(value)).apply()
        }

    /** 목소리 톤(피치, 0.90~1.10). 기본 1.00. */
    var ttsPitch: Float
        get() = TtsVoiceSelector.clampPitch(prefs.getFloat(KEY_TTS_PITCH, TtsVoiceSelector.DEFAULT_PITCH))
        set(value) {
            prefs.edit().putFloat(KEY_TTS_PITCH, TtsVoiceSelector.clampPitch(value)).apply()
        }

    /** 사용자가 고른 한국어 음성 이름. 빈 문자열이면 자동 선택. */
    var ttsVoiceName: String
        get() = prefs.getString(KEY_TTS_VOICE_NAME, "").orEmpty().trim()
        set(value) {
            prefs.edit().putString(KEY_TTS_VOICE_NAME, value.trim()).apply()
        }

    /** TTS 엔진 선택: ""(자동, Google 우선) / "system"(시스템 기본) / 패키지명. */
    var ttsEnginePreference: String
        get() = prefs.getString(KEY_TTS_ENGINE_PREFERENCE, TtsEnginePolicy.PREF_AUTO).orEmpty().trim()
        set(value) {
            prefs.edit().putString(KEY_TTS_ENGINE_PREFERENCE, value.trim()).apply()
        }

    fun ttsSettings(): TtsSettings = TtsSettings(
        speechRate = ttsSpeechRate,
        pitch = ttsPitch,
        voiceName = ttsVoiceName,
        enginePreference = ttsEnginePreference
    )

    fun applyTtsSettings(settings: TtsSettings) {
        val safe = settings.clamped()
        prefs.edit()
            .putFloat(KEY_TTS_SPEECH_RATE, safe.speechRate)
            .putFloat(KEY_TTS_PITCH, safe.pitch)
            .putString(KEY_TTS_VOICE_NAME, safe.voiceName)
            .putString(KEY_TTS_ENGINE_PREFERENCE, safe.enginePreference)
            .apply()
    }

    // ---------------------------------------------------------------------
    // v1.2.2: 블루투스 연결/해제 이벤트 중복 방어 상태(프로세스 재시작에도 유지)
    // ---------------------------------------------------------------------

    fun loadBtDeduplicatorSnapshot(): BluetoothEventDeduplicator.Snapshot =
        BluetoothEventDeduplicator.Snapshot(
            lastConnectKey = prefs.getString(KEY_BT_DEDUP_CONNECT_KEY, null)?.takeIf { it.isNotEmpty() },
            lastConnectAtMs = prefs.getLong(KEY_BT_DEDUP_CONNECT_AT, BluetoothEventDeduplicator.NONE),
            lastDisconnectKey = prefs.getString(KEY_BT_DEDUP_DISCONNECT_KEY, null)?.takeIf { it.isNotEmpty() },
            lastDisconnectAtMs = prefs.getLong(KEY_BT_DEDUP_DISCONNECT_AT, BluetoothEventDeduplicator.NONE)
        )

    fun saveBtDeduplicatorSnapshot(snapshot: BluetoothEventDeduplicator.Snapshot) {
        prefs.edit()
            .putString(KEY_BT_DEDUP_CONNECT_KEY, snapshot.lastConnectKey.orEmpty())
            .putLong(KEY_BT_DEDUP_CONNECT_AT, snapshot.lastConnectAtMs)
            .putString(KEY_BT_DEDUP_DISCONNECT_KEY, snapshot.lastDisconnectKey.orEmpty())
            .putLong(KEY_BT_DEDUP_DISCONNECT_AT, snapshot.lastDisconnectAtMs)
            .apply()
    }

    // ---------------------------------------------------------------------
    // 블루투스 기기
    // ---------------------------------------------------------------------

    /** 차량 블루투스 기기 이름에 포함된 글자. 기본 "Tesla". 선택한 MAC 주소가 없을 때만 쓰는 폴백. */
    var btKeyword: String
        get() = prefs.getString(KEY_BT_KEYWORD, DEFAULT_BT_KEYWORD)
            ?.trim()
            ?.ifBlank { DEFAULT_BT_KEYWORD }
            ?: DEFAULT_BT_KEYWORD
        set(value) {
            prefs.edit().putString(KEY_BT_KEYWORD, value.trim().ifBlank { DEFAULT_BT_KEYWORD }).apply()
        }

    /** 사용자가 고른 블루투스 기기의 MAC 주소(대문자). 이름 키워드보다 우선한다. */
    var selectedBtDeviceAddress: String
        get() = prefs.getString(KEY_SELECTED_BT_ADDRESS, "")?.trim()?.uppercase(Locale.ROOT).orEmpty()
        set(value) {
            prefs.edit().putString(KEY_SELECTED_BT_ADDRESS, value.trim().uppercase(Locale.ROOT)).apply()
        }

    /** 선택한 블루투스 기기의 표시 이름. */
    var selectedBtDeviceName: String
        get() = prefs.getString(KEY_SELECTED_BT_NAME, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_SELECTED_BT_NAME, value.trim()).apply()
        }

    fun clearSelectedBtDevice() {
        prefs.edit()
            .remove(KEY_SELECTED_BT_ADDRESS)
            .remove(KEY_SELECTED_BT_NAME)
            .apply()
    }

    // ---------------------------------------------------------------------
    // 테슬라 연결 설정 (비밀값은 TeslaSecureStore에 암호화 저장)
    // ---------------------------------------------------------------------

    /** 테슬라 연동 사용 여부. API 설정을 저장하면 true가 된다. */
    var teslaEnabled: Boolean
        get() = prefs.getBoolean(KEY_TESLA_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_ENABLED, value).apply()
        }

    /** 리전 키("na"/"eu"/"cn"). 기본 "na"(한국/북미). */
    var teslaRegionKey: String
        get() = prefs.getString(KEY_TESLA_REGION, "na") ?: "na"
        set(value) {
            prefs.edit().putString(KEY_TESLA_REGION, value).apply()
        }

    /** Tesla 개발자 앱 Client ID(비밀값 아님). */
    var teslaClientId: String
        get() = prefs.getString(KEY_TESLA_CLIENT_ID, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_TESLA_CLIENT_ID, value.trim()).apply()
        }

    /** 선택한 차량 VIN(17자리). 모르면 빈 문자열. */
    var teslaVehicleVin: String
        get() = prefs.getString(KEY_TESLA_VIN, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_TESLA_VIN, value.trim().uppercase(Locale.ROOT)).apply()
        }

    /** 선택한 차량의 숫자 Vehicle ID. 모르면 0. */
    var teslaVehicleId: Long
        get() = prefs.getLong(KEY_TESLA_VEHICLE_ID, 0L)
        set(value) {
            prefs.edit().putLong(KEY_TESLA_VEHICLE_ID, value).apply()
        }

    /** 화면 입력칸에 보여 줄 차량 VIN 또는 Vehicle ID 문자열. */
    var teslaVehicleInput: String
        get() = prefs.getString(KEY_TESLA_VEHICLE_INPUT, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_TESLA_VEHICLE_INPUT, value.trim()).apply()
        }

    /** 차량 명령 프록시 Base URL(선택). */
    var teslaCommandProxyUrl: String
        get() = prefs.getString(KEY_TESLA_COMMAND_PROXY_URL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_TESLA_COMMAND_PROXY_URL, value.trim()).apply()
        }

    /** 마지막 연결 테스트가 성공했는지(값이 자동 유지되는 연결 상태 표시용). 설정을 바꾸면 다시 false가 된다. */
    var teslaConnectionVerified: Boolean
        get() = prefs.getBoolean(KEY_TESLA_CONNECTION_VERIFIED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TESLA_CONNECTION_VERIFIED, value).apply()
        }

    /** 캐시한 access token 만료 시각(ms). 비밀값 자체는 TeslaSecureStore에 있다. */
    var teslaAccessTokenExpiresAt: Long
        get() = prefs.getLong(KEY_TESLA_ACCESS_TOKEN_EXPIRES_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_TESLA_ACCESS_TOKEN_EXPIRES_AT, value).apply()
        }

    /** 차량 목록에서 선택한 차량의 VIN·ID를 저장하고 입력칸 표시값도 맞춘다. */
    fun setTeslaVehicle(vin: String, id: Long) {
        val cleanVin = vin.trim().uppercase(Locale.ROOT)
        val input = when {
            cleanVin.isNotBlank() -> cleanVin
            id > 0L -> id.toString()
            else -> ""
        }
        prefs.edit()
            .putString(KEY_TESLA_VIN, cleanVin)
            .putLong(KEY_TESLA_VEHICLE_ID, id)
            .putString(KEY_TESLA_VEHICLE_INPUT, input)
            .apply()
    }

    /** 사용자가 입력한 차량 VIN 또는 Vehicle ID를 해석해 저장한다. */
    fun applyTeslaVehicleInput(input: String) {
        val trimmed = input.trim()
        val looksLikeVin = trimmed.length == 17 &&
            trimmed.all { it.isLetterOrDigit() } &&
            !trimmed.all { it.isDigit() }
        val cleanVin = if (looksLikeVin) trimmed.uppercase(Locale.ROOT) else ""
        val numericId = if (!looksLikeVin && trimmed.isNotEmpty() && trimmed.all { it.isDigit() }) {
            trimmed.toLongOrNull() ?: 0L
        } else {
            0L
        }
        prefs.edit()
            .putString(KEY_TESLA_VEHICLE_INPUT, trimmed)
            .putString(KEY_TESLA_VIN, cleanVin)
            .putLong(KEY_TESLA_VEHICLE_ID, numericId)
            .apply()
    }

    /** 테슬라 연결 설정(비밀값 제외)을 지우고 연동을 끈다. 기능 토글·기준값은 유지. */
    fun clearTeslaConfig() {
        prefs.edit()
            .putBoolean(KEY_TESLA_ENABLED, false)
            .remove(KEY_TESLA_CLIENT_ID)
            .remove(KEY_TESLA_VIN)
            .remove(KEY_TESLA_VEHICLE_ID)
            .remove(KEY_TESLA_VEHICLE_INPUT)
            .remove(KEY_TESLA_COMMAND_PROXY_URL)
            .remove(KEY_TESLA_ACCESS_TOKEN_EXPIRES_AT)
            .putBoolean(KEY_TESLA_CONNECTION_VERIFIED, false)
            .apply()
    }

    /**
     * 예전에 bar 단위로 저장된 타이어 저압 기준값을 PSI로 1회 환산한다.
     */
    private fun migrateTpmsUnitIfNeeded() {
        if (prefs.getBoolean(KEY_TESLA_TPMS_UNIT_MIGRATED, false)) return
        val editor = prefs.edit()
        val storedPsiKey = runCatching {
            if (prefs.contains(KEY_TESLA_TPMS_MIN_PSI)) prefs.getFloat(KEY_TESLA_TPMS_MIN_PSI, -1f) else -1f
        }.getOrElse { -1f }
        val legacyBarKey = runCatching {
            if (prefs.contains(KEY_TESLA_TPMS_MIN_BAR_LEGACY)) prefs.getFloat(KEY_TESLA_TPMS_MIN_BAR_LEGACY, -1f) else -1f
        }.getOrElse { -1f }
        val source = when {
            legacyBarKey > 0f && TpmsUnitMigrator.looksLikeBar(legacyBarKey) -> legacyBarKey
            storedPsiKey > 0f -> storedPsiKey
            else -> null
        }
        val migrated = TpmsUnitMigrator.migrateToPsi(source)
        if (migrated != null) {
            editor.putFloat(KEY_TESLA_TPMS_MIN_PSI, migrated)
            if (legacyBarKey > 0f) editor.remove(KEY_TESLA_TPMS_MIN_BAR_LEGACY)
        }
        editor.putBoolean(KEY_TESLA_TPMS_UNIT_MIGRATED, true)
        editor.apply()
    }

    // ---------------------------------------------------------------------
    // 백업/복원
    // ---------------------------------------------------------------------

    /** 백업 코덱이 허용 목록·타입으로 걸러 저장하도록 SharedPreferences 전체 스냅샷을 돌려준다. */
    fun snapshotAllForBackup(): Map<String, Any?> = prefs.all.toMap()

    /** 백업에서 복원한 일반 설정만 적용한다(허용 목록 밖 · 비밀값 키는 절대 쓰지 않는다). */
    fun applyBackupSettings(settings: BackupSettings) {
        val editor = prefs.edit()
        settings.booleans.forEach { (key, value) ->
            if (key in BackupCodec.BOOLEAN_KEYS) editor.putBoolean(key, value)
        }
        settings.ints.forEach { (key, value) ->
            if (key in BackupCodec.INT_KEYS) editor.putInt(key, value)
        }
        settings.longs.forEach { (key, value) ->
            if (key in BackupCodec.LONG_KEYS) editor.putLong(key, value)
        }
        settings.floats.forEach { (key, value) ->
            if (key in BackupCodec.FLOAT_KEYS) editor.putFloat(key, value)
        }
        settings.strings.forEach { (key, value) ->
            if (key in BackupCodec.STRING_KEYS) editor.putString(key, value)
        }
        if (settings.floats.containsKey("tesla_tpms_min_psi")) {
            editor.putBoolean(KEY_TESLA_TPMS_UNIT_MIGRATED, true)
        }
        if (settings.booleans.containsKey("auto_start_enabled")) {
            editor.putBoolean(KEY_AUTO_START_MANUAL_STOP, false)
        }
        editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "teslacam_prefs"

        private const val KEY_ALERTS_ENABLED = "alerts_enabled"
        private const val KEY_AUTO_START_ENABLED = "auto_start_enabled"
        private const val KEY_AUTO_START_MANUAL_STOP = "auto_start_manual_stop"
        private const val KEY_BRIEFING_TRIGGER_MODE = "briefing_trigger_mode"
        private const val KEY_BT_KEYWORD = "bt_keyword"
        private const val KEY_SELECTED_BT_ADDRESS = "bt_selected_address"
        private const val KEY_SELECTED_BT_NAME = "bt_selected_name"

        private const val KEY_TESLA_ENABLED = "tesla_enabled"
        private const val KEY_TESLA_REGION = "tesla_region"
        private const val KEY_TESLA_CLIENT_ID = "tesla_client_id"
        private const val KEY_TESLA_VIN = "tesla_vehicle_vin"
        private const val KEY_TESLA_VEHICLE_ID = "tesla_vehicle_id"
        private const val KEY_TESLA_VEHICLE_INPUT = "tesla_vehicle_input"
        private const val KEY_TESLA_COMMAND_PROXY_URL = "tesla_command_proxy_url"
        private const val KEY_TESLA_CONNECTION_VERIFIED = "tesla_connection_verified"
        private const val KEY_TESLA_ACCESS_TOKEN_EXPIRES_AT = "tesla_access_token_expires_at"
        private const val KEY_TESLA_START_BRIEFING = "tesla_start_briefing"
        private const val KEY_TESLA_WAKE_UP = "tesla_wake_up"
        private const val KEY_TESLA_SAFETY_CHECK = "tesla_safety_check"
        private const val KEY_TESLA_TPMS_MIN_PSI = "tesla_tpms_min_psi"
        private const val KEY_TESLA_TPMS_MIN_BAR_LEGACY = "tesla_tpms_min_bar"
        private const val KEY_TESLA_TPMS_UNIT_MIGRATED = "tesla_tpms_unit_migrated_v141"
        private const val KEY_TESLA_LOW_BATTERY_ALERT = "tesla_low_battery_alert"
        private const val KEY_TESLA_LOW_BATTERY_THRESHOLD = "tesla_low_battery_threshold"
        private const val KEY_TESLA_PARKING_SNAPSHOT = "tesla_parking_snapshot"
        private const val KEY_TESLA_CLIMATE_TEMP = "tesla_climate_temp"

        private const val KEY_WEATHER_BRIEFING_ENABLED = "weather_briefing_enabled"
        private const val KEY_NEWS_BRIEFING_ENABLED = "news_briefing_enabled"
        private const val KEY_NEWS_BRIEFING_COUNT = "news_briefing_count"
        private const val KEY_ECONOMY_BRIEFING_ENABLED = "economy_briefing_enabled"
        private const val KEY_ECONOMY_BRIEFING_COUNT = "economy_briefing_count"
        private const val KEY_ICE_WARNING_ENABLED = "ice_warning_enabled"
        private const val KEY_ICE_WARNING_THRESHOLD_C = "ice_warning_threshold_c"
        private const val KEY_LAST_DEPARTURE_BRIEFING_AT = "last_departure_briefing_at"
        private const val KEY_TTS_SPEECH_RATE = "tts_speech_rate"
        private const val KEY_TTS_PITCH = "tts_pitch"
        private const val KEY_TTS_VOICE_NAME = "tts_voice_name"
        private const val KEY_TTS_ENGINE_PREFERENCE = "tts_engine_preference"
        private const val KEY_BT_DEDUP_CONNECT_KEY = "bt_dedup_connect_key"
        private const val KEY_BT_DEDUP_CONNECT_AT = "bt_dedup_connect_at"
        private const val KEY_BT_DEDUP_DISCONNECT_KEY = "bt_dedup_disconnect_key"
        private const val KEY_BT_DEDUP_DISCONNECT_AT = "bt_dedup_disconnect_at"

        const val DEFAULT_ICE_WARNING_THRESHOLD_C = 3.0f
        const val MIN_ICE_WARNING_THRESHOLD_C = -20.0f
        const val MAX_ICE_WARNING_THRESHOLD_C = 10.0f

        const val DEFAULT_NEWS_COUNT = 3
        const val MIN_NEWS_COUNT = 1
        const val MAX_NEWS_COUNT = 10

        const val DEFAULT_TESLA_TPMS_MIN_PSI = TpmsUnitMigrator.DEFAULT_MIN_PSI
        const val TESLA_TPMS_MIN_PSI_FLOOR = 20.0f
        const val TESLA_TPMS_MIN_PSI_CEIL = 60.0f
        const val DEFAULT_TESLA_LOW_BATTERY_THRESHOLD = 30
        const val DEFAULT_TESLA_CLIMATE_TEMP = 22.0f
        const val TESLA_CLIMATE_MIN_TEMP = 16.0f
        const val TESLA_CLIMATE_MAX_TEMP = 28.0f

        const val DEFAULT_BT_KEYWORD = "Tesla"
    }
}
