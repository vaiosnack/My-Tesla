package com.example.teslacam.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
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
import com.example.teslacam.data.BackupApplyResult
import com.example.teslacam.data.BackupDecodeResult
import com.example.teslacam.data.BackupManager
import com.example.teslacam.data.BoardingAlertPolicy
import com.example.teslacam.data.BriefingTriggerMode
import com.example.teslacam.data.SettingsValidator
import com.example.teslacam.service.AutoStartSupport
import com.example.teslacam.service.MyTeslaService
import com.example.teslacam.service.TripHistoryStore
import com.example.teslacam.service.TripRecord
import com.example.teslacam.service.TripTracker
import com.example.teslacam.service.TtsHelper
import com.example.teslacam.tesla.ParkingShareFormatter
import com.example.teslacam.tesla.ParkingSnapshot
import com.example.teslacam.tesla.TeslaCommand
import com.example.teslacam.tesla.TeslaCommandResult
import com.example.teslacam.tesla.TeslaFileStore
import com.example.teslacam.tesla.TeslaRegion
import com.example.teslacam.tesla.TeslaRepository
import com.example.teslacam.tesla.TeslaSecureStore
import com.example.teslacam.tesla.TeslaVehicleData
import com.example.teslacam.util.BluetoothConnectionChecker
import com.example.teslacam.util.BluetoothDeviceMatcher
import com.example.teslacam.util.PermissionHelper
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 마이테슬라 메인 화면 — 하단 탭 3개(홈 / 설정 / 기록).
 *
 * - 홈: 온라인/오프라인 배지, 알림 스위치(기본 OFF), 차량 카드(실외 온도·배터리·주행가능거리·타이어),
 *   빠른 버튼(공조 예열·브리핑·주차 공유), 마지막 주차 위치 카드, 운전 간편 화면 진입.
 * - 설정: 차량 블루투스 선택, 브리핑 시작 시점 3개, 기능 ON/OFF + 기준값, 저장, 테슬라 API 설정 팝업.
 * - 기록: 최근 주행 요약 목록, 백업/복원(SAF, JSON 1개, 비밀값 제외).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: AppPreferences
    private lateinit var repository: TeslaRepository
    private lateinit var backupManager: BackupManager
    private lateinit var tripStore: TripHistoryStore
    private lateinit var fileStore: TeslaFileStore

    // 탭
    private lateinit var homeScroll: View
    private lateinit var settingsScroll: View
    private lateinit var recordsScroll: View

    // 홈
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvAlertState: TextView
    private lateinit var switchAlert: MaterialSwitch
    private lateinit var tvVehicleName: TextView
    private lateinit var tvOutsideTemp: TextView
    private lateinit var tvBatteryPercent: TextView
    private lateinit var tvRangeKm: TextView
    private lateinit var batteryBar: LinearProgressIndicator
    private lateinit var tvTires: TextView
    private lateinit var btnClimate: MaterialButton
    private lateinit var btnBriefing: MaterialButton
    private lateinit var btnShareParking: MaterialButton
    private lateinit var tvParkingLocation: TextView
    private lateinit var tvParkingMeta: TextView
    private lateinit var btnOpenMap: MaterialButton
    private lateinit var btnSimpleDrive: MaterialButton

    // 설정
    private lateinit var tvBtDevice: TextView
    private lateinit var btnSelectBt: MaterialButton
    private lateinit var toggleBriefing: MaterialButtonToggleGroup
    private lateinit var switchAutoAlert: MaterialSwitch
    private lateinit var switchVehicleBriefing: MaterialSwitch
    private lateinit var switchWeather: MaterialSwitch
    private lateinit var switchNews: MaterialSwitch
    private lateinit var switchEconomy: MaterialSwitch
    private lateinit var switchIce: MaterialSwitch
    private lateinit var switchTpms: MaterialSwitch
    private lateinit var switchCharge: MaterialSwitch
    private lateinit var tilNewsCount: TextInputLayout
    private lateinit var etNewsCount: TextInputEditText
    private lateinit var tilEconomyCount: TextInputLayout
    private lateinit var etEconomyCount: TextInputEditText
    private lateinit var tilIceThreshold: TextInputLayout
    private lateinit var etIceThreshold: TextInputEditText
    private lateinit var tilTpmsPsi: TextInputLayout
    private lateinit var etTpmsPsi: TextInputEditText
    private lateinit var tilChargeThreshold: TextInputLayout
    private lateinit var etChargeThreshold: TextInputEditText
    private lateinit var btnSaveSettings: MaterialButton
    private lateinit var btnTeslaApi: MaterialButton

    // 기록
    private lateinit var tvRecordsEmpty: TextView
    private lateinit var recordsContainer: LinearLayout
    private lateinit var btnBackup: MaterialButton
    private lateinit var btnRestore: MaterialButton

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var ttsHelper: TtsHelper? = null
    private var online = false
    private var pendingAlertOnAfterPermission = false
    private var suppressSwitchCallback = false
    private var tickCount = 0

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA)
    private val shortTimeFormat = SimpleDateFormat("M/d HH:mm", Locale.KOREA)
    private val backupTimeFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    private val refreshRunnable = object : Runnable {
        override fun run() {
            renderAlertState()
            tickCount++
            if (tickCount % 30 == 0) refreshVehicleOnline()
            handler.postDelayed(this, 1_000L)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (pendingAlertOnAfterPermission) {
            pendingAlertOnAfterPermission = false
            if (PermissionHelper.hasFineLocation(this)) {
                turnAlertOn()
            } else {
                Toast.makeText(this, R.string.toast_need_location_permission, Toast.LENGTH_SHORT).show()
            }
            renderAlertState()
        }
    }

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showPairedDevicePicker() else Toast.makeText(this, R.string.settings_bt_permission_needed, Toast.LENGTH_SHORT).show()
    }

    private val backupExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) writeBackupTo(uri)
    }

    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) readBackupFrom(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContentView(R.layout.activity_main)

        prefs = AppPreferences(this)
        repository = TeslaRepository.getInstance(applicationContext)
        backupManager = BackupManager(this)
        tripStore = TripHistoryStore.getInstance(this)
        fileStore = TeslaFileStore(this)

        bindViews()
        setupBottomNav()
        setupHome()
        setupSettings()
        setupRecords()
        loadSettingsToUi()
        renderAlertState()
        renderVehicle(fileStore.loadCachedVehicleData())
        renderParking()
        renderRecords()
    }

    override fun onResume() {
        super.onResume()
        loadSettingsToUi()
        renderAlertState()
        renderVehicle(fileStore.loadCachedVehicleData())
        renderParking()
        renderRecords()
        maybeAutoOnWhenBoarded()
        refreshVehicleOnline()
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

    // ---------------------------------------------------------------------
    // 바인딩
    // ---------------------------------------------------------------------

    private fun bindViews() {
        homeScroll = findViewById(R.id.homeScroll)
        settingsScroll = findViewById(R.id.settingsScroll)
        recordsScroll = findViewById(R.id.recordsScroll)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvAlertState = findViewById(R.id.tvAlertState)
        switchAlert = findViewById(R.id.switchAlert)
        tvVehicleName = findViewById(R.id.tvVehicleName)
        tvOutsideTemp = findViewById(R.id.tvOutsideTemp)
        tvBatteryPercent = findViewById(R.id.tvBatteryPercent)
        tvRangeKm = findViewById(R.id.tvRangeKm)
        batteryBar = findViewById(R.id.batteryBar)
        tvTires = findViewById(R.id.tvTires)
        btnClimate = findViewById(R.id.btnClimate)
        btnBriefing = findViewById(R.id.btnBriefing)
        btnShareParking = findViewById(R.id.btnShareParking)
        tvParkingLocation = findViewById(R.id.tvParkingLocation)
        tvParkingMeta = findViewById(R.id.tvParkingMeta)
        btnOpenMap = findViewById(R.id.btnOpenMap)
        btnSimpleDrive = findViewById(R.id.btnSimpleDrive)

        tvBtDevice = findViewById(R.id.tvBtDevice)
        btnSelectBt = findViewById(R.id.btnSelectBt)
        toggleBriefing = findViewById(R.id.toggleBriefing)
        switchAutoAlert = findViewById(R.id.switchAutoAlert)
        switchVehicleBriefing = findViewById(R.id.switchVehicleBriefing)
        switchWeather = findViewById(R.id.switchWeather)
        switchNews = findViewById(R.id.switchNews)
        switchEconomy = findViewById(R.id.switchEconomy)
        switchIce = findViewById(R.id.switchIce)
        switchTpms = findViewById(R.id.switchTpms)
        switchCharge = findViewById(R.id.switchCharge)
        tilNewsCount = findViewById(R.id.tilNewsCount)
        etNewsCount = findViewById(R.id.etNewsCount)
        tilEconomyCount = findViewById(R.id.tilEconomyCount)
        etEconomyCount = findViewById(R.id.etEconomyCount)
        tilIceThreshold = findViewById(R.id.tilIceThreshold)
        etIceThreshold = findViewById(R.id.etIceThreshold)
        tilTpmsPsi = findViewById(R.id.tilTpmsPsi)
        etTpmsPsi = findViewById(R.id.etTpmsPsi)
        tilChargeThreshold = findViewById(R.id.tilChargeThreshold)
        etChargeThreshold = findViewById(R.id.etChargeThreshold)
        btnSaveSettings = findViewById(R.id.btnSaveSettings)
        btnTeslaApi = findViewById(R.id.btnTeslaApi)

        tvRecordsEmpty = findViewById(R.id.tvRecordsEmpty)
        recordsContainer = findViewById(R.id.recordsContainer)
        btnBackup = findViewById(R.id.btnBackup)
        btnRestore = findViewById(R.id.btnRestore)
    }

    private fun setupBottomNav() {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.navHome -> showTab(TAB_HOME)
                R.id.navSettings -> showTab(TAB_SETTINGS)
                R.id.navRecords -> showTab(TAB_RECORDS)
            }
            true
        }
        nav.selectedItemId = R.id.navHome
        showTab(TAB_HOME)
    }

    private fun showTab(tab: Int) {
        homeScroll.visibility = if (tab == TAB_HOME) View.VISIBLE else View.GONE
        settingsScroll.visibility = if (tab == TAB_SETTINGS) View.VISIBLE else View.GONE
        recordsScroll.visibility = if (tab == TAB_RECORDS) View.VISIBLE else View.GONE
        if (tab == TAB_RECORDS) renderRecords()
        if (tab == TAB_SETTINGS) loadSettingsToUi()
    }

    // ---------------------------------------------------------------------
    // 홈
    // ---------------------------------------------------------------------

    private fun setupHome() {
        switchAlert.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            if (isChecked) onUserTurnAlertOn() else onUserTurnAlertOff()
        }
        btnClimate.setOnClickListener { sendClimateOn() }
        btnBriefing.setOnClickListener { runManualBriefing() }
        btnShareParking.setOnClickListener { shareParking() }
        btnOpenMap.setOnClickListener { openParkingMap() }
        btnSimpleDrive.setOnClickListener {
            startActivity(Intent(this, SimpleDriveActivity::class.java))
        }
    }

    private fun renderAlertState() {
        val on = prefs.alertsEnabled
        suppressSwitchCallback = true
        switchAlert.isChecked = on
        suppressSwitchCallback = false
        tvAlertState.setText(if (on) R.string.home_alert_on else R.string.home_alert_off)
        tvAlertState.setTextColor(ContextCompat.getColor(this, if (on) R.color.primary else R.color.text_primary))
    }

    private fun onUserTurnAlertOn() {
        pendingAlertOnAfterPermission = true
        val needed = buildList {
            if (!PermissionHelper.hasFineLocation(this@MainActivity)) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (!PermissionHelper.hasNotificationPermission(this@MainActivity)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (!PermissionHelper.hasBluetoothConnectPermission(this@MainActivity)) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
            return
        }
        pendingAlertOnAfterPermission = false
        turnAlertOn()
    }

    private fun turnAlertOn() {
        prefs.autoStartManualStop = false
        prefs.alertsEnabled = BoardingAlertPolicy.onManualToggleToOn()
        val started = AutoStartSupport.startServiceSafely(
            this,
            source = "MainActivity",
            notifyOnFailure = false
        )
        if (!started) {
            prefs.alertsEnabled = false
            Toast.makeText(this, R.string.toast_service_start_failed, Toast.LENGTH_SHORT).show()
        }
        renderAlertState()
        maybeGuideBackgroundLocation()
    }

    private fun onUserTurnAlertOff() {
        prefs.alertsEnabled = BoardingAlertPolicy.onManualToggleToOff()
        prefs.autoStartManualStop = true
        MyTeslaService.stop(this)
        renderAlertState()
    }

    private fun maybeAutoOnWhenBoarded() {
        val connected = BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)
        if (!connected) return
        val action = BoardingAlertPolicy.onBoarding(
            autoAlertOnBoard = prefs.autoAlertsOnBoard,
            manualStopped = prefs.autoStartManualStop,
            alreadyOn = MyTeslaService.isRunning()
        )
        if (action == BoardingAlertPolicy.BoardAction.TURN_ON_AND_START && PermissionHelper.canAutoStart(this)) {
            prefs.alertsEnabled = true
            AutoStartSupport.startServiceSafely(this, source = "MainActivity", notifyOnFailure = false)
            renderAlertState()
        }
    }

    private var backgroundGuideShown = false
    private fun maybeGuideBackgroundLocation() {
        if (backgroundGuideShown) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !PermissionHelper.hasBackgroundLocation(this)) {
            backgroundGuideShown = true
            AlertDialog.Builder(this)
                .setTitle(R.string.permission_title)
                .setMessage(R.string.permission_message)
                .setPositiveButton(R.string.permission_btn_settings) { _, _ -> openAppSettings() }
                .setNegativeButton(R.string.permission_btn_later, null)
                .show()
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_service_start_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshVehicleOnline() {
        if (!prefs.teslaEnabled || !repository.hasStoredCredentials()) {
            online = false
            renderStatusBadge()
            return
        }
        executor.execute {
            val result = try {
                repository.fetchVehicleData(wakeIfAsleep = false)
            } catch (e: Exception) {
                null
            }
            runOnUi {
                val data: TeslaVehicleData? = when (result) {
                    is com.example.teslacam.tesla.TeslaFetchResult.Online -> result.data
                    is com.example.teslacam.tesla.TeslaFetchResult.Asleep -> result.cached
                    else -> null
                }
                online = result is com.example.teslacam.tesla.TeslaFetchResult.Online
                renderStatusBadge()
                if (data != null) renderVehicle(data)
            }
        }
    }

    private fun renderStatusBadge() {
        tvStatusBadge.setText(if (online) R.string.home_status_online else R.string.home_status_offline)
        tvStatusBadge.setTextColor(
            ContextCompat.getColor(this, if (online) R.color.success else R.color.text_secondary)
        )
    }

    private fun renderVehicle(data: TeslaVehicleData?) {
        tvOutsideTemp.text = data?.outsideTempC?.let { getString(R.string.home_value_temp_format, it) }
            ?: getString(R.string.home_value_placeholder)
        tvBatteryPercent.text = data?.batteryPercent?.let { getString(R.string.home_value_battery_format, it) }
            ?: getString(R.string.home_value_placeholder)
        val rangeKm = data?.batteryRangeKm ?: data?.estRangeKm
        tvRangeKm.text = rangeKm?.let { getString(R.string.home_value_range_format, it.toInt().coerceAtLeast(0)) }
            ?: getString(R.string.home_value_placeholder)
        batteryBar.progress = data?.batteryPercent ?: 0
        val tires = data?.tirePressuresPsi?.values.orEmpty()
        tvTires.text = if (tires.size == 4) {
            getString(
                R.string.home_tires_format,
                TireFormatter.compact(tires[0].second),
                TireFormatter.compact(tires[1].second),
                TireFormatter.compact(tires[2].second),
                TireFormatter.compact(tires[3].second)
            )
        } else {
            getString(R.string.home_tires_empty)
        }
        tvVehicleName.text = vehicleDisplayName()
    }

    private fun vehicleDisplayName(): String {
        val input = prefs.teslaVehicleInput.trim()
        if (input.isNotEmpty()) return input
        val cached = fileStore.loadCachedVehicleData()
        return if (cached != null) getString(R.string.app_name) else getString(R.string.home_vehicle_empty)
    }

    private fun renderParking() {
        val snapshot = repository.loadParkingSnapshot()
        if (snapshot == null) {
            tvParkingLocation.setText(R.string.home_parking_empty)
            tvParkingMeta.text = ""
            btnOpenMap.isEnabled = false
            return
        }
        val time = if (snapshot.btDisconnectedAtMillis != null) {
            shortTimeFormat.format(Date(snapshot.btDisconnectedAtMillis!!))
        } else {
            shortTimeFormat.format(Date(snapshot.savedAtMillis))
        }
        val battery = snapshot.batteryPercent?.let { "$it%" } ?: "-"
        tvParkingMeta.text = getString(R.string.home_parking_time_battery_format, time, battery)
        if (snapshot.hasLocation() && snapshot.latitude != null && snapshot.longitude != null) {
            tvParkingLocation.text = getString(R.string.home_parking_location_format, snapshot.latitude, snapshot.longitude)
            btnOpenMap.isEnabled = true
        } else {
            tvParkingLocation.setText(R.string.home_parking_unconfirmed)
            btnOpenMap.isEnabled = false
        }
    }

    private fun openParkingMap() {
        val snapshot = repository.loadParkingSnapshot()
        val lat = snapshot?.latitude
        val lon = snapshot?.longitude
        if (snapshot == null || !snapshot.hasLocation() || lat == null || lon == null) {
            Toast.makeText(this, R.string.toast_no_parking_location, Toast.LENGTH_SHORT).show()
            return
        }
        val label = Uri.encode(getString(R.string.parking_map_label))
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_no_map_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareParking() {
        val snapshot = repository.loadParkingSnapshot()
        val share = ParkingShareFormatter.build(snapshot)
        if (share == null) {
            Toast.makeText(this, R.string.toast_share_no_parking, Toast.LENGTH_LONG).show()
            return
        }
        ParkingShareLauncher.share(this, share)
    }

    private fun sendClimateOn() {
        if (!prefs.teslaEnabled || !repository.hasStoredCredentials()) {
            Toast.makeText(this, R.string.toast_climate_need_config, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, R.string.toast_climate_sent, Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = repository.sendCommand(TeslaCommand.CLIMATE_ON, null)
            runOnUi {
                when (result) {
                    is TeslaCommandResult.Success -> Toast.makeText(this, R.string.toast_climate_sent, Toast.LENGTH_SHORT).show()
                    TeslaCommandResult.SignedCommandRequired -> showSignedCommandDialog()
                    is TeslaCommandResult.Error -> Toast.makeText(
                        this,
                        getString(R.string.toast_command_failed_format, result.message),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun showSignedCommandDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_signed_command_title)
            .setMessage(R.string.tesla_signed_command_message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    private fun runManualBriefing() {
        if (prefs.alertsEnabled && MyTeslaService.requestBriefing(this)) {
            Toast.makeText(this, R.string.toast_briefing_building, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, R.string.toast_briefing_building, Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = BriefingEngine.build(applicationContext, prefs)
            runOnUi {
                if (!result.hasSpeech) {
                    Toast.makeText(this, R.string.toast_briefing_empty, Toast.LENGTH_SHORT).show()
                    return@runOnUi
                }
                val helper = ttsHelper ?: TtsHelper(this).also { ttsHelper = it }
                helper.speak(result.speech, queueIfNotReady = true)
                result.safetyWarning?.let { warn ->
                    com.example.teslacam.tesla.TeslaNotifier.notifySafety(this, warn)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 설정
    // ---------------------------------------------------------------------

    private fun setupSettings() {
        btnSelectBt.setOnClickListener {
            if (!PermissionHelper.hasBluetoothConnectPermission(this)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    showPairedDevicePicker()
                }
            } else {
                showPairedDevicePicker()
            }
        }
        toggleBriefing.addOnButtonCheckedListener { _, _, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            if (toggleBriefing.checkedButtonId == View.NO_ID) toggleBriefing.check(R.id.btnModeDriveStart)
        }
        btnSaveSettings.setOnClickListener { saveSettings() }
        btnTeslaApi.setOnClickListener { showTeslaApiDialog() }
    }

    private fun loadSettingsToUi() {
        tvBtDevice.text = if (prefs.selectedBtDeviceAddress.isNotEmpty()) {
            val name = prefs.selectedBtDeviceName.ifBlank { getString(R.string.settings_bt_unknown_device) }
            getString(R.string.settings_bt_selected_format, name, BluetoothDeviceMatcher.maskAddress(prefs.selectedBtDeviceAddress))
        } else {
            getString(R.string.settings_bt_none)
        }
        when (prefs.briefingTriggerMode) {
            BriefingTriggerMode.DRIVE_START -> toggleBriefing.check(R.id.btnModeDriveStart)
            BriefingTriggerMode.BT_CONNECT -> toggleBriefing.check(R.id.btnModeBtConnect)
            BriefingTriggerMode.MANUAL -> toggleBriefing.check(R.id.btnModeManual)
        }
        switchAutoAlert.isChecked = prefs.autoAlertsOnBoard
        switchVehicleBriefing.isChecked = prefs.vehicleBriefingEnabled
        switchWeather.isChecked = prefs.weatherBriefingEnabled
        switchNews.isChecked = prefs.newsBriefingEnabled
        switchEconomy.isChecked = prefs.economyBriefingEnabled
        switchIce.isChecked = prefs.iceWarningEnabled
        switchTpms.isChecked = prefs.tpmsWarningEnabled
        switchCharge.isChecked = prefs.chargeAlertEnabled
        etNewsCount.setText(prefs.newsBriefingCount.toString())
        etEconomyCount.setText(prefs.economyBriefingCount.toString())
        etIceThreshold.setText(String.format(Locale.US, "%.1f", prefs.iceWarningThresholdC))
        etTpmsPsi.setText(String.format(Locale.US, "%.0f", prefs.tpmsMinPsi))
        etChargeThreshold.setText(prefs.chargeAlertThresholdPercent.toString())
        tilNewsCount.error = null
        tilEconomyCount.error = null
        tilIceThreshold.error = null
        tilTpmsPsi.error = null
        tilChargeThreshold.error = null
    }

    private fun saveSettings() {
        val result = SettingsValidator.validateSettings(
            SettingsValidator.SettingsInput(
                newsCountText = etNewsCount.text?.toString(),
                economyNewsCountText = etEconomyCount.text?.toString(),
                iceThresholdText = etIceThreshold.text?.toString(),
                tpmsPsiText = etTpmsPsi.text?.toString(),
                chargeThresholdText = etChargeThreshold.text?.toString()
            )
        )
        val errors = result.errors
        tilNewsCount.error = if (SettingsValidator.Field.NEWS_COUNT in errors) getString(R.string.settings_error_news_count) else null
        tilEconomyCount.error = if (SettingsValidator.Field.ECONOMY_NEWS_COUNT in errors) getString(R.string.settings_error_economy_count) else null
        tilIceThreshold.error = if (SettingsValidator.Field.ICE_THRESHOLD in errors) getString(R.string.settings_error_ice) else null
        tilTpmsPsi.error = if (SettingsValidator.Field.TPMS_PSI in errors) getString(R.string.settings_error_tpms) else null
        tilChargeThreshold.error = if (SettingsValidator.Field.CHARGE_THRESHOLD in errors) getString(R.string.settings_error_charge) else null
        val values = result.values
        if (!result.isValid || values == null) return
        prefs.autoAlertsOnBoard = switchAutoAlert.isChecked
        prefs.vehicleBriefingEnabled = switchVehicleBriefing.isChecked
        prefs.weatherBriefingEnabled = switchWeather.isChecked
        prefs.newsBriefingEnabled = switchNews.isChecked
        prefs.newsBriefingCount = values.newsBriefingCount
        prefs.economyBriefingEnabled = switchEconomy.isChecked
        prefs.economyBriefingCount = values.economyBriefingCount
        prefs.iceWarningEnabled = switchIce.isChecked
        prefs.iceWarningThresholdC = values.iceWarningThresholdC
        prefs.tpmsWarningEnabled = switchTpms.isChecked
        prefs.tpmsMinPsi = values.tpmsMinPsi
        prefs.chargeAlertEnabled = switchCharge.isChecked
        prefs.chargeAlertThresholdPercent = values.chargeAlertThresholdPercent
        prefs.briefingTriggerMode = when (toggleBriefing.checkedButtonId) {
            R.id.btnModeBtConnect -> BriefingTriggerMode.BT_CONNECT
            R.id.btnModeManual -> BriefingTriggerMode.MANUAL
            else -> BriefingTriggerMode.DRIVE_START
        }
        for (til in listOf(tilNewsCount, tilEconomyCount, tilIceThreshold, tilTpmsPsi, tilChargeThreshold)) til.error = null
        Toast.makeText(this, R.string.settings_saved_toast, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------------
    // 차량 블루투스 기기 선택
    // ---------------------------------------------------------------------

    private fun showPairedDevicePicker() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        if (adapter == null) {
            showInfoDialog(R.string.settings_bt_unavailable_title, R.string.settings_bt_unavailable_message)
            return
        }
        if (!adapter.isEnabled) {
            showInfoDialog(R.string.settings_bt_off_title, R.string.settings_bt_off_message)
            return
        }
        val options = try {
            val unknown = getString(R.string.settings_bt_unknown_device)
            adapter.bondedDevices.orEmpty().map { device ->
                Pair(device.name?.takeIf { it.isNotBlank() } ?: unknown, device.address.orEmpty())
            }.sortedWith(compareBy({ it.first.lowercase(Locale.KOREA) }, { it.second }))
        } catch (e: SecurityException) {
            Toast.makeText(this, R.string.settings_bt_permission_needed, Toast.LENGTH_SHORT).show()
            return
        } catch (e: Exception) {
            showInfoDialog(R.string.settings_bt_unavailable_title, R.string.settings_bt_unavailable_message)
            return
        }
        if (options.isEmpty()) {
            showInfoDialog(R.string.settings_bt_empty_title, R.string.settings_bt_empty_message)
            return
        }
        val selectedAddress = prefs.selectedBtDeviceAddress
        val labels = options.map { (name, address) ->
            val shortMac = BluetoothDeviceMatcher.maskAddress(address)
            val mark = if (BluetoothDeviceMatcher.sameAddress(address, selectedAddress)) " · 현재 선택됨 ✓" else ""
            "$name ($shortMac)$mark"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_bt_dialog_title)
            .setItems(labels) { _, index ->
                val (name, address) = options[index]
                prefs.selectedBtDeviceName = name
                prefs.selectedBtDeviceAddress = address
                tvBtDevice.text = getString(
                    R.string.settings_bt_selected_format,
                    name,
                    BluetoothDeviceMatcher.maskAddress(address)
                )
            }
            .setNeutralButton(R.string.settings_bt_clear) { _, _ ->
                prefs.clearSelectedBtDevice()
                loadSettingsToUi()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showInfoDialog(titleRes: Int, messageRes: Int) {
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(messageRes)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    // ---------------------------------------------------------------------
    // 테슬라 API 설정 팝업
    // ---------------------------------------------------------------------

    private fun showTeslaApiDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_tesla_api, null)
        val tvApiStatus = view.findViewById<TextView>(R.id.tvApiStatus)
        val spinnerRegion = view.findViewById<Spinner>(R.id.spinnerApiRegion)
        val tilClientId = view.findViewById<TextInputLayout>(R.id.tilApiClientId)
        val etClientId = view.findViewById<TextInputEditText>(R.id.etApiClientId)
        val tilClientSecret = view.findViewById<TextInputLayout>(R.id.tilApiClientSecret)
        val etClientSecret = view.findViewById<TextInputEditText>(R.id.etApiClientSecret)
        val tilRefreshToken = view.findViewById<TextInputLayout>(R.id.tilApiRefreshToken)
        val etRefreshToken = view.findViewById<TextInputEditText>(R.id.etApiRefreshToken)
        val tilVin = view.findViewById<TextInputLayout>(R.id.tilApiVin)
        val etVin = view.findViewById<TextInputEditText>(R.id.etApiVin)
        val tilProxy = view.findViewById<TextInputLayout>(R.id.tilApiProxy)
        val etProxy = view.findViewById<TextInputEditText>(R.id.etApiProxy)
        val tvMessage = view.findViewById<TextView>(R.id.tvApiMessage)
        val btnTest = view.findViewById<MaterialButton>(R.id.btnApiTest)
        val btnSave = view.findViewById<MaterialButton>(R.id.btnApiSave)
        val btnClose = view.findViewById<ImageButton>(R.id.btnApiClose)

        val regions = TeslaRegion.entries
        val regionLabels = listOf(
            getString(R.string.api_region_na),
            getString(R.string.api_region_eu),
            getString(R.string.api_region_cn)
        )
        spinnerRegion.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, regionLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinnerRegion.setSelection(TeslaRegion.fromKey(prefs.teslaRegionKey).ordinal.coerceIn(0, regions.size - 1))

        etClientId.setText(prefs.teslaClientId)
        etVin.setText(prefs.teslaVehicleInput)
        etProxy.setText(prefs.teslaCommandProxyUrl)
        val secureStore = TeslaSecureStore(this)

        fun updateSecretHints() {
            tilClientSecret.helperText = if (secureStore.hasSecret(TeslaSecureStore.KEY_CLIENT_SECRET)) {
                getString(R.string.api_secret_saved_hint)
            } else null
            tilRefreshToken.helperText = if (secureStore.hasSecret(TeslaSecureStore.KEY_REFRESH_TOKEN)) {
                getString(R.string.api_secret_saved_hint)
            } else null
        }

        fun setBadge(state: Int) {
            when (state) {
                STATUS_CONNECTED -> {
                    tvApiStatus.setText(R.string.api_status_connected)
                    tvApiStatus.setTextColor(ContextCompat.getColor(this, R.color.success))
                }
                STATUS_ERROR -> {
                    tvApiStatus.setText(R.string.api_status_error)
                    tvApiStatus.setTextColor(ContextCompat.getColor(this, R.color.error))
                }
                else -> {
                    tvApiStatus.setText(R.string.api_status_unset)
                    tvApiStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                }
            }
        }

        setBadge(if (prefs.teslaEnabled && repository.hasStoredCredentials()) STATUS_CONNECTED else STATUS_UNSET)
        updateSecretHints()

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(true)
            .create()

        btnClose.setOnClickListener { dialog.dismiss() }

        btnSave.setOnClickListener {
            val result = SettingsValidator.validateApiConfig(
                SettingsValidator.ApiConfigInput(
                    clientId = etClientId.text?.toString(),
                    clientSecretInput = etClientSecret.text?.toString(),
                    hasStoredClientSecret = secureStore.hasSecret(TeslaSecureStore.KEY_CLIENT_SECRET),
                    refreshTokenInput = etRefreshToken.text?.toString(),
                    hasStoredRefreshToken = secureStore.hasSecret(TeslaSecureStore.KEY_REFRESH_TOKEN),
                    proxyUrl = etProxy.text?.toString()
                )
            )
            val errs = result.apiErrors
            tilClientId.error = if (SettingsValidator.ApiField.CLIENT_ID in errs) getString(R.string.api_error_client_id) else null
            tilClientSecret.error = if (SettingsValidator.ApiField.CLIENT_SECRET in errs) getString(R.string.api_error_client_secret) else null
            tilRefreshToken.error = if (SettingsValidator.ApiField.REFRESH_TOKEN in errs) getString(R.string.api_error_refresh_token) else null
            tilProxy.error = if (SettingsValidator.ApiField.PROXY_URL in errs) getString(R.string.api_error_proxy) else null
            val values = result.values
            if (!result.isValid || values == null) return@setOnClickListener

            var storeOk = true
            if (values.clientSecretInput.isNotEmpty()) {
                storeOk = secureStore.putSecret(TeslaSecureStore.KEY_CLIENT_SECRET, values.clientSecretInput) && storeOk
                if (storeOk) etClientSecret.setText("")
            }
            if (values.refreshTokenInput.isNotEmpty()) {
                val saved = secureStore.putSecret(TeslaSecureStore.KEY_REFRESH_TOKEN, values.refreshTokenInput)
                if (saved) {
                    etRefreshToken.setText("")
                    repository.onRefreshTokenChanged()
                } else {
                    storeOk = false
                }
            }
            if (!storeOk) {
                Toast.makeText(this, R.string.api_store_failed_toast, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            prefs.teslaClientId = values.clientId
            prefs.teslaRegionKey = (regions.getOrNull(spinnerRegion.selectedItemPosition) ?: TeslaRegion.NORTH_AMERICA).key
            prefs.applyTeslaVehicleInput(etVin.text?.toString().orEmpty())
            prefs.teslaCommandProxyUrl = values.proxyUrl
            prefs.teslaEnabled = true
            updateSecretHints()
            setBadge(STATUS_CONNECTED)
            tvMessage.text = ""
            Toast.makeText(this, R.string.api_saved_toast, Toast.LENGTH_SHORT).show()
            refreshVehicleOnline()
        }

        btnTest.setOnClickListener {
            if (!repository.hasStoredCredentials()) {
                tvMessage.setText(R.string.api_need_save_first)
                setBadge(STATUS_UNSET)
                return@setOnClickListener
            }
            tvMessage.setText(R.string.api_testing)
            btnTest.isEnabled = false
            executor.execute {
                val check = repository.checkConnection()
                runOnUi {
                    btnTest.isEnabled = true
                    if (check.success) {
                        setBadge(STATUS_CONNECTED)
                        tvMessage.setTextColor(ContextCompat.getColor(this, R.color.success))
                        tvMessage.text = getString(R.string.api_test_ok_format, check.message)
                        check.data?.let { renderVehicle(it) }
                    } else {
                        setBadge(STATUS_ERROR)
                        tvMessage.setTextColor(ContextCompat.getColor(this, R.color.error))
                        tvMessage.text = getString(R.string.api_test_fail_format, check.message.removePrefix("연결 실패: "))
                    }
                }
            }
        }
        dialog.show()
    }

    // ---------------------------------------------------------------------
    // 기록 · 백업/복원
    // ---------------------------------------------------------------------

    private fun setupRecords() {
        btnBackup.setOnClickListener {
            backupExportLauncher.launch(getString(R.string.records_backup_filename_format, backupTimeFormat.format(Date())))
        }
        btnRestore.setOnClickListener {
            backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
    }

    private fun renderRecords() {
        val records = tripStore.getRecords()
        recordsContainer.removeAllViews()
        tvRecordsEmpty.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE
        for (record in records.take(MAX_RECORD_ROWS)) {
            val tv = TextView(this)
            tv.text = formatRecord(record)
            tv.textSize = 15f
            tv.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            tv.setPadding(0, dp(10), 0, dp(10))
            recordsContainer.addView(tv)
            val divider = View(this)
            divider.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            divider.setBackgroundColor(ContextCompat.getColor(this, R.color.outline))
            recordsContainer.addView(divider)
        }
    }

    private fun formatRecord(record: TripRecord): String {
        val start = shortTimeFormat.format(Date(record.startedAtMillis))
        val end = shortTimeFormat.format(Date(if (record.endedAtMillis > 0) record.endedAtMillis else record.startedAtMillis + record.durationMs))
        return getString(
            R.string.records_item_format,
            start,
            end,
            TripTracker.formatDistanceKm(record.distanceKm),
            TripTracker.formatDuration(record.durationMs)
        )
    }

    private fun writeBackupTo(uri: Uri) {
        executor.execute {
            val json = backupManager.exportJson()
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                } != null
            } catch (e: Exception) {
                false
            }
            runOnUi {
                Toast.makeText(
                    this,
                    if (ok) R.string.records_backup_success else R.string.records_backup_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun readBackupFrom(uri: Uri) {
        executor.execute {
            val text = try {
                contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            } catch (e: Exception) {
                null
            }
            when (val decoded = backupManager.decode(text)) {
                is BackupDecodeResult.Failure -> runOnUi {
                    Toast.makeText(
                        this,
                        getString(R.string.records_restore_failed_format, decoded.error.userMessage),
                        Toast.LENGTH_LONG
                    ).show()
                }
                is BackupDecodeResult.Success -> runOnUi {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.records_btn_restore)
                        .setMessage(getString(R.string.records_restore_success_format, decoded.data.tripRecords.size) + "\n\n" + getString(R.string.records_restore_confirm))
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.action_ok) { _, _ -> applyRestore(decoded.data) }
                        .show()
                }
            }
        }
    }

    private fun applyRestore(data: com.example.teslacam.data.BackupData) {
        executor.execute {
            val result: BackupApplyResult = backupManager.applyDecoded(data)
            runOnUi {
                if (result.success) {
                    loadSettingsToUi()
                    renderAlertState()
                    renderRecords()
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 도우미
    // ---------------------------------------------------------------------

    private fun runOnUi(block: () -> Unit) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            block()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_SETTINGS = 1
        private const val TAB_RECORDS = 2
        private const val STATUS_UNSET = 0
        private const val STATUS_CONNECTED = 1
        private const val STATUS_ERROR = 2
        private const val MAX_RECORD_ROWS = 50
    }
}

/** 타이어 공기압 표시(42 / 41.5). */
object TireFormatter {
    fun compact(psi: Double): String {
        val rounded = Math.round(psi * 10.0) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toInt().toString() else rounded.toString()
    }
}
