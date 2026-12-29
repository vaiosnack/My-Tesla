package com.example.teslacam.data

import com.example.teslacam.service.TripHistoryCodec
import com.example.teslacam.service.TripRecord
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 백업 JSON에 담는 설정 묶음(타입별). 비밀값은 포함하지 않는다. */
data class BackupSettings(
    val booleans: Map<String, Boolean> = emptyMap(),
    val ints: Map<String, Int> = emptyMap(),
    val longs: Map<String, Long> = emptyMap(),
    val floats: Map<String, Float> = emptyMap(),
    val strings: Map<String, String> = emptyMap()
) {
    val totalCount: Int
        get() = booleans.size + ints.size + longs.size + floats.size + strings.size
}

/** 백업 파일 한 개에 담기는 전체 내용(앱 설정 + 주행 기록). */
data class BackupData(
    val exportedAtMillis: Long,
    val appVersion: String,
    val settings: BackupSettings,
    val tripRecords: List<TripRecord>
)

enum class BackupError(val userMessage: String) {
    EMPTY("백업 파일이 비어 있습니다."),
    INVALID_JSON("JSON 형식이 올바르지 않습니다."),
    INVALID_FORMAT("마이테슬라 백업 파일이 아닙니다."),
    UNSUPPORTED_VERSION("지원하지 않는 백업 형식 버전입니다."),
    INVALID_SCHEMA("백업 파일 구조가 올바르지 않습니다."),
    SECRET_KEY_FOUND("백업 파일에 비밀값(토큰·비밀번호 등)이 포함되어 있어 복원을 거부했습니다."),
    INVALID_TRIP("주행 기록 데이터가 손상되었습니다."),
    TOO_LARGE("백업 파일이 너무 큽니다.")
}

sealed class BackupDecodeResult {
    data class Success(val data: BackupData) : BackupDecodeResult()
    data class Failure(val error: BackupError) : BackupDecodeResult()
}

/**
 * 마이테슬라 설정·주행기록 JSON 백업/복원 코덱(순수 Kotlin — JVM 단위 테스트 대상).
 *
 * - **허용 목록(allowlist)** 방식으로 일반 설정만 백업에 넣는다.
 * - 테슬라 Client Secret · Refresh/Access Token은 [TeslaSecureStore]에만 있고 백업에 절대 포함되지 않는다.
 * - 복원 시 비밀값처럼 보이는 키(`*secret*`, `*token*`, `*password*`, `*api_key*`)가 파일에 있으면 거부한다.
 * - 형식·버전·타입·주행 기록 검증 중 하나라도 어긋나면 전체를 거부하고 기존 데이터를 건드리지 않는다.
 */
object BackupCodec {

    const val FORMAT_NAME = "mytesla-backup"
    const val SCHEMA_VERSION = 1
    const val MAX_BACKUP_CHARS = 2_000_000
    const val MAX_TRIPS = TripHistoryCodec.MAX_RECORDS

    /** 백업 허용 목록 — 일반 설정만. 기기별 임시 상태(마지막 브리핑 시각·수동 중지·토큰 만료 등)는 제외. */
    val BOOLEAN_KEYS = setOf(
        "auto_start_enabled",
        "alerts_enabled",
        "tesla_enabled",
        "tesla_start_briefing",
        "weather_briefing_enabled",
        "news_briefing_enabled",
        "economy_briefing_enabled",
        "ice_warning_enabled",
        "tesla_safety_check",
        "tesla_low_battery_alert",
        "tesla_parking_snapshot",
        "tesla_wake_up",
        "tesla_connection_verified"
    )

    val INT_KEYS = setOf(
        "news_briefing_count",
        "economy_briefing_count",
        "tesla_low_battery_threshold"
    )

    val LONG_KEYS = setOf<String>()

    val FLOAT_KEYS = setOf(
        "tesla_tpms_min_psi",
        "tesla_climate_temp",
        "ice_warning_threshold_c",
        "tts_speech_rate",
        "tts_pitch"
    )

    val STRING_KEYS = setOf(
        "bt_keyword",
        "bt_selected_address",
        "bt_selected_name",
        "briefing_trigger_mode",
        "tesla_region",
        "tesla_client_id",
        "tesla_vehicle_vin",
        "tesla_vehicle_input",
        "tesla_command_proxy_url",
        "tts_voice_name",
        "tts_engine_preference"
    )

    private const val GROUP_BOOLEANS = "booleans"
    private const val GROUP_INTS = "ints"
    private const val GROUP_LONGS = "longs"
    private const val GROUP_FLOATS = "floats"
    private const val GROUP_STRINGS = "strings"

