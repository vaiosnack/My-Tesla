package com.example.teslacam.ui

import android.Manifest
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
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
import com.example.teslacam.briefing.BriefingStatusText
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.data.BoardingAlertPolicy
import com.example.teslacam.service.AutoStartSupport
import com.example.teslacam.service.MyTeslaService
import com.example.teslacam.service.TtsFeedback
import com.example.teslacam.service.TtsHelper
import com.example.teslacam.service.TtsListener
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
    private lateinit var tvBriefingPreview: TextView
    private lateinit var btnAlert: MaterialButton
    private lateinit var btnClimate: MaterialButton
    private lateinit var btnTrunkOpen: MaterialButton
    private lateinit var btnTrunkClose: MaterialButton
    private lateinit var btnFrunkOpen: MaterialButton
    private lateinit var btnDoorLock: MaterialButton
    private lateinit var btnDoorUnlock: MaterialButton
    private lateinit var btnBriefing: MaterialButton
    private lateinit var btnShare: MaterialButton

    private val handler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val briefingExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var ttsHelper: TtsHelper? = null
    private var lastData: TeslaVehicleData? = null
    private var commandBusy = false
    private var briefingRunning = false

    /** v1.2.1: TTS 준비·발화·오류 상태를 상단 상태 줄에 보여 준다. */
    private val ttsListener = object : TtsListener {
        override fun onTtsQueued() {
            runOnUi { setCommandStatus(getString(R.string.briefing_status_queued), R.color.simple_accent) }
        }

        override fun onTtsStarted() {
            runOnUi {
                val muted = ttsHelper?.isMediaVolumeZero == true
                setCommandStatus(
                    TtsFeedback.briefingStatus(getString(R.string.briefing_playing), muted),
                    if (muted) R.color.simple_status_error else R.color.simple_status_ok
                )
            }
        }

        override fun onTtsIssue(message: String) {
            runOnUi { Toast.makeText(this@SimpleDriveActivity, message, Toast.LENGTH_LONG).show() }
        }

        override fun onTtsError(message: String) {
            runOnUi { setCommandStatus(message, R.color.simple_status_error) }
        }
    }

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
        tvBriefingPreview = findViewById(R.id.tvSimpleBriefingPreview)
        btnAlert = findViewById(R.id.btnSimpleAlert)
        btnClimate = findViewById(R.id.btnSimpleClimate)
        btnTrunkOpen = findViewById(R.id.btnSimpleTrunkOpen)
        btnTrunkClose = findViewById(R.id.btnSimpleTrunkClose)
        btnFrunkOpen = findViewById(R.id.btnSimpleFrunkOpen)
        btnDoorLock = findViewById(R.id.btnSimpleDoorLock)
        btnDoorUnlock = findViewById(R.id.btnSimpleDoorUnlock)
        btnBriefing = findViewById(R.id.btnSimpleBriefing)
        btnShare = findViewById(R.id.btnSimpleShare)

        btnAlert.setOnClickListener { onToggleAlert() }
        btnClimate.setOnClickListener { runRemoteCommand(TeslaCommand.CLIMATE_ON) }
        btnTrunkOpen.setOnClickListener { runRemoteCommand(TeslaCommand.TRUNK_OPEN) }
        btnTrunkClose.setOnClickListener { runRemoteCommand(TeslaCommand.TRUNK_CLOSE) }
        btnFrunkOpen.setOnClickListener { runRemoteCommand(TeslaCommand.FRUNK_OPEN) }
        btnDoorLock.setOnClickListener { runRemoteCommand(TeslaCommand.DOOR_LOCK) }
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
        briefingExecutor.shutdownNow()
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
        // v1.2.2: 알림 스위치 값과 실제 서비스 실행 상태를 맞춘다.
        val synced = BoardingAlertPolicy.reconcileAlertsEnabled(
            alertsEnabled = prefs.alertsEnabled,
            serviceRunning = MyTeslaService.isRunning(),
            startPending = MyTeslaService.isStartPending()
        )
        if (synced != prefs.alertsEnabled) {
            prefs.alertsEnabled = synced
        }
        btnAlert.setText(if (synced) R.string.simple_btn_alert_stop else R.string.simple_btn_alert_start)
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
                // v1.2.1: 어떤 명령의 결과인지(성공·실패·이미 그 상태) 상태 줄과 토스트로 분명히 알린다.
                when (result) {
                    is TeslaCommandResult.Success -> {
                        val msg = getString(R.string.command_done_format, command.labelKo)
                        setCommandStatus(msg, R.color.simple_status_ok)
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                    is TeslaCommandResult.AlreadyInState -> {
                        setCommandStatus("${command.labelKo} — ${result.message}", R.color.simple_status_ok)
                        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
                    }
                    TeslaCommandResult.SignedCommandRequired -> {
                        setCommandStatus(getString(R.string.tesla_signed_command_short), R.color.simple_status_error)
                        showSignedCommandDialog()
                    }
                    is TeslaCommandResult.Error -> {
                        val msg = getString(R.string.command_failed_format, command.labelKo, result.message)
                        setCommandStatus(msg, R.color.simple_status_error)
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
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
            MyTeslaService.stopByUser(this)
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
        // v1.2.4: 차량 BT가 이미 연결돼 있으면 fromBtConnect=true로 알려 25초 폴백을 허용한다.
        val btConnected = com.example.teslacam.util.BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)
        val started = AutoStartSupport.startServiceSafely(
            this,
            source = "SimpleDriveActivity",
            notifyOnFailure = false,
            fromBtConnect = btConnected
        )
        prefs.alertsEnabled = BoardingAlertPolicy.alertsEnabledAfterAutoStart(started)
        if (!started) {
            Toast.makeText(this, R.string.toast_service_start_failed, Toast.LENGTH_SHORT).show()
        }
        renderAlertButton()
    }

    /**
     * v1.2.1: 수동 「브리핑」.
     * 서비스 상태·5분 쿨다운과 무관하게 화면에서 바로 실행하고, 빌드 결과·음성 엔진 상태·
     * 미디어 볼륨을 상태 줄로 보여 주며 읽을 문장을 미리보기로 표시한다.
     */
    private fun runBriefing() {
        if (briefingRunning) {
            Toast.makeText(this, R.string.toast_briefing_building, Toast.LENGTH_SHORT).show()
            return
        }
        briefingRunning = true
        showBriefingPreview(null)
        setCommandStatus(BriefingStatusText.PREPARING, R.color.simple_accent)
        Toast.makeText(this, R.string.toast_briefing_building, Toast.LENGTH_SHORT).show()
        briefingExecutor.execute {
            val result = try {
                BriefingEngine.build(applicationContext, prefs)
            } catch (e: Exception) {
                null
            }
            runOnUi {
                briefingRunning = false
                if (result == null || !result.hasSpeech) {
                    setCommandStatus(BriefingStatusText.NO_CONTENT, R.color.simple_status_error)
                    Toast.makeText(this, R.string.toast_briefing_empty, Toast.LENGTH_LONG).show()
                    return@runOnUi
                }
                showBriefingPreview(BriefingStatusText.preview(result))
                val muted = ttsHelper?.isMediaVolumeZero == true
                setCommandStatus(
                    TtsFeedback.briefingStatus(BriefingStatusText.ready(result), muted),
                    if (muted) R.color.simple_status_error else R.color.simple_accent
                )
                val helper = ttsHelper ?: TtsHelper(applicationContext, ttsListener).also { ttsHelper = it }
                helper.updateSettings(prefs.ttsSettings())
                helper.speak(
                    result.speech,
                    queueMode = TextToSpeech.QUEUE_FLUSH,
                    queueIfNotReady = true
                )
                // v1.2.4: 수동 브리핑은 lastDepartureBriefingAtMillis(자동 브리핑 30분 쿨다운)를
                // 갱신하지 않는다. 수동으로 들어 본 직후 출발해도 자동 브리핑이 정상 동작한다.
                result.safetyWarning?.let { TeslaNotifier.notifySafety(this, it) }
            }
        }
    }

    private fun showBriefingPreview(text: String?) {
        if (text.isNullOrBlank()) {
            tvBriefingPreview.text = ""
            tvBriefingPreview.visibility = View.GONE
        } else {
            tvBriefingPreview.text = getString(R.string.briefing_preview_format, text)
            tvBriefingPreview.visibility = View.VISIBLE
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
