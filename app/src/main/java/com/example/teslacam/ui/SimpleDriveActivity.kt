package com.example.teslacam.ui

import android.Manifest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.example.teslacam.R
import com.example.teslacam.briefing.BriefingEngine
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.data.BoardingAlertPolicy
import com.example.teslacam.service.AutoStartSupport
import com.example.teslacam.service.MyTeslaService
import com.example.teslacam.service.TtsHelper
import com.example.teslacam.tesla.ParkingShareFormatter
import com.example.teslacam.tesla.TeslaCommand
import com.example.teslacam.tesla.TeslaCommandResult
import com.example.teslacam.tesla.TeslaFetchResult
import com.example.teslacam.tesla.TeslaFileStore
import com.example.teslacam.tesla.TeslaNotifier
import com.example.teslacam.tesla.TeslaRepository
import com.example.teslacam.tesla.TeslaVehicleData
import com.example.teslacam.util.PermissionHelper
import com.google.android.material.button.MaterialButton
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 운전 간편 화면(다크 테마).
 * 상단: 배터리 %, 주행가능거리, `타이어 ○○ / ○○ / ○○ / ○○ psi · ○°C`.
 * 2×2 대형 버튼: 알림 중지/시작 · 공조 예열 · 브리핑 · 주차 공유.
 */
class SimpleDriveActivity : AppCompatActivity() {

    private lateinit var prefs: AppPreferences
    private lateinit var tvBattery: TextView
    private lateinit var tvRange: TextView
    private lateinit var tvTires: TextView
    private lateinit var btnAlert: MaterialButton
    private lateinit var btnClimate: MaterialButton
    private lateinit var btnBriefing: MaterialButton
    private lateinit var btnShare: MaterialButton

    private val handler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var ttsHelper: TtsHelper? = null
    private var lastData: TeslaVehicleData? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (PermissionHelper.hasFineLocation(this)) {
            turnAlertOn()
        } else {
            Toast.makeText(this, R.string.toast_need_location_permission, Toast.LENGTH_SHORT).show()
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            renderAlertButton()
            renderVehicle(lastData ?: TeslaFileStore(this@SimpleDriveActivity).loadCachedVehicleData())
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContentView(R.layout.activity_simple_drive)

        prefs = AppPreferences(this)
        tvBattery = findViewById(R.id.tvSimpleBattery)
        tvRange = findViewById(R.id.tvSimpleRange)
        tvTires = findViewById(R.id.tvSimpleTires)
        btnAlert = findViewById(R.id.btnSimpleAlert)
        btnClimate = findViewById(R.id.btnSimpleClimate)
        btnBriefing = findViewById(R.id.btnSimpleBriefing)
        btnShare = findViewById(R.id.btnSimpleShare)

        btnAlert.setOnClickListener { onToggleAlert() }
        btnClimate.setOnClickListener { sendClimateOn() }
        btnBriefing.setOnClickListener { runBriefing() }
        btnShare.setOnClickListener { shareParking() }
    }

    override fun onResume() {
        super.onResume()
        renderAlertButton()
        lastData = TeslaFileStore(this).loadCachedVehicleData()
        renderVehicle(lastData)
        refreshOnline()
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        ttsHelper?.shutdown()
        ttsHelper = null
        super.onDestroy()
    }

    private fun refreshOnline() {
        if (!prefs.teslaEnabled || !TeslaRepository.getInstance(this).hasStoredCredentials()) return
        executor.execute {
            val result = try {
                TeslaRepository.getInstance(applicationContext).fetchVehicleData(wakeIfAsleep = false)
            } catch (e: Exception) {
                null
            }
            val data = when (result) {
                is TeslaFetchResult.Online -> result.data
                is TeslaFetchResult.Asleep -> result.cached
                else -> null
            }
            if (data != null) {
                lastData = data
                runOnUi { renderVehicle(data) }
            }
        }
    }