    private val ALL_KNOWN_KEYS: Map<String, String> = buildMap {
        BOOLEAN_KEYS.forEach { put(it, GROUP_BOOLEANS) }
        INT_KEYS.forEach { put(it, GROUP_INTS) }
        LONG_KEYS.forEach { put(it, GROUP_LONGS) }
        FLOAT_KEYS.forEach { put(it, GROUP_FLOATS) }
        STRING_KEYS.forEach { put(it, GROUP_STRINGS) }
    }

    fun looksLikeSecretKey(key: String): Boolean {
        val k = key.trim().lowercase(Locale.ROOT)
        return k.contains("secret") || k.contains("token") || k.contains("password") ||
            k.endsWith("_api_key") || k == "apikey" || k.contains("refresh")
    }

    fun encode(
        allPrefs: Map<String, Any?>,
        trips: List<TripRecord>,
        exportedAtMillis: Long,
        appVersion: String
    ): String {
        val root = JSONObject()
        root.put("format", FORMAT_NAME)
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("exportedAtMillis", exportedAtMillis)
        root.put("appVersion", appVersion)

        val settings = JSONObject()
        val booleans = JSONObject()
        val ints = JSONObject()
        val longs = JSONObject()
        val floats = JSONObject()
        val strings = JSONObject()
        for ((key, value) in allPrefs) {
            if (value == null || looksLikeSecretKey(key)) continue
            when (ALL_KNOWN_KEYS[key]) {
                GROUP_BOOLEANS -> if (value is Boolean) booleans.put(key, value)
                GROUP_INTS -> if (value is Int) ints.put(key, value)
                GROUP_LONGS -> if (value is Long) longs.put(key, value)
                GROUP_FLOATS -> if (value is Float && value.isFinite()) floats.put(key, value.toDouble())
                GROUP_STRINGS -> if (value is String) strings.put(key, value)
            }
        }
        settings.put(GROUP_BOOLEANS, booleans)
        settings.put(GROUP_INTS, ints)
        settings.put(GROUP_LONGS, longs)
        settings.put(GROUP_FLOATS, floats)
        settings.put(GROUP_STRINGS, strings)
        root.put("settings", settings)

        val tripArray = JSONArray()
        trips.take(MAX_TRIPS).forEach { tripArray.put(it.toJson()) }
        root.put("tripHistory", tripArray)

        return root.toString()
    }

    fun decode(json: String?): BackupDecodeResult {
        val text = json?.trim()?.removePrefix("\uFEFF").orEmpty()
        if (text.isEmpty()) return BackupDecodeResult.Failure(BackupError.EMPTY)
        if (text.length > MAX_BACKUP_CHARS) return BackupDecodeResult.Failure(BackupError.TOO_LARGE)

        val root: JSONObject = try {
            JSONObject(text)
        } catch (e: Exception) {
            return BackupDecodeResult.Failure(BackupError.INVALID_JSON)
        }

        val format = if (root.has("format") && !root.isNull("format")) root.opt("format") else null
        if (format !is String || format != FORMAT_NAME) {
            return BackupDecodeResult.Failure(BackupError.INVALID_FORMAT)
        }
        val versionValue = root.opt("schemaVersion")
        if (versionValue !is Number || !isIntegral(versionValue)) {
            return BackupDecodeResult.Failure(BackupError.INVALID_SCHEMA)
        }
        if (versionValue.toInt() != SCHEMA_VERSION) {
            return BackupDecodeResult.Failure(BackupError.UNSUPPORTED_VERSION)
        }
        val exportedAt = when (val v = root.opt("exportedAtMillis")) {
            null, JSONObject.NULL -> 0L
            is Number -> v.toLong()
            else -> return BackupDecodeResult.Failure(BackupError.INVALID_SCHEMA)
        }
        val appVersion = when (val v = root.opt("appVersion")) {
            null, JSONObject.NULL -> ""
            is String -> v
            else -> return BackupDecodeResult.Failure(BackupError.INVALID_SCHEMA)
        }

        if (containsSecretKey(root)) {
            return BackupDecodeResult.Failure(BackupError.SECRET_KEY_FOUND)
        }

        val settingsObj = root.optJSONObject("settings")
            ?: return BackupDecodeResult.Failure(BackupError.INVALID_SCHEMA)
        val settingsResult = decodeSettings(settingsObj)
        if (settingsResult is SettingsDecodeResult.Failure) {
            return BackupDecodeResult.Failure(settingsResult.error)
        }
        val settings = (settingsResult as SettingsDecodeResult.Success).settings

        val tripArray = root.optJSONArray("tripHistory")
            ?: return BackupDecodeResult.Failure(BackupError.INVALID_SCHEMA)
        if (tripArray.length() > MAX_TRIPS) {
            return BackupDecodeResult.Failure(BackupError.INVALID_TRIP)
        }
        val trips = ArrayList<TripRecord>(tripArray.length())
        for (i in 0 until tripArray.length()) {
            val obj = tripArray.optJSONObject(i)
                ?: return BackupDecodeResult.Failure(BackupError.INVALID_TRIP)
            val record = TripRecord.fromJson(obj)
                ?: return BackupDecodeResult.Failure(BackupError.INVALID_TRIP)
            trips.add(record)
        }

        return BackupDecodeResult.Success(
            BackupData(
                exportedAtMillis = exportedAt,
                appVersion = appVersion,
                settings = settings,
                tripRecords = trips
            )
        )
    }

