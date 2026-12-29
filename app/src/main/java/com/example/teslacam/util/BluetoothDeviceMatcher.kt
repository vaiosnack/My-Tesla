package com.example.teslacam.util

import java.util.Locale

/**
 * 블루투스 자동 시작 대상 기기 판별 규칙 (순수 Kotlin, JVM 단위 테스트 대상).
 *
 * 1) 사용자가 「페어링된 기기에서 선택」으로 기기를 고른 경우(`selectedAddress`가 비어 있지 않음):
 *    MAC 주소를 대소문자 구분 없이 정확히 비교한다. 차량 블루투스 이름이 `21무7432`처럼 바뀌거나
 *    다른 기기 이름에 `Tesla`가 들어 있어도 오동작하지 않는다.
 * 2) 선택한 기기가 없으면 기존처럼 이름 키워드 부분 일치(대소문자 무관)로 폴백한다.
 *
 * BluetoothReceiver, BootReceiver, MainActivity가 모두 이 규칙 하나를 사용한다.
 */
object BluetoothDeviceMatcher {

    /**
     * ACL/프로필 연결 이벤트·연결된 기기 목록의 기기가 자동 시작 대상인지 판단한다.
     *
     * @param deviceAddress 이벤트로 받은 기기의 MAC 주소. 읽을 수 없으면 null.
     * @param deviceName 이벤트로 받은 기기의 이름. 읽을 수 없으면 null.
     * @param selectedAddress 사용자가 직접 선택한 기기의 MAC 주소(없으면 비어 있음).
     * @param keyword 선택한 기기가 없을 때 쓰는 이름 키워드(기본 "Tesla").
     */
    fun matchesTargetDevice(
        deviceAddress: String?,
        deviceName: String?,
        selectedAddress: String?,
        keyword: String?
    ): Boolean = matchesTargetDevice(
        deviceAddress = deviceAddress,
        deviceNames = listOfNotNull(deviceName),
        selectedAddress = selectedAddress,
        keyword = keyword
    )

    /**
     * v1.3.3 — 기기의 `name`과 사용자가 설정에서 바꾼 `alias`(API 30+)를 모두 후보로 받아 판별한다.
     * 선택한 MAC 주소가 있으면 이름 후보는 보지 않고 주소만 정확 비교한다(우선순위 유지).
     * 선택한 기기가 없으면 이름 후보 중 하나라도 키워드를 포함하면 일치로 본다.
     *
     * @param deviceNames 읽을 수 있는 기기 이름 후보(이름·별칭). 비어 있거나 null 항목이 섞여도 된다.
     */
    fun matchesTargetDevice(
        deviceAddress: String?,
        deviceNames: List<String?>?,
        selectedAddress: String?,
        keyword: String?
    ): Boolean {
        val selected = normalizeAddress(selectedAddress)
        if (selected.isNotEmpty()) {
            val address = normalizeAddress(deviceAddress)
            return address.isNotEmpty() && address == selected
        }
        val target = keyword?.trim().orEmpty()
        if (target.isEmpty()) return false
        return deviceNames.orEmpty().any { name ->
            name?.contains(target, ignoreCase = true) == true
        }
    }

    /** MAC 주소를 대소문자·앞뒤 공백 차이 없이 비교할 수 있게 정리한다. */
    fun normalizeAddress(address: String?): String =
        address?.trim()?.uppercase(Locale.ROOT).orEmpty()

    /** 두 MAC 주소가 같은지(대소문자 무관). 한쪽이라도 비어 있으면 false. */
    fun sameAddress(a: String?, b: String?): Boolean {
        val left = normalizeAddress(a)
        return left.isNotEmpty() && left == normalizeAddress(b)
    }

    /**
     * 화면 표시용으로 MAC 주소 일부를 가린다.
     * 예: `"A4:C1:38:AB:CD:9F"` → `"A4:C1:38:…:9F"`
     */
    fun maskAddress(address: String?): String {
        val raw = address?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val parts = raw.split(":")
        if (parts.size == 6) {
            return "${parts[0]}:${parts[1]}:${parts[2]}:…:${parts[5]}"
        }
        return if (raw.length <= 8) raw else "${raw.take(8)}…"
    }
}