    private fun renderVehicle(data: TeslaVehicleData?) {
        tvBattery.text = data?.batteryPercent?.let { getString(R.string.simple_battery_format, it) }
            ?: getString(R.string.simple_placeholder)
        val rangeKm = data?.batteryRangeKm ?: data?.estRangeKm
        tvRange.text = rangeKm?.let { getString(R.string.simple_range_format, it.toInt().coerceAtLeast(0)) }
            ?: getString(R.string.simple_placeholder)
        val tires = data?.tirePressuresPsi?.values.orEmpty()
        val temp = data?.outsideTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "-"
        tvTires.text = if (tires.size == 4) {
            getString(
                R.string.simple_tires_temp_format,
                TireFormatter.compact(tires[0].second),
                TireFormatter.compact(tires[1].second),
                TireFormatter.compact(tires[2].second),
                TireFormatter.compact(tires[3].second),
                temp
            )
        } else {
            getString(R.string.simple_tires_temp_format, "-", "-", "-", "-", temp)
        }
    }

    private fun renderAlertButton() {
        val on = prefs.alertsEnabled
        btnAlert.setText(if (on) R.string.simple_btn_alert_stop else R.string.simple_btn_alert_start)
    }

    private fun onToggleAlert() {
        if (prefs.alertsEnabled) {
            prefs.alertsEnabled = BoardingAlertPolicy.onManualToggleToOff()
            prefs.autoStartManualStop = true
            MyTeslaService.stop(this)
            renderAlertButton()
            return
        }
        val needed = ArrayList<String>()
        if (!PermissionHelper.hasFineLocation(this)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (!PermissionHelper.hasNotificationPermission(this)) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (!PermissionHelper.hasBluetoothConnectPermission(this)) needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
            return
        }
        turnAlertOn()
    }

    private fun turnAlertOn() {
        prefs.autoStartManualStop = false
        prefs.alertsEnabled = BoardingAlertPolicy.onManualToggleToOn()
        val started = AutoStartSupport.startServiceSafely(this, source = "SimpleDriveActivity", notifyOnFailure = false)
        if (!started) {
            prefs.alertsEnabled = false
            Toast.makeText(this, R.string.toast_service_start_failed, Toast.LENGTH_SHORT).show()
        }
        renderAlertButton()
    }

    private fun sendClimateOn() {
        if (!prefs.teslaEnabled || !TeslaRepository.getInstance(this).hasStoredCredentials()) {
            Toast.makeText(this, R.string.toast_climate_need_config, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, R.string.toast_climate_sent, Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = TeslaRepository.getInstance(applicationContext).sendCommand(TeslaCommand.CLIMATE_ON, null)
            runOnUi {
                when (result) {
                    is TeslaCommandResult.Success -> Toast.makeText(this, R.string.toast_climate_sent, Toast.LENGTH_SHORT).show()
                    TeslaCommandResult.SignedCommandRequired -> AlertDialog.Builder(this)
                        .setTitle(R.string.dialog_signed_command_title)
                        .setMessage(R.string.tesla_signed_command_message)
                        .setPositiveButton(R.string.action_ok, null)
                        .show()
                    is TeslaCommandResult.Error -> Toast.makeText(
                        this,
                        getString(R.string.toast_command_failed_format, result.message),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun runBriefing() {
        Toast.makeText(this, R.string.toast_briefing_building, Toast.LENGTH_SHORT).show()
        if (prefs.alertsEnabled && MyTeslaService.requestBriefing(this)) return
        executor.execute {
            val result = BriefingEngine.build(applicationContext, prefs)
            runOnUi {
                if (!result.hasSpeech) {
                    Toast.makeText(this, R.string.toast_briefing_empty, Toast.LENGTH_SHORT).show()
                    return@runOnUi
                }
                val helper = ttsHelper ?: TtsHelper(this).also { ttsHelper = it }
                helper.speak(result.speech, queueIfNotReady = true)
                result.safetyWarning?.let { TeslaNotifier.notifySafety(this, it) }
            }
        }
    }

    private fun shareParking() {
        val snapshot = TeslaRepository.getInstance(this).loadParkingSnapshot()
        val share = ParkingShareFormatter.build(snapshot)
        if (share == null) {
            Toast.makeText(this, R.string.toast_share_no_parking, Toast.LENGTH_LONG).show()
            return
        }
        ParkingShareLauncher.share(this, share)
    }

    private fun runOnUi(block: () -> Unit) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            block()
        }
    }
}