    private sealed class SettingsDecodeResult {
        data class Success(val settings: BackupSettings) : SettingsDecodeResult()
        data class Failure(val error: BackupError) : SettingsDecodeResult()
    }

    private fun decodeSettings(obj: JSONObject): SettingsDecodeResult {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val groupName = keys.next()
            if (groupName !in setOf(GROUP_BOOLEANS, GROUP_INTS, GROUP_LONGS, GROUP_FLOATS, GROUP_STRINGS)) {
                return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
            }
            if (obj.optJSONObject(groupName) == null) {
                return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
            }
        }

        val booleans = HashMap<String, Boolean>()
        val ints = HashMap<String, Int>()
        val longs = HashMap<String, Long>()
        val floats = HashMap<String, Float>()
        val strings = HashMap<String, String>()

        obj.optJSONObject(GROUP_BOOLEANS)?.let { group ->
            val it = group.keys()
            while (it.hasNext()) {
                val key = it.next()
                validateKeyGroup(key, GROUP_BOOLEANS)?.let { return SettingsDecodeResult.Failure(it) }
                if (key !in BOOLEAN_KEYS) continue
                val value = group.opt(key)
                if (value !is Boolean) return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                booleans[key] = value
            }
        }
        obj.optJSONObject(GROUP_INTS)?.let { group ->
            val it = group.keys()
            while (it.hasNext()) {
                val key = it.next()
                validateKeyGroup(key, GROUP_INTS)?.let { return SettingsDecodeResult.Failure(it) }
                if (key !in INT_KEYS) continue
                val value = group.opt(key)
                if (value !is Number || !isIntegral(value)) {
                    return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                }
                val longValue = value.toLong()
                if (longValue < Int.MIN_VALUE || longValue > Int.MAX_VALUE) {
                    return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                }
                ints[key] = longValue.toInt()
            }
        }
        obj.optJSONObject(GROUP_LONGS)?.let { group ->
            val it = group.keys()
            while (it.hasNext()) {
                val key = it.next()
                validateKeyGroup(key, GROUP_LONGS)?.let { return SettingsDecodeResult.Failure(it) }
                if (key !in LONG_KEYS) continue
                val value = group.opt(key)
                if (value !is Number || !isIntegral(value)) {
                    return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                }
                longs[key] = value.toLong()
            }
        }
        obj.optJSONObject(GROUP_FLOATS)?.let { group ->
            val it = group.keys()
            while (it.hasNext()) {
                val key = it.next()
                validateKeyGroup(key, GROUP_FLOATS)?.let { return SettingsDecodeResult.Failure(it) }
                if (key !in FLOAT_KEYS) continue
                val value = group.opt(key)
                if (value !is Number) return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                val doubleValue = value.toDouble()
                if (!doubleValue.isFinite() || doubleValue < -Float.MAX_VALUE || doubleValue > Float.MAX_VALUE) {
                    return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                }
                floats[key] = doubleValue.toFloat()
            }
        }
        obj.optJSONObject(GROUP_STRINGS)?.let { group ->
            val it = group.keys()
            while (it.hasNext()) {
                val key = it.next()
                validateKeyGroup(key, GROUP_STRINGS)?.let { return SettingsDecodeResult.Failure(it) }
                if (key !in STRING_KEYS) continue
                val value = group.opt(key)
                if (value !is String) return SettingsDecodeResult.Failure(BackupError.INVALID_SCHEMA)
                strings[key] = value
            }
        }

        return SettingsDecodeResult.Success(
            BackupSettings(
                booleans = booleans,
                ints = ints,
                longs = longs,
                floats = floats,
                strings = strings
            )
        )
    }

    private fun validateKeyGroup(key: String, group: String): BackupError? {
        val expected = ALL_KNOWN_KEYS[key] ?: return null
        return if (expected != group) BackupError.INVALID_SCHEMA else null
    }

    private fun containsSecretKey(node: JSONObject): Boolean {
        val keys = node.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (looksLikeSecretKey(key)) return true
            when (val value = node.opt(key)) {
                is JSONObject -> if (containsSecretKey(value)) return true
                is JSONArray -> {
                    for (i in 0 until value.length()) {
                        val item = value.opt(i)
                        if (item is JSONObject && containsSecretKey(item)) return true
                    }
                }
            }
        }
        return false
    }

    private fun isIntegral(number: Number): Boolean {
        val d = number.toDouble()
        if (!d.isFinite()) return false
        return d == Math.floor(d) && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()
    }
}
