package com.example.teslacam.util

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import com.example.teslacam.data.AppPreferences

/**
 * v1.3.3 — 블루투스 연결 상태·기기 이름 조회를 BluetoothReceiver · BootReceiver · MainActivity가
 * 모두 같은 규칙으로 쓰도록 모은 도우미.
 *
 * - 기기 이름은 `name`과 사용자가 설정에서 바꾼 `alias`(Android 11 / API 30+)를 모두 확인한다.
 *   차량 블루투스의 표시 이름이 별칭으로 바뀌어 있어도 키워드 매칭이 되도록 하기 위해서다.
 * - "지금 대상 기기가 연결되어 있는가"는 A2DP(미디어 오디오)와 HEADSET(핸즈프리) 두 프로필의
 *   연결된 기기 목록을 모두 확인한다.
 * - Android 12+ 에서는 BLUETOOTH_CONNECT 권한이 없으면 기기 정보를 읽을 수 없으므로 빈 결과/false를 돌려준다.
 */
object BluetoothConnectionChecker {

    private const val TAG = "BtConnectionChecker"

    /** A2DP(미디어) · HEADSET(통화) 프로필. 차량 오디오는 둘 다 연결된다. */
    private val AUDIO_PROFILES = intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)

    /**
     * 기기에서 읽을 수 있는 이름 후보를 중복 없이 돌려준다.
     * `name`을 먼저 넣고, API 30+에서는 `alias`(사용자가 바꾼 별칭)도 추가한다.
     */
    fun readDeviceNames(device: BluetoothDevice): List<String> {
        val names = ArrayList<String>(2)
        try {
            val name = device.name?.trim().orEmpty()
            if (name.isNotEmpty()) names.add(name)
        } catch (e: SecurityException) {
            Log.w(TAG, "블루투스 기기 이름 조회 거부", e)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val alias = device.alias?.trim().orEmpty()
                if (alias.isNotEmpty() && !names.contains(alias)) names.add(alias)
            } catch (e: SecurityException) {
                Log.w(TAG, "블루투스 기기 별칭 조회 거부", e)
            } catch (e: Exception) {
                Log.w(TAG, "블루투스 기기 별칭 조회 실패", e)
            }
        }
        return names
    }

    /** 기기의 MAC 주소. 권한이 없거나 실패하면 null. */
    fun readDeviceAddress(device: BluetoothDevice): String? = try {
        device.address
    } catch (e: SecurityException) {
        Log.w(TAG, "블루투스 기기 주소 조회 거부", e)
        null
    }

    /** 기기 하나가 선택한 MAC 주소(우선) 또는 키워드(폴백)와 일치하는지. name·alias 모두 확인. */
    fun matchesTargetDevice(
        device: BluetoothDevice,
        selectedAddress: String?,
        keyword: String?
    ): Boolean = BluetoothDeviceMatcher.matchesTargetDevice(
        deviceAddress = readDeviceAddress(device),
        deviceNames = readDeviceNames(device),
        selectedAddress = selectedAddress,
        keyword = keyword
    )

    /**
     * 지금 A2DP 또는 HEADSET 프로필에 자동 시작 대상 기기가 연결되어 있는지 확인한다.
     * BluetoothReceiver(프로필 해제 이벤트 후 다른 프로필이 아직 살아 있는지 확인),
     * BootReceiver(재부팅 후 복원), MainActivity(앱을 열 때 이미 연결되어 있는지 확인)가 공유한다.
     */
    fun isTargetDeviceConnected(context: Context, prefs: AppPreferences): Boolean {
        if (!PermissionHelper.hasBluetoothConnectPermission(context)) return false

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return false
        return try {
            val adapter = manager.adapter ?: return false
            if (!adapter.isEnabled) return false
            val selectedAddress = prefs.selectedBtDeviceAddress
            val keyword = prefs.btKeyword
            for (profile in AUDIO_PROFILES) {
                val devices = try {
                    manager.getConnectedDevices(profile)
                } catch (e: SecurityException) {
                    Log.w(TAG, "연결된 블루투스 기기 조회 거부(profile=$profile)", e)
                    emptyList()
                } catch (e: Exception) {
                    Log.w(TAG, "연결된 블루투스 기기 조회 실패(profile=$profile)", e)
                    emptyList()
                }
                if (devices.any { device -> matchesTargetDevice(device, selectedAddress, keyword) }) {
                    return true
                }
            }
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "블루투스 어댑터 상태 조회 거부", e)
            false
        } catch (e: Exception) {
            Log.w(TAG, "블루투스 연결 상태 조회 실패", e)
            false
        }
    }
}
