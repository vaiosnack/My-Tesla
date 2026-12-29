package com.example.teslacam.data

/**
 * 브리핑이 시작되는 시점(설정 화면의 「브리핑 시작」 3개 중 하나).
 *
 * - [DRIVE_START]: 차량 블루투스가 연결된 상태에서 GPS 속도가 기준 이상으로 2~3초 유지될 때(기본값).
 *   지하주차장처럼 GPS를 받지 못하면 블루투스 연결 후 25초 뒤 폴백으로 시작한다.
 * - [BT_CONNECT]: 차량 블루투스가 연결된 직후 바로 시작한다.
 * - [MANUAL]: 홈/운전 간편 화면의 「브리핑」 버튼을 눌렀을 때만 시작한다.
 */
enum class BriefingTriggerMode(val key: String, val label: String) {
    DRIVE_START("drive_start", "운전 시작"),
    BT_CONNECT("bt_connect", "BT 연결 시"),
    MANUAL("manual", "수동");

    companion object {
        val DEFAULT: BriefingTriggerMode = DRIVE_START

        fun fromKey(key: String?): BriefingTriggerMode =
            entries.firstOrNull { it.key == key } ?: DEFAULT

        fun isValidKey(key: String?): Boolean = entries.any { it.key == key }
    }
}
