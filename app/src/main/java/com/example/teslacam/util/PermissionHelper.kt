package com.example.teslacam.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 런타임 권한 상태를 한 곳에서 확인한다.
 * Android 버전별로 존재하지 않거나 자동 부여되는 권한은 "허용됨/불필요"로 처리한다.
 */
object PermissionHelper {

    fun hasFineLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    fun hasCoarseLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    /** Android 10(Q) 이상에서만 별도 '항상 허용' 권한이 있다. */
    fun hasBackgroundLocation(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return hasFineLocation(context)
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 1단계에서 요청하는 위치·알림·블루투스 권한이 모두 허용됐는지. */
    fun hasStepOnePermissions(context: Context): Boolean =
        hasFineLocation(context) &&
            hasNotificationPermission(context) &&
            hasBluetoothConnectPermission(context)

    /**
     * 앱이 백그라운드(블루투스 브로드캐스트 수신)에서 자동으로 서비스를 시작하고
     * 위치를 받을 수 있는 상태인지.
     */
    fun canAutoStart(context: Context): Boolean =
        hasFineLocation(context) &&
            hasBackgroundLocation(context) &&
            hasBluetoothConnectPermission(context)
}
