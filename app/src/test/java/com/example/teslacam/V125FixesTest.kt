package com.example.teslacam

import com.example.teslacam.service.AutoStartNotifier
import com.example.teslacam.service.BluetoothReceiver
import com.example.teslacam.service.BtConnectAnnouncePolicy
import com.example.teslacam.service.MyTeslaService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.2.5 회귀 테스트 — 차량 블루투스 연결 시 매번 푸시 알림 + 음성 안내.
 *
 * 1. 연결 알림은 전용 채널(bt_connected_channel)·전용 ID(2012)를 써서 권한 안내(2010)와 덮어쓰지 않는다.
 * 2. 알림에 보여 줄 기기 이름은 실제 연결 기기명 → 설정 키워드 → "차량 블루투스" 순으로 고른다.
 * 3. 음성 안내는 한 연결에서 서비스 또는 Receiver 중 한쪽만 맡고, 지연·타임아웃·브리핑 큐잉 규칙을 따른다.
 * 4. 실제 BT 연결 이벤트에서만 음성 안내 extra를 보낸다(기존 fromBtConnect extra와 분리).
 */
class V125FixesTest {

    // ------------------------------------------------------------------
    // 1. 알림 채널·ID
    // ------------------------------------------------------------------

    @Test
    fun `bt connected notification uses dedicated channel and id`() {
        assertEquals("bt_connected_channel", AutoStartNotifier.BT_CONNECTED_CHANNEL_ID)
        assertEquals(2012, AutoStartNotifier.BT_CONNECTED_NOTIFICATION_ID)
        // 권한 부족 안내(2010, auto_start_status_channel)와 서로 덮어쓰지 않는다.
        assertNotEquals(AutoStartNotifier.CHANNEL_ID, AutoStartNotifier.BT_CONNECTED_CHANNEL_ID)
        assertNotEquals(2010, AutoStartNotifier.BT_CONNECTED_NOTIFICATION_ID)
    }

    // ------------------------------------------------------------------
    // 2. 알림 표시 기기 이름
    // ------------------------------------------------------------------

    @Test
    fun `display device name prefers actual bluetooth device name`() {
        assertEquals(
            "내 Tesla",
            BluetoothReceiver.resolveDisplayDeviceName(listOf("내 Tesla", "TESLA"), "Tesla")
        )
    }

    @Test
    fun `display device name falls back to keyword then default`() {
        assertEquals(
            "Tesla",
            BluetoothReceiver.resolveDisplayDeviceName(emptyList(), "Tesla")
        )
        assertEquals(
            "Tesla",
            BluetoothReceiver.resolveDisplayDeviceName(listOf("   "), "Tesla")
        )
        assertEquals(
            "차량 블루투스",
            BluetoothReceiver.resolveDisplayDeviceName(emptyList(), "  ")
        )
        assertEquals(
            "차량 블루투스",
            BluetoothReceiver.resolveDisplayDeviceName(listOf(""), "")
        )
    }

    // ------------------------------------------------------------------
    // 3. 음성 안내 실행 주체·지연·타임아웃·브리핑 큐잉
    // ------------------------------------------------------------------

    @Test
    fun `service speaks when it can handle the connection otherwise receiver fallback speaks`() {
        // 한 연결에서 서비스와 Receiver가 둘 다 말하지 않도록 정확히 한쪽만 고른다.
        assertEquals(
            BtConnectAnnouncePolicy.Speaker.SERVICE,
            BtConnectAnnouncePolicy.speaker(serviceWillHandle = true)
        )
        assertEquals(
            BtConnectAnnouncePolicy.Speaker.RECEIVER,
            BtConnectAnnouncePolicy.speaker(serviceWillHandle = false)
        )
    }

    @Test
    fun `announcement waits briefly for a2dp audio routing`() {
        assertEquals(1_200L, BtConnectAnnouncePolicy.ANNOUNCE_DELAY_MS)
        assertFalse(BtConnectAnnouncePolicy.shouldSpeakNow(0L))
        assertFalse(BtConnectAnnouncePolicy.shouldSpeakNow(1_199L))
        assertTrue(BtConnectAnnouncePolicy.shouldSpeakNow(1_200L))
        assertTrue(BtConnectAnnouncePolicy.shouldSpeakNow(2_000L))
    }

    @Test
    fun `receiver fallback tts finishes within timeout`() {
        assertEquals(8_000L, BtConnectAnnouncePolicy.RECEIVER_TIMEOUT_MS)
        assertTrue(BtConnectAnnouncePolicy.hasTimeLeft(0L))
        assertTrue(BtConnectAnnouncePolicy.hasTimeLeft(7_999L))
        assertFalse(BtConnectAnnouncePolicy.hasTimeLeft(8_000L))
        assertFalse(BtConnectAnnouncePolicy.hasTimeLeft(8_500L))
    }

    @Test
    fun `briefing queues after the connection announcement inside the announcement window`() {
        val requestedAt = 100_000L
        assertFalse(BtConnectAnnouncePolicy.isAnnouncementWindow(0L, requestedAt))
        assertTrue(BtConnectAnnouncePolicy.isAnnouncementWindow(requestedAt, requestedAt))
        assertTrue(
            BtConnectAnnouncePolicy.isAnnouncementWindow(
                requestedAt,
                requestedAt + BtConnectAnnouncePolicy.ANNOUNCEMENT_WINDOW_MS - 1
            )
        )
        assertFalse(
            BtConnectAnnouncePolicy.isAnnouncementWindow(
                requestedAt,
                requestedAt + BtConnectAnnouncePolicy.ANNOUNCEMENT_WINDOW_MS
            )
        )
        // 시계가 뒤로 간 경우도 창 밖으로 본다.
        assertFalse(BtConnectAnnouncePolicy.isAnnouncementWindow(requestedAt, requestedAt - 1))

        assertTrue(BtConnectAnnouncePolicy.briefingShouldQueueAfterAnnouncement(true))
        assertFalse(BtConnectAnnouncePolicy.briefingShouldQueueAfterAnnouncement(false))
    }

    // ------------------------------------------------------------------
    // 4. extra 키 분리
    // ------------------------------------------------------------------

    @Test
    fun `announce extra is stable and distinct from from bt connect extra`() {
        assertEquals(
            "com.example.teslacam.extra.ANNOUNCE_BT_CONNECT",
            MyTeslaService.EXTRA_ANNOUNCE_BT_CONNECT
        )
        assertNotEquals(
            MyTeslaService.EXTRA_FROM_BT_CONNECT,
            MyTeslaService.EXTRA_ANNOUNCE_BT_CONNECT
        )
        assertNotEquals(MyTeslaService.ACTION_START, MyTeslaService.EXTRA_ANNOUNCE_BT_CONNECT)
    }
}
