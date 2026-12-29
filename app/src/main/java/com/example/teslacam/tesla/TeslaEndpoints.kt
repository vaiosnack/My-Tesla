package com.example.teslacam.tesla

import java.util.Locale

/**
 * v1.1.1 `vehicle_data` 엔드포인트 선택·스코프 폴백 규칙(순수 Kotlin, JVM 단위 테스트 가능).
 *
 * Tesla Fleet API는 `vehicle_location` 스코프가 없는 토큰에 `drive_state`·`location_data`를 요청하면
 * 요청 전체를 HTTP 403(`Unauthorized missing scopes vehicle_location for vehicle data access`)으로 거절한다.
 * 그래서 기본 요청에는 앱이 쓰지 않는 `location_data`를 넣지 않고 `charge_state;climate_state;vehicle_state;drive_state`를
 * 요청한 뒤, 403 `vehicle_location`이 오면 위치 의존 섹션(`drive_state`)을 빼고
 * `charge_state;climate_state;vehicle_state`로 자동 재시도한다.
 */
object TeslaEndpoints {
    const val CHARGE_STATE = "charge_state"
    const val CLIMATE_STATE = "climate_state"
    const val VEHICLE_STATE = "vehicle_state"
    const val DRIVE_STATE = "drive_state"
    const val LOCATION_DATA = "location_data"

    /** 기본 요청: `location_data` 없이 `drive_state`까지. */
    val DEFAULT_ENDPOINTS: List<String> = listOf(CHARGE_STATE, CLIMATE_STATE, VEHICLE_STATE, DRIVE_STATE)

    /** `vehicle_location` 스코프가 없는 토큰용 폴백: 위치 의존 섹션(`drive_state`·`location_data`) 제외. */
    val WITHOUT_LOCATION_ENDPOINTS: List<String> = listOf(CHARGE_STATE, CLIMATE_STATE, VEHICLE_STATE)

    /** 세미콜론으로 연결한 원문 쿼리 값(예: `charge_state;climate_state;vehicle_state;drive_state`). */
    fun plainValue(endpoints: List<String> = DEFAULT_ENDPOINTS): String = endpoints.joinToString(";")

    /** URL 인코딩된 세미콜론(%3B)을 쓰는 `endpoints=` 쿼리 값. */
    fun encodedValue(endpoints: List<String> = DEFAULT_ENDPOINTS): String =
        plainValue(endpoints).replace(";", "%3B")

    /** 위치 스코프(`vehicle_location`)가 필요한 섹션인지. */
    fun requiresVehicleLocation(endpoint: String): Boolean =
        endpoint == LOCATION_DATA || endpoint == DRIVE_STATE

    /** 현재 목록에 위치 의존 섹션이 있어 폴백이 가능하면 축소 목록을, 아니면 null을 돌려준다. */
    fun fallbackFor(endpoints: List<String>): List<String>? =
        if (endpoints.any { requiresVehicleLocation(it) } && endpoints.toSet() != WITHOUT_LOCATION_ENDPOINTS.toSet()) {
            WITHOUT_LOCATION_ENDPOINTS
        } else {
            null
        }

    /** `vehicle_data` 요청 URL. [endpoints]가 순서대로 `endpoints=` 쿼리에 들어간다. */
    fun vehicleDataUrl(
        baseUrl: String,
        vehicleId: Long,
        endpoints: List<String> = DEFAULT_ENDPOINTS
    ): String =
        "${baseUrl.trimEnd('/')}/api/1/vehicles/$vehicleId/vehicle_data?endpoints=${encodedValue(endpoints)}"

    /**
     * HTTP 403 응답이 `vehicle_location` 스코프 부족 때문인지 판별한다.
     * 예: `{"error":"Unauthorized missing scopes vehicle_location for vehicle data access"}`.
     * 다른 403(다른 스코프 부족·권한 없음)은 false — 그대로 오류로 전달한다.
     */
    fun isMissingVehicleLocationScope(httpCode: Int, body: String?): Boolean {
        if (httpCode != 403) return false
        val lower = body.orEmpty().lowercase(Locale.ROOT)
        return lower.contains("vehicle_location") ||
            (lower.contains("missing scopes") && lower.contains("location"))
    }
}

/** HTTP 응답의 순수 표현(단위 테스트에서 네트워크 대신 주입한다). */
data class TeslaHttpResult(val code: Int, val body: String)

/**
 * `vehicle_data` 요청 실행기 — 403 `vehicle_location`이면 위치 의존 엔드포인트를 빼고 딱 한 번 재시도한다.
 * 같은 403이 반복되어도 무한 재시도하지 않고 마지막 응답을 그대로 돌려준다.
 */
object TeslaVehicleDataRequest {
    fun execute(
        initialEndpoints: List<String> = TeslaEndpoints.DEFAULT_ENDPOINTS,
        request: (endpoints: List<String>) -> TeslaHttpResult
    ): TeslaHttpResult {
        val first = request(initialEndpoints)
        if (first.code in 200..299) return first
        if (!TeslaEndpoints.isMissingVehicleLocationScope(first.code, first.body)) return first
        val fallback = TeslaEndpoints.fallbackFor(initialEndpoints) ?: return first
        return request(fallback)
    }
}
