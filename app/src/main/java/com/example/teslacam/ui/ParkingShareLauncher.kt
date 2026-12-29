package com.example.teslacam.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.teslacam.R
import com.example.teslacam.tesla.ParkingShareText

/**
 * v1.5.0 ⑦ — 주차 위치 텍스트를 Android 공유 시트(`ACTION_SEND`, text/plain)로 띄운다.
 * 카카오톡·문자 등 설치된 앱을 사용자가 골라 보낼 수 있다.
 */
object ParkingShareLauncher {

    fun share(context: Context, share: ParkingShareText): Boolean {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, share.subject)
            putExtra(Intent.EXTRA_TEXT, share.text)
        }
        return try {
            val chooser = Intent.createChooser(
                sendIntent,
                context.getString(R.string.share_parking_chooser_title)
            )
            context.startActivity(chooser)
            true
        } catch (e: Exception) {
            Toast.makeText(context, R.string.toast_share_no_app, Toast.LENGTH_SHORT).show()
            false
        }
    }
}
