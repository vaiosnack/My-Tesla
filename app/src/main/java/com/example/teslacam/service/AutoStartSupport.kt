package com.example.teslacam.service

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.os.Build
import android.util.Log

/**
 * v1.3.3 — 차량 블루투스 이벤트·재부팅·앱 열기에서 포그라운드 알림 서비스를 "크래시 없이" 시작하는 공통 경로.
 *
 * Android 12(API 31)+ 에서는 백그라운드에서 포그라운드 서비스를 시작할 때 제한이 있어
 * `ForegroundServiceStartNotAllowedException`(또는 권한 부족 시 `SecurityException`)이 던져질 수 있다.
 * 기존 `BluetoothReceiver`는 이를 로그만 남기고 삼켰는데, 이제는 [AutoStartNotifier]로
 * 사용자에게 원인과 해결 방법을 알리고, 어떤 경우에도 앱이 따라 죽지 않게 한다.
 *
 * v1.2.4 추가:
 * - [fromBtConnect]를 [MyTeslaService.start]에 전달해, 실제 차량 BT 연결 이벤트로 시작/재호출된
 *   서비스가 25초 폴백을 허용하고 이미 실행 중이어도 재무장·BT_CONNECT 트리거를 타게 한다.
 * - 서비스가 이미 실행 중인데 `fromBtConnect = true`로 다시 들어오면, 아무것도 하지 않고 빠지지 않고
 *   실행 중인 서비스에 `ACTION_START`(+extra)를 다시 전달한다.
 */
object AutoStartSupport {

    private const val TAG = "AutoStartSupport"

    /**
     * 알림 서비스를 시작한다. 이미 실행 중이면 아무 것도 하지 않고 true.
     * 단, [fromBtConnect]가 true면 이미 실행 중이어도 서비스에 차량 BT 연결 사실을 전달한다.
     *
     * @param source 로그용 호출 출처 ("BluetoothReceiver", "BootReceiver", "MainActivity" 등)
     * @param notifyOnFailure 백그라운드에서 조용히 실패하면 사용자가 이유를 모르므로 true면 안내 알림을 띄운다.
     *                        (화면이 열려 있는 MainActivity에서는 토스트로 대신 안내하도록 false를 넘긴다.)
     * @param fromBtConnect 실제 차량 BT 연결 이벤트(또는 연결 확인)로 시작한다는 표시.
     * @param announceBtConnect v1.2.5: dedupe를 통과한 실제 차량 BT 연결 이벤트(BluetoothReceiver)라서
     *                           서비스 TtsHelper로 연결 음성 안내까지 발화하라는 표시.
     * @return 시작 요청을 보냈으면 true, 실패하면 false.
     */
    fun startServiceSafely(
        context: Context,
        source: String,
        notifyOnFailure: Boolean = true,
        fromBtConnect: Boolean = false,
        announceBtConnect: Boolean = false
    ): Boolean {
        if (MyTeslaService.isRunning() && !fromBtConnect) return true
        return try {
            MyTeslaService.start(
                context,
                fromBtConnect = fromBtConnect,
                announceBtConnect = announceBtConnect
            )
            if (fromBtConnect) {
                Log.i(TAG, "포그라운드 알림 서비스 시작/BT 재무장 요청($source)")
            } else {
                Log.i(TAG, "포그라운드 알림 서비스 시작 요청($source)")
            }
            true
        } catch (e: Exception) {
            val blockedByAndroidRestriction = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            Log.w(
                TAG,
                "포그라운드 알림 서비스 시작 실패($source, " +
                    "restricted=$blockedByAndroidRestriction): ${e.javaClass.simpleName}",
                e
            )
            if (notifyOnFailure) {
                AutoStartNotifier.notifyStartFailed(context, blockedByAndroidRestriction)
            }
            false
        }
    }
}
