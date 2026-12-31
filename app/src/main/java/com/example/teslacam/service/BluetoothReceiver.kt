package com.example.teslacam.service

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import com.example.teslacam.R
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.data.BoardingAlertPolicy
import com.example.teslacam.tesla.ParkingSnapshotHelper
import com.example.teslacam.tesla.TeslaParkingCheckReceiver
import com.example.teslacam.tesla.TeslaRepository
import com.example.teslacam.util.BluetoothConnectionChecker
import com.example.teslacam.util.BluetoothConnectionRules
import com.example.teslacam.util.BluetoothConnectionRules.ConnectionTransition
import com.example.teslacam.util.BluetoothDeviceMatcher
import com.example.teslacam.util.BluetoothEventDeduplicator
import com.example.teslacam.util.PermissionHelper

/**
 * 시스템 Bluetooth 연결/해제 브로드캐스트를 받아 탑승·하차를 감지한다.
 *
 * - 탑승(ACL_CONNECTED · A2DP · HEADSET 연결): 「탑승 시 알림 자동 ON」이 켜져 있으면 알림을 ON으로 바꾸고
 *   포그라운드 서비스를 시작한다. 같은 연결의 중복 이벤트는 [BluetoothEventDeduplicator]로 걸러 낸다.
 * - 하차(최종 연결 해제): 알림을 OFF로 바꾸고 서비스를 멈추고, 주차 위치를 저장한다(테슬라 연동 시 90초 뒤 차량 좌표로 보강).
 */
class BluetoothReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val profileState: Int? = if (BluetoothConnectionRules.isProfileStateAction(action)) {
            if (intent.hasExtra(BluetoothConnectionRules.EXTRA_STATE)) {
                intent.getIntExtra(BluetoothConnectionRules.EXTRA_STATE, BluetoothConnectionRules.NO_STATE)
            } else {
                null
            }
        } else {
            null
        }
        val transition = BluetoothConnectionRules.transitionFor(action, profileState) ?: return
        handleEvent(context, intent, action, transition)
    }

    private fun handleEvent(
        context: Context,
        intent: Intent,
        action: String?,
        transition: ConnectionTransition
    ) {
        val prefs = AppPreferences(context)
        if (!PermissionHelper.hasBluetoothConnectPermission(context)) {
            Log.w(TAG, "BLUETOOTH_CONNECT 권한이 없어 기기 이름을 확인할 수 없습니다.")
            return
        }

        val device = extractDevice(intent) ?: return
        val deviceAddress = BluetoothConnectionChecker.readDeviceAddress(device)
        val deviceNames = BluetoothConnectionChecker.readDeviceNames(device)
        val matched = BluetoothDeviceMatcher.matchesTargetDevice(
            deviceAddress = deviceAddress,
            deviceNames = deviceNames,
            selectedAddress = prefs.selectedBtDeviceAddress,
            keyword = prefs.btKeyword
        )
        if (!matched) return

        val key = BluetoothConnectionRules.deviceKey(deviceAddress, deviceNames.firstOrNull())
        val deduplicator = BluetoothEventDeduplicator().apply { restore(prefs.loadBtDeduplicatorSnapshot()) }
        when (transition) {
            ConnectionTransition.CONNECTED -> {
                val displayDeviceName = resolveDisplayDeviceName(deviceNames, prefs.btKeyword)
                handleConnected(context, prefs, key, deduplicator, displayDeviceName)
            }
            ConnectionTransition.DISCONNECTED -> {
                val isAclDisconnect = BluetoothConnectionRules.isAclDisconnect(action)
                if (!isAclDisconnect && BluetoothConnectionChecker.isTargetDeviceConnected(context, prefs)) {
                    Log.i(TAG, "다른 블루투스 프로필이 아직 연결되어 있어 해제 처리를 보류합니다.")
                    return
                }
                handleDisconnected(context, prefs, key, goAsync(), deduplicator)
            }
        }
    }

    private fun handleConnected(
        context: Context,
        prefs: AppPreferences,
        deviceKey: String,
        deduplicator: BluetoothEventDeduplicator,
        displayDeviceName: String
    ) {
        val now = SystemClock.elapsedRealtime()
        if (!deduplicator.shouldHandleConnect(deviceKey, now)) {
            Log.d(TAG, "중복 연결 이벤트 무시(같은 기기 짧은 시간 내 재수신)")
            return
        }
        // v1.2.5: dedupe를 통과한 매 차량 BT 연결마다(연결 → 해제 → 재연결 포함) 푸시 알림을 띄운다.
        // 알림 자동 ON/OFF·수동 중지·권한 상태와 무관하게 항상 표시한다(1회성 아님, 별도 반복 차단 없음).
        AutoStartNotifier.notifyBtConnected(context, displayDeviceName)

        // v1.2.2: 같은 연결에서 ACL/A2DP/HEADSET 이벤트가 반복돼도 수동 중지 상태를 지우지 않는다.
        // 수동 중지 해제는 실제 연결 해제(handleDisconnected)에서만 한다.
        prefs.saveBtDeduplicatorSnapshot(deduplicator.snapshot())
        TeslaParkingCheckReceiver.cancelCheck(context)

        val decision = BoardingAlertPolicy.onConnectedEvent(
            autoAlertOnBoard = prefs.autoAlertsOnBoard,
            manualStopped = prefs.autoStartManualStop,
            alreadyOn = MyTeslaService.isRunning()
        )
        if (decision.action == BoardingAlertPolicy.BoardAction.ALREADY_ON) {
            // v1.2.4: 서비스가 이미 실행 중이어도 이번 차량 BT 연결을 서비스에 전달해
            // 「운전 시작」 재무장 / 「BT 연결 시」 브리핑을 타게 한다.
            val delivered = if (PermissionHelper.canAutoStart(context)) {
                AutoStartSupport.startServiceSafely(
                    context,
                    source = "BluetoothReceiver",
                    fromBtConnect = true,
                    announceBtConnect = true
                )
            } else {
                Log.w(TAG, "차량 블루투스 연결 감지: 서비스 실행 중이지만 자동 시작 권한이 없어 재무장을 건너뛴다.")
                false
            }
            if (delivered) {
                Log.i(TAG, "차량 블루투스 연결 감지: 서비스 실행 중 — BT 연결 재무장 요청(delivered=true)")
            } else {
                // 서비스에 전달하지 못했으면 Receiver가 짧게 대신 말한다(둘 다 말하지 않도록 정확히 한쪽만).
                Log.w(TAG, "차량 블루투스 연결 감지: 서비스에 전달하지 못해 Receiver가 음성 안내를 대신한다.")
                announceBtConnectedInReceiver(context)
            }
            return
        }
        if (!decision.shouldStartService) {
            // autoAlertsOnBoard=false · manualStopped=true: 서비스는 시작하지 않지만 연결 알림·음성은 매번 낸다.
            Log.i(TAG, "차량 블루투스 연결 감지: 알림 자동 시작 대상 아님 — Receiver가 음성 안내를 대신한다.")
            announceBtConnectedInReceiver(context)
            return
        }

        if (!PermissionHelper.canAutoStart(context)) {
            Log.w(TAG, "위치/백그라운드 위치 권한이 준비되지 않아 자동 시작을 건너뛴다.")
            AutoStartNotifier.notifyMissingPermissions(context)
            announceBtConnectedInReceiver(context)
            return
        }
        // v1.2.2: 서비스 시작이 실제로 성공했을 때만 알림 스위치를 ON으로 저장한다.
        // v1.2.4: 실제 BT 연결 이벤트로 시작했음을 fromBtConnect=true로 전달한다.
        // v1.2.5: announceBtConnect=true면 서비스 TtsHelper가 연결 음성 안내를 맡는다.
        if (AutoStartSupport.startServiceSafely(
                context,
                source = "BluetoothReceiver",
                fromBtConnect = true,
                announceBtConnect = true
            )
        ) {
            prefs.alertsEnabled = BoardingAlertPolicy.alertsEnabledAfterAutoStart(true)
            Log.i(TAG, "차량 블루투스 연결 감지: 알림 ON · 서비스 시작(음성 안내는 서비스가 담당)")
        } else {
            prefs.alertsEnabled = BoardingAlertPolicy.alertsEnabledAfterAutoStart(false)
            Log.w(TAG, "차량 블루투스 연결 감지: 서비스 시작 실패 — 알림 OFF 유지 · Receiver 음성 안내 대신")
            announceBtConnectedInReceiver(context)
        }
    }

    /**
     * v1.2.5: 서비스를 시작/전달할 수 없을 때 Receiver가 직접 짧게 TTS를 초기화해 연결 안내를 말한다.
     *
     * - `goAsync()`로 브로드캐스트 수명을 잠시 연장하고, A2DP 라우팅 지연([BtConnectAnnouncePolicy.ANNOUNCE_DELAY_MS]) 뒤
     *   기존 [TtsHelper](앱 설정의 음성·속도·볼륨·미디어 스트림 그대로)로 한 문장을 말한다.
     * - 발화가 끝나거나 오류·타임아웃([BtConnectAnnouncePolicy.RECEIVER_TIMEOUT_MS])이면
     *   반드시 `shutdown()` 후 `pendingResult.finish()`를 호출해 ANR을 막는다.
     */
    private fun announceBtConnectedInReceiver(context: Context) {
        val pendingResult = try {
            goAsync()
        } catch (e: Exception) {
            Log.w(TAG, "goAsync 실패 — Receiver 음성 안내 생략", e)
            return
        }
        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        val helper = TtsHelper(appContext, object : TtsListener {
            override fun onTtsError(message: String) {
                Log.w(TAG, "차량 BT 연결 안내 TTS 오류: $message")
            }
        })
        val startedAtMs = SystemClock.elapsedRealtime()
        var speakRequested = false
        var finished = false

        lateinit var tick: Runnable
        fun finish(reason: String) {
            if (finished) return
            finished = true
            handler.removeCallbacks(tick)
            try {
                helper.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "차량 BT 연결 안내 TTS 정리 실패: ${e.javaClass.simpleName}")
            }
            try {
                pendingResult.finish()
            } catch (e: Exception) {
                Log.w(TAG, "BroadcastReceiver finish 실패: ${e.javaClass.simpleName}")
            }
            Log.i(TAG, "차량 BT 연결 안내(Receiver) 종료: $reason")
        }

        tick = Runnable {
            if (finished) return@Runnable
            val elapsedMs = SystemClock.elapsedRealtime() - startedAtMs
            if (!BtConnectAnnouncePolicy.hasTimeLeft(elapsedMs)) {
                finish("timeout")
                return@Runnable
            }
            if (!speakRequested && BtConnectAnnouncePolicy.shouldSpeakNow(elapsedMs)) {
                speakRequested = true
                val spoken = helper.speak(
                    appContext.getString(R.string.bt_connected_tts_message),
                    queueMode = TextToSpeech.QUEUE_FLUSH,
                    queueIfNotReady = true
                )
                Log.i(TAG, "차량 BT 연결 안내 TTS 요청(Receiver): started=$spoken")
            }
            if (speakRequested && !helper.hasPendingOrActiveSpeech) {
                finish("done")
                return@Runnable
            }
            handler.postDelayed(tick, BtConnectAnnouncePolicy.POLL_INTERVAL_MS)
        }
        handler.postDelayed(tick, BtConnectAnnouncePolicy.POLL_INTERVAL_MS)
    }

    private fun handleDisconnected(
        context: Context,
        prefs: AppPreferences,
        deviceKey: String,
        pendingResult: BroadcastReceiver.PendingResult? = null,
        deduplicator: BluetoothEventDeduplicator
    ) {
        val now = SystemClock.elapsedRealtime()
        if (!deduplicator.shouldHandleDisconnect(deviceKey, now)) {
            Log.d(TAG, "중복 해제 이벤트 무시(같은 기기 짧은 시간 내 재수신)")
            pendingResult?.finish()
            return
        }
        prefs.saveBtDeduplicatorSnapshot(deduplicator.snapshot())
        // 하차: 알림 OFF, 수동 중지 상태 해제(다음 탑승부터 자동 ON 재허용).
        val decision = BoardingAlertPolicy.onDisconnectedEvent()
        prefs.alertsEnabled = decision.alertsEnabled
        prefs.autoStartManualStop = decision.manualStopped
        if (MyTeslaService.isRunning()) {
            MyTeslaService.stop(context)
            Log.i(TAG, "차량 블루투스 연결 해제 감지: 알림 OFF · 서비스 중지")
        }
        handleParkingOnDisconnect(context, prefs, pendingResult)
    }

    private fun handleParkingOnDisconnect(
        context: Context,
        prefs: AppPreferences,
        pendingResult: BroadcastReceiver.PendingResult? = null
    ) {
        val wantVehicleCheck = prefs.teslaEnabled &&
            (prefs.parkingSnapshotEnabled || prefs.chargeAlertEnabled) &&
            TeslaRepository.getInstance(context).hasStoredCredentials()
        ParkingSnapshotHelper.saveOnBtDisconnect(
            context = context,
            pendingResult = pendingResult,
            vehicleCheckPending = wantVehicleCheck
        )
        if (wantVehicleCheck) {
            TeslaParkingCheckReceiver.scheduleCheck(context)
        }
    }

    private fun extractDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val TAG = "BluetoothReceiver"

        /** 연결된 기기 이름이 비어 있을 때 알림에 보여 줄 기본 이름. */
        const val DEFAULT_BT_DEVICE_NAME = "차량 블루투스"

        /**
         * v1.2.5: 알림에 보여 줄 기기 이름. 실제 연결된 기기 이름이 있으면 그것을,
         * 비어 있으면 설정의 키워드, 그것도 비어 있으면 기본 이름을 쓴다.
         */
        fun resolveDisplayDeviceName(deviceNames: List<String>, btKeyword: String): String =
            deviceNames.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: btKeyword.ifBlank { DEFAULT_BT_DEVICE_NAME }
    }
}
