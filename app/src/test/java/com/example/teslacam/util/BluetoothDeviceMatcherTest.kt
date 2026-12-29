package com.example.teslacam.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothDeviceMatcherTest {

    private val selectedMac = "A4:C1:38:AB:CD:9F"

    // ---------------------------------------------------------------------
    // 선택한 기기(MAC 주소) 우선 매칭
    // ---------------------------------------------------------------------

    @Test
    fun selectedMacMatchesExactlyIgnoringCaseAndWhitespace() {
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "A4:C1:38:AB:CD:9F",
                deviceName = "어떤 이름이든",
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "  a4:c1:38:ab:cd:9f ",
                deviceName = null,
                selectedAddress = "a4:c1:38:ab:cd:9f",
                keyword = "Tesla"
            )
        )
    }

    @Test
    fun selectedMacMatchesEvenWhenDeviceNameChangedAndLacksKeyword() {
        // 차량 블루투스 이름이 "21무7432"처럼 바뀌어도 MAC 주소가 같으면 자동 시작 대상이다.
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = selectedMac,
                deviceName = "21무7432",
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
    }

    @Test
    fun differentMacDoesNotMatchEvenIfNameContainsKeyword() {
        // 다른 기기 이름에 "Tesla"가 들어 있어도 선택한 MAC 주소가 아니면 불일치.
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceName = "Tesla Model 3",
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "A4:C1:38:AB:CD:90", // 마지막 자리만 다름
                deviceName = "Tesla",
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
    }

    @Test
    fun selectedMacWithoutReadableDeviceAddressDoesNotFallBackToKeyword() {
        // 선택한 기기가 있으면 주소를 읽을 수 없는 이벤트를 키워드로 대신 매칭하지 않는다.
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = null,
                deviceName = "Tesla Model 3",
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "  ",
                deviceName = "Tesla",
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
    }

    // ---------------------------------------------------------------------
    // 선택한 기기가 없을 때 키워드 부분 일치 폴백
    // ---------------------------------------------------------------------

    @Test
    fun fallsBackToKeywordPartialMatchWhenNoDeviceSelected() {
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceName = "Tesla Model 3",
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = null,
                deviceName = "my tesla model y",
                selectedAddress = null,
                keyword = "tesla"
            )
        )
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "AA:BB:CC:DD:EE:FF",
                deviceName = "21무7432",
                selectedAddress = "   ",
                keyword = "21무"
            )
        )
    }

    @Test
    fun keywordFallbackRejectsNonMatchingMissingNameOrBlankKeyword() {
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceName = "Galaxy Buds3",
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceName = null,
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceName = "Tesla Model 3",
                selectedAddress = "",
                keyword = "   "
            )
        )
    }

    // ---------------------------------------------------------------------
    // v1.3.3: name·alias(사용자 지정 별명) 후보 목록 매칭
    // ---------------------------------------------------------------------

    @Test
    fun aliasMatchesKeywordWhenOriginalNameDoesNot() {
        // 사용자가 블루투스 설정에서 기기 별명을 바꿔 둔 경우(alias), 원래 name에 Tesla가 없어도 매칭한다.
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceNames = listOf("Model 3", "내 Tesla"),
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
        // 원래 이름(name)만 맞아도 당연히 매칭한다.
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceNames = listOf("Tesla Model Y", "내 차"),
                selectedAddress = "",
                keyword = "tesla"
            )
        )
        // 어느 후보에도 키워드가 없으면 불일치.
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceNames = listOf("Model 3", "내 차"),
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
    }

    @Test
    fun selectedMacStillTakesPriorityOverAliasAndNameKeywords() {
        // 선택한 MAC이 있으면 별명·이름에 Tesla가 있어도 주소가 다르면 불일치.
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = "11:22:33:44:55:66",
                deviceNames = listOf("Tesla Model 3", "내 Tesla"),
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
        // 주소가 정확히 같으면 이름을 아예 못 읽어도 일치.
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = selectedMac,
                deviceNames = emptyList(),
                selectedAddress = selectedMac,
                keyword = "Tesla"
            )
        )
    }

    @Test
    fun nameListNullAndBlankEntriesAreSafelyIgnored() {
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = null,
                deviceNames = listOf(null, "  ", "Tesla"),
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = null,
                deviceNames = listOf(null, "  "),
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                deviceAddress = null,
                deviceNames = null,
                selectedAddress = "",
                keyword = "Tesla"
            )
        )
    }

    // ---------------------------------------------------------------------
    // 주소 표시·비교 헬퍼
    // ---------------------------------------------------------------------

    @Test
    fun maskAddressHidesMiddleOctets() {
        assertEquals("A4:C1:38:…:9F", BluetoothDeviceMatcher.maskAddress(selectedMac))
        assertEquals("", BluetoothDeviceMatcher.maskAddress(""))
        assertEquals("", BluetoothDeviceMatcher.maskAddress(null))
        assertEquals("ABCDEF", BluetoothDeviceMatcher.maskAddress("ABCDEF")) // 짧은 비표준 값은 그대로
        assertEquals("12345678…", BluetoothDeviceMatcher.maskAddress("1234567890ABCDEF")) // 비표준 긴 값은 앞부분만
    }

    @Test
    fun sameAddressAndNormalizeAddress() {
        assertTrue(BluetoothDeviceMatcher.sameAddress("a4:c1:38:ab:cd:9f", selectedMac))
        assertFalse(BluetoothDeviceMatcher.sameAddress("11:22:33:44:55:66", selectedMac))
        assertFalse(BluetoothDeviceMatcher.sameAddress("", ""))
        assertFalse(BluetoothDeviceMatcher.sameAddress(null, selectedMac))
        assertEquals("A4:C1:38:AB:CD:9F", BluetoothDeviceMatcher.normalizeAddress(" a4:c1:38:ab:cd:9f "))
        assertEquals("", BluetoothDeviceMatcher.normalizeAddress(null))
    }
}
