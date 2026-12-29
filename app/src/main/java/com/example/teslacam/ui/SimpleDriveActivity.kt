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
import androidx.core.content.ContextCompat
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
import com.example.teslacam.tesla.TeslaRemoteCommandExecutor
import com.example.teslacam.tesla.TeslaRepository
import com.example.teslacam.tesla.TeslaStatusFormatter
import com.example.teslacam.tesla.TeslaVehicleData
import com.example.teslacam.util.PermissionHelper
import com.google.android.material.button.MaterialButton
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 운전 간편 화면(다크 테마).
 * 상단: 배터리 %, 주행가능거리, `실내 · 외부 · 잠금 · 센트리`, `타이어 ○○/○○/○○/○○ psi · 한도`.
 * 2×3 대형 버튼: 알림 중지/시작 · 공조 예열 · 트렁크 열기 · 트렁크 닫기 · 프렁크 열기 · 도어 잠금해제.
 * 하단 행: 브리핑 · 주차 공유.
 */
class SimpleDriveActivity : AppCompatActivity() {

    private lateinit var prefs: AppPreferences
    private lateinit var tvBattery: TextView
    private lateinit var tvRange: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvTires: TextView
    private lateinit var tvCommandStatus: TextView
    private lateinit var btnAlert: MaterialButton
    private lateinit var btnClimate: MaterialButton
    private lateinit var btnTrunkOpen: MaterialButton
    private lateinit var btnTrunkClose: MaterialButton
    private lateinit var btnFrunkOpen: MaterialButton
    private lateinit var btnDoorUnlock: MaterialButton
    private lateinit var btnBriefing: MaterialButton
    private lateinit var btnShare: MaterialButton

    private val handler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var ttsHelper: TtsHelper? = null
    private var lastData: TeslaVehicleData? = null
    private var commandBusy = false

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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_simple_drive)
        // 다크 테마 고정: 상태 표시줄·내비게이션 바 아이콘은 밝은 색, 여백은 시스템 바만큼 더한다.
        EdgeToEdgeInsets.apply(this, findViewById(R.id.simpleRoot), darkBackground = true)

        prefs = AppPreferences(this)
        tvBattery = findViewById(R.id.tvSimpleBattery)
        tvRange = findViewById(R.id.tvSimpleRange)
        tvStatus = findViewById(R.id.tvSimpleStatus)
        tvTires = findViewById(R.id.tvSimpleTires)
        tvCommandStatus = findViewById(R.id.tvSimpleCommandStatus)
        btnAlert = findViewById(R.id.btnSimpleAlert)
        btnClimate = findViewById(R.id.btnSimpleClimate)
        btnTrunkOpen = findViewById(R.id.btnSimpleTrunkOpen)
        btnTrunkClose = findViewById(R.id.btnSimpleTrunkClose)
        btnFrunkOpen = findViewById(R.id.btnSimpleFrunkOpen)
        btnDoorUnlock = findViewById(R.id.btnSimpleDoorUnlock)
        btnBriefing = findViewById(R.id.btnSimpleBriefing)
        btnShare = findViewById(R.id.btnSimpleShare)

        btnAlert.setOnClickListener { onToggleAlert() }
        btnClimate.setOnClickListener { runRemoteCommand(TeslaCommand.CLIMATE_ON) }
        btnTrunkOpen.setOnClickListener { runRemoteCommand(TeslaCommand.TRUNK_OPEN) }
        btnTrunkClose.setOnClickListener { runRemoteCommand(TeslaCommand.TRUNK_CLOSE) }
        btnFrunkOpen.setOnClickListener { runRemoteCommand(TeslaCommand.FRUNK_OPEN) }
        btnDoorUnlock.setOnClickListener { runRemoteCommand(TeslaCommand.DOOR_UNLOCK) }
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
                // 백그라운드 갱신은 절전 차량을 깨우지 않는다.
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
        lastData = data
        tvBattery.text = data?.batteryPercent?.let { getString(R.string.simple_battery_format, it) }
            ?: getString(R.string.simple_placeholder)
        val rangeKm = data?.batteryRangeKm ?: data?.estRangeKm
        tvRange.text = rangeKm?.let { getString(R.string.simple_range_format, it.toInt().coerceAtLeast(0)) }
            ?: getString(R.string.simple_placeholder)
        tvStatus.text = TeslaStatusFormatter.simpleStatusLine(data)
        tvTires.text = TeslaStatusFormatter.simpleTiresLine(data)
    }

    private fun renderAlertButton() {
        val on = prefs.alertsEnabled
        btnAlert.setText(if (on) R.string.simple_btn_alert_stop else R.string.simple_btn_alert_start)
    }

    private fun runRemoteCommand(command: TeslaCommand) {
        val repository = TeslaRepository.getInstance(this)
        if (!prefs.teslaEnabled || !repository.hasStoredCredentials()) {
            setCommandStatus(getString(R.string.simple_need_config), R.color.simple_status_error)
            return
        }
        if (commandBusy) {
            Toast.makeText(this, R.string.toast_command_busy, Toast.LENGTH_SHORT).show()
            return
        }
        commandBusy = true
        setCommandStatus(getString(R.string.command_preparing), R.color.simple_accent)
        executor.execute {
            val result = repository.sendCommand(command, null) { message ->
                runOnUi {
                    setCommandStatus(
                        message,
                        if (message == TeslaRemoteCommandExecutor.DONE_PROGRESS) R.color.simple_status_ok else R.color.simple_accent
                    )
                }
            }
            runOnUi {
                commandBusy = false
                when (result) {
                    is TeslaCommandResult.Success ->
                        setCommandStatus(TeslaRemoteCommandExecutor.DONE_PROGRESS, R.color.simple_status_ok)
                    is TeslaCommandResult.AlreadyInState ->
                        setCommandStatus(result.message, R.color.simple_status_ok)
                    TeslaCommandResult.SignedCommandRequired -> {
                        setCommandStatus(getString(R.string.tesla_signed_command_short), R.color.simple_status_error)
                        showSignedCommandDialog()
                    }
                    is TeslaCommandResult.Error ->
                        setCommandStatus(result.message, R.color.simple_status_error)
                }
                refreshOnline()
            }
        }
    }

    private fun setCommandStatus(text: String, colorRes: Int) {
        tvCommandStatus.text = text
        tvCommandStatus.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun showSignedCommandDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_signed_command_title)
            .setMessage(R.string.tesla_signed_command_message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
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
