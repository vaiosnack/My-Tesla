package com.example.teslacam.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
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
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.example.teslacam.R
import com.example.teslacam.briefing.BriefingEngine
import com.example.teslacam.briefing.BriefingStatusText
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
import com.example.teslacam.service.TtsEnginePolicy
import com.example.teslacam.service.TtsFeedback
import com.example.teslacam.service.TtsHelper
import com.example.teslacam.service.TtsListener
import com.example.teslacam.service.TtsSettings
import com.example.teslacam.service.TtsVoiceSelector
import com.example.teslacam.tesla.ApiStatus
import com.example.teslacam.tesla.ParkingShareFormatter
import com.example.teslacam.tesla.ParkingSnapshot
import com.example.teslacam.tesla.SigningStatus
import com.example.teslacam.tesla.TeslaApiConfig
import com.example.teslacam.tesla.TeslaApiDraft
import com.example.teslacam.tesla.TeslaCommand
import com.example.teslacam.tesla.TeslaCommandResult
import com.example.teslacam.tesla.TeslaFetchResult
import com.example.teslacam.tesla.TeslaFileStore
import com.example.teslacam.tesla.TeslaRegion
import com.example.teslacam.tesla.TeslaRemoteCommandExecutor
import com.example.teslacam.tesla.TeslaRepository
import com.example.teslacam.tesla.TeslaSecureStore
import com.example.teslacam.tesla.TeslaStatusFormatter
import com.example.teslacam.tesla.TeslaStatusScreenFormatter
import com.example.teslacam.tesla.TeslaVehicleData
import com.example.teslacam.tesla.vcp.VcpKeyError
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
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.speech.tts.TextToSpeech
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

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
    private lateinit var homeRefresh: SwipeRefreshLayout
    private lateinit var settingsScroll: View
    private lateinit var recordsScroll: View

    // 홈
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvAlertState: TextView
    private lateinit var switchAlert: MaterialSwitch
    private lateinit var tvVehicleName: TextView
    private lateinit var btnVehicleDetail: MaterialButton
    private lateinit var tvBatteryPercent: TextView
    private lateinit var tvRangeKm: TextView
    private lateinit var tvChargeLimitBadge: TextView
    private lateinit var batteryBar: LinearProgressIndicator
    private lateinit var tvBadgeLock: TextView
    private lateinit var tvBadgeSentry: TextView
    private lateinit var tvBadgeInside: TextView
    private lateinit var tvBadgeOutside: TextView
    private lateinit var tvChargeTires: TextView
    private lateinit var btnClimate: MaterialButton
    private lateinit var btnBriefing: MaterialButton
    private lateinit var btnShareParking: MaterialButton
    private lateinit var btnTrunkOpen: MaterialButton
    private lateinit var btnTrunkClose: MaterialButton
    private lateinit var btnFrunkOpen: MaterialButton
    private lateinit var btnDoorLock: MaterialButton
    private lateinit var btnDoorUnlock: MaterialButton
    private lateinit var tvCommandStatus: TextView
    private lateinit var tvBriefingPreview: TextView
    private lateinit var tvParkingLocation: TextView
    private lateinit var tvParkingMeta: TextView
    private lateinit var btnOpenMap: MaterialButton
    private lateinit var btnSimpleDrive: MaterialButton

    // 차량 상태 전체
    private lateinit var vehicleStatusRefresh: SwipeRefreshLayout
    private lateinit var btnStatusBack: TextView
    private lateinit var btnStatusRefresh: MaterialButton
    private lateinit var tvStatusRefreshStatus: TextView
    private lateinit var rowsStatusBattery: LinearLayout
    private lateinit var rowsStatusClimate: LinearLayout
    private lateinit var rowsStatusSecurity: LinearLayout
    private lateinit var rowsStatusDriving: LinearLayout
    private lateinit var bottomNav: BottomNavigationView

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
    private lateinit var spinnerTtsEngine: Spinner
    private lateinit var seekTtsRate: SeekBar
    private lateinit var tvTtsRateValue: TextView
    private lateinit var seekTtsPitch: SeekBar
    private lateinit var tvTtsPitchValue: TextView
    private lateinit var tvTtsVoice: TextView
    private lateinit var btnSelectTtsVoice: MaterialButton
    private lateinit var btnPreviewTts: MaterialButton

    // 기록
    private lateinit var tvRecordsEmpty: TextView
    private lateinit var recordsContainer: LinearLayout
    private lateinit var btnBackup: MaterialButton
    private lateinit var btnRestore: MaterialButton

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val briefingExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var ttsHelper: TtsHelper? = null
    private var briefingRunning = false
    private var selectedTtsVoiceName: String = ""
    private var pendingAfterTtsReady: (() -> Unit)? = null
    private var ttsPreviewBusy = false
    private var ttsVoicePickerLoading = false

    /** v1.2.1: TTS 준비·발화·오류 상태를 상태 줄에 그대로 보여 준다. */
    private val ttsListener = object : TtsListener {
        override fun onTtsReady() {
            runOnUi {
                val action = pendingAfterTtsReady
                pendingAfterTtsReady = null
                action?.invoke()
            }
        }

        override fun onTtsQueued() {
            runOnUi { setCommandStatus(getString(R.string.briefing_status_queued), R.color.primary) }
        }

        override fun onTtsStarted() {
            runOnUi {
                val muted = ttsHelper?.isMediaVolumeZero == true
                setCommandStatus(
                    TtsFeedback.briefingStatus(getString(R.string.briefing_playing), muted),
                    if (muted) R.color.error else R.color.success
                )
            }
        }

        override fun onTtsIssue(message: String) {
            runOnUi { Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show() }
        }

        override fun onTtsError(message: String) {
            runOnUi { setCommandStatus(message, R.color.error) }
        }
    }
    private var online = false
    private var pendingAlertOnAfterPermission = false
    private var suppressSwitchCallback = false
    private var tickCount = 0
    private var currentVehicleData: TeslaVehicleData? = null
    private var commandBusy = false
    private var refreshingStatus = false
    private var apiPemEditTarget: TextInputEditText? = null
    private var homePullRefreshing = false

    private val statusBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            bottomNav.selectedItemId = R.id.navHome
            showTab(TAB_HOME)
        }
    }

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

    /** v1.2.0: 테슬라 API 설정 팝업의 「PEM 파일 선택」 — 고른 파일 내용을 개인키 입력칸에 채운다. */
    private val pemPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = apiPemEditTarget
        apiPemEditTarget = null
        if (uri == null || target == null) return@registerForActivityResult
        executor.execute {
            val text = readPemFileText(uri)
            runOnUi {
                if (text.isNullOrBlank()) {
                    Toast.makeText(this, R.string.api_pem_file_read_failed, Toast.LENGTH_SHORT).show()
                } else {
                    target.error = null
                    target.setText(text)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        EdgeToEdgeInsets.apply(this, findViewById(R.id.rootMain))

        prefs = AppPreferences(this)
        repository = TeslaRepository.getInstance(applicationContext)
        backupManager = BackupManager(this)
        tripStore = TripHistoryStore.getInstance(this)
        fileStore = TeslaFileStore(this)

        bindViews()
        setupBottomNav()
        setupPullToRefresh()
        setupHome()
        setupVehicleStatus()
        setupSettings()
        setupRecords()
        onBackPressedDispatcher.addCallback(this, statusBackCallback)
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
        briefingExecutor.shutdownNow()
        ttsHelper?.shutdown()
        ttsHelper = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // 바인딩
    // ---------------------------------------------------------------------

    private fun bindViews() {
        homeRefresh = findViewById(R.id.homeRefresh)
        settingsScroll = findViewById(R.id.settingsScroll)
        recordsScroll = findViewById(R.id.recordsScroll)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvAlertState = findViewById(R.id.tvAlertState)
        switchAlert = findViewById(R.id.switchAlert)
        tvVehicleName = findViewById(R.id.tvVehicleName)
        btnVehicleDetail = findViewById(R.id.btnVehicleDetail)
        tvBatteryPercent = findViewById(R.id.tvBatteryPercent)
        tvRangeKm = findViewById(R.id.tvRangeKm)
        tvChargeLimitBadge = findViewById(R.id.tvChargeLimitBadge)
        batteryBar = findViewById(R.id.batteryBar)
        tvBadgeLock = findViewById(R.id.tvBadgeLock)
        tvBadgeSentry = findViewById(R.id.tvBadgeSentry)
        tvBadgeInside = findViewById(R.id.tvBadgeInside)
        tvBadgeOutside = findViewById(R.id.tvBadgeOutside)
        tvChargeTires = findViewById(R.id.tvChargeTires)
        btnClimate = findViewById(R.id.btnClimate)
        btnBriefing = findViewById(R.id.btnBriefing)
        btnShareParking = findViewById(R.id.btnShareParking)
        btnTrunkOpen = findViewById(R.id.btnTrunkOpen)
        btnTrunkClose = findViewById(R.id.btnTrunkClose)
        btnFrunkOpen = findViewById(R.id.btnFrunkOpen)
        btnDoorLock = findViewById(R.id.btnDoorLock)
        btnDoorUnlock = findViewById(R.id.btnDoorUnlock)
        tvCommandStatus = findViewById(R.id.tvCommandStatus)
        tvBriefingPreview = findViewById(R.id.tvBriefingPreview)
        tvParkingLocation = findViewById(R.id.tvParkingLocation)
        tvParkingMeta = findViewById(R.id.tvParkingMeta)
        btnOpenMap = findViewById(R.id.btnOpenMap)
        btnSimpleDrive = findViewById(R.id.btnSimpleDrive)

        vehicleStatusRefresh = findViewById(R.id.vehicleStatusRefresh)
        btnStatusBack = findViewById(R.id.btnStatusBack)
        btnStatusRefresh = findViewById(R.id.btnStatusRefresh)
        tvStatusRefreshStatus = findViewById(R.id.tvStatusRefreshStatus)
        rowsStatusBattery = findViewById(R.id.rowsStatusBattery)
        rowsStatusClimate = findViewById(R.id.rowsStatusClimate)
        rowsStatusSecurity = findViewById(R.id.rowsStatusSecurity)
        rowsStatusDriving = findViewById(R.id.rowsStatusDriving)
        bottomNav = findViewById(R.id.bottomNav)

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
        spinnerTtsEngine = findViewById(R.id.spinnerTtsEngine)
        seekTtsRate = findViewById(R.id.seekTtsRate)
        tvTtsRateValue = findViewById(R.id.tvTtsRateValue)
        seekTtsPitch = findViewById(R.id.seekTtsPitch)
        tvTtsPitchValue = findViewById(R.id.tvTtsPitchValue)
        tvTtsVoice = findViewById(R.id.tvTtsVoice)
        btnSelectTtsVoice = findViewById(R.id.btnSelectTtsVoice)
        btnPreviewTts = findViewById(R.id.btnPreviewTts)

        tvRecordsEmpty = findViewById(R.id.tvRecordsEmpty)
        recordsContainer = findViewById(R.id.recordsContainer)
        btnBackup = findViewById(R.id.btnBackup)
        btnRestore = findViewById(R.id.btnRestore)
    }

    private fun setupBottomNav() {
        bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.navHome -> showTab(TAB_HOME)
                R.id.navSettings -> showTab(TAB_SETTINGS)
                R.id.navRecords -> showTab(TAB_RECORDS)
            }
            true
        }
        // 같은 탭을 다시 눌러도 「차량 상태」 화면에서 홈으로 돌아온다.
        bottomNav.setOnItemReselectedListener { item ->
            when (item.itemId) {
                R.id.navHome -> showTab(TAB_HOME)
                R.id.navSettings -> loadSettingsToUi()
                R.id.navRecords -> renderRecords()
            }
        }
        bottomNav.selectedItemId = R.id.navHome
        showTab(TAB_HOME)
    }

    private fun showTab(tab: Int) {
        vehicleStatusRefresh.visibility = View.GONE
        statusBackCallback.isEnabled = false
        homeRefresh.visibility = if (tab == TAB_HOME) View.VISIBLE else View.GONE
        settingsScroll.visibility = if (tab == TAB_SETTINGS) View.VISIBLE else View.GONE
        recordsScroll.visibility = if (tab == TAB_RECORDS) View.VISIBLE else View.GONE
        if (tab == TAB_RECORDS) renderRecords()
        if (tab == TAB_SETTINGS) loadSettingsToUi()
    }

    // ---------------------------------------------------------------------
    // 당겨서 새로고침 (v1.1.1)
    // ---------------------------------------------------------------------

    private fun setupPullToRefresh() {
        val primary = ContextCompat.getColor(this, R.color.primary)
        val surface = ContextCompat.getColor(this, R.color.surface)
        listOf(homeRefresh, vehicleStatusRefresh).forEach { refresh ->
            refresh.setColorSchemeColors(primary)
            refresh.setProgressBackgroundColorSchemeColor(surface)
        }
        homeRefresh.setOnRefreshListener { refreshFromHomePull() }
        vehicleStatusRefresh.setOnRefreshListener { refreshVehicleStatus() }
    }

    // ---------------------------------------------------------------------
    // ② 차량 상태 전체
    // ---------------------------------------------------------------------

    private fun setupVehicleStatus() {
        btnVehicleDetail.setOnClickListener { showVehicleStatus() }
        btnStatusBack.setOnClickListener {
            bottomNav.selectedItemId = R.id.navHome
            showTab(TAB_HOME)
        }
        btnStatusRefresh.setOnClickListener { refreshVehicleStatus() }
    }

    private fun showVehicleStatus() {
        homeRefresh.visibility = View.GONE
        settingsScroll.visibility = View.GONE
        recordsScroll.visibility = View.GONE
        vehicleStatusRefresh.visibility = View.VISIBLE
        statusBackCallback.isEnabled = true
        tvStatusRefreshStatus.text = ""
        renderVehicleStatus(currentVehicleData ?: fileStore.loadCachedVehicleData())
    }

    private fun renderVehicleStatus(data: TeslaVehicleData?) {
        val sections = TeslaStatusScreenFormatter.buildSections(data)
        val containers = listOf(rowsStatusBattery, rowsStatusClimate, rowsStatusSecurity, rowsStatusDriving)
        val highlightColor = ContextCompat.getColor(this, R.color.success)
        val normalColor = ContextCompat.getColor(this, R.color.text_primary)
        sections.zip(containers).forEach { (section, container) ->
            container.removeAllViews()
            for (row in section.rows) {
                val rowView = layoutInflater.inflate(R.layout.item_vehicle_status, container, false)
                rowView.findViewById<TextView>(R.id.tvRowLabel).text = row.label
                val valueView = rowView.findViewById<TextView>(R.id.tvRowValue)
                valueView.text = row.value
                valueView.setTextColor(if (row.highlight) highlightColor else normalColor)
                container.addView(rowView)
            }
        }
    }

    private fun refreshVehicleStatus() {
        if (refreshingStatus) {
            vehicleStatusRefresh.isRefreshing = false
            return
        }
        if (!prefs.teslaEnabled || !repository.hasStoredCredentials()) {
            vehicleStatusRefresh.isRefreshing = false
            setStatusRefreshStatus(getString(R.string.toast_climate_need_config), R.color.error)
            return
        }
        refreshingStatus = true
        btnStatusRefresh.isEnabled = false
        setStatusRefreshStatus(getString(R.string.status_refreshing), R.color.text_secondary)
        executor.execute {
            val result = repository.fetchVehicleData(wakeIfAsleep = true) { message ->
                runOnUi { setStatusRefreshStatus(message, R.color.primary) }
            }
            runOnUi {
                refreshingStatus = false
                btnStatusRefresh.isEnabled = true
                vehicleStatusRefresh.isRefreshing = false
                when (result) {
                    is TeslaFetchResult.Online -> {
                        online = true
                        renderStatusBadge()
                        renderVehicle(result.data)
                        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
                        setStatusRefreshStatus(getString(R.string.status_refresh_done_at, time), R.color.success)
                    }
                    is TeslaFetchResult.Asleep -> {
                        online = false
                        renderStatusBadge()
                        result.cached?.let { renderVehicle(it) }
                        setStatusRefreshStatus(getString(R.string.status_refresh_asleep), R.color.text_secondary)
                    }
                    is TeslaFetchResult.Error ->
                        setStatusRefreshStatus(result.message, R.color.error)
                }
            }
        }
    }

    private fun setStatusRefreshStatus(text: String, colorRes: Int) {
        tvStatusRefreshStatus.text = text
        tvStatusRefreshStatus.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    // ---------------------------------------------------------------------
    // 홈
    // ---------------------------------------------------------------------

    private fun setupHome() {
        switchAlert.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            if (isChecked) onUserTurnAlertOn() else onUserTurnAlertOff()
        }
        btnClimate.setOnClickListener { runRemoteCommand(TeslaCommand.CLIMATE_ON) }
        btnTrunkOpen.setOnClickListener { runRemoteCommand(TeslaCommand.TRUNK_OPEN) }
        btnTrunkClose.setOnClickListener { runRemoteCommand(TeslaCommand.TRUNK_CLOSE) }
        btnFrunkOpen.setOnClickListener { runRemoteCommand(TeslaCommand.FRUNK_OPEN) }
        btnDoorLock.setOnClickListener { runRemoteCommand(TeslaCommand.DOOR_LOCK) }
        btnDoorUnlock.setOnClickListener { runRemoteCommand(TeslaCommand.DOOR_UNLOCK) }
        btnBriefing.setOnClickListener { runManualBriefing() }
        btnShareParking.setOnClickListener { shareParking() }
        btnOpenMap.setOnClickListener { openParkingMap() }
        btnSimpleDrive.setOnClickListener {
            startActivity(Intent(this, SimpleDriveActivity::class.java))
        }
    }

    private fun renderAlertState() {
        // v1.2.2: 알림 스위치 값과 실제 서비스 실행 상태가 어긋나지 않도록 맞춘다.
        val synced = BoardingAlertPolicy.reconcileAlertsEnabled(
            alertsEnabled = prefs.alertsEnabled,
            serviceRunning = MyTeslaService.isRunning(),
            startPending = MyTeslaService.isStartPending()
        )
        if (synced != prefs.alertsEnabled) {
            prefs.alertsEnabled = synced
        }
        val on = synced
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
        // v1.2.4: 차량 BT가 이미 연결돼 있으면 fromBtConnect=true로 알려 25초 폴백을 허용한다.
        val btConnected = BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)
        val started = AutoStartSupport.startServiceSafely(
            this,
            source = "MainActivity",
            notifyOnFailure = false,
            fromBtConnect = btConnected
        )
        prefs.alertsEnabled = BoardingAlertPolicy.alertsEnabledAfterAutoStart(started)
        if (!started) {
            Toast.makeText(this, R.string.toast_service_start_failed, Toast.LENGTH_SHORT).show()
        }
        renderAlertState()
        maybeGuideBackgroundLocation()
    }

    private fun onUserTurnAlertOff() {
        prefs.alertsEnabled = BoardingAlertPolicy.onManualToggleToOff()
        prefs.autoStartManualStop = true
        MyTeslaService.stopByUser(this)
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
            // v1.2.2: 서비스 시작이 실제로 성공한 경우에만 알림 ON으로 저장한다.
            // v1.2.4: 연결된 차량 BT를 확인했으므로 fromBtConnect=true로 시작한다.
            val started = AutoStartSupport.startServiceSafely(
                this,
                source = "MainActivity",
                notifyOnFailure = false,
                fromBtConnect = true
            )
            prefs.alertsEnabled = BoardingAlertPolicy.alertsEnabledAfterAutoStart(started)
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

    /** 홈 화면을 아래로 당겼을 때: 절전 차량이면 깨워서(wakeIfAsleep = true) 최신 상태를 가져온다. */
    private fun refreshFromHomePull() {
        if (homePullRefreshing) return
        if (!prefs.teslaEnabled || !repository.hasStoredCredentials()) {
            homeRefresh.isRefreshing = false
            setCommandStatus(getString(R.string.toast_climate_need_config), R.color.error)
            return
        }
        homePullRefreshing = true
        setCommandStatus(getString(R.string.status_refreshing), R.color.primary)
        executor.execute {
            val result = repository.fetchVehicleData(wakeIfAsleep = true) { message ->
                runOnUi { setCommandStatus(message, R.color.primary) }
            }
            runOnUi {
                homePullRefreshing = false
                homeRefresh.isRefreshing = false
                when (result) {
                    is TeslaFetchResult.Online -> {
                        online = true
                        renderStatusBadge()
                        renderVehicle(result.data)
                        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
                        setCommandStatus(getString(R.string.home_refresh_done_at, time), R.color.success)
                    }
                    is TeslaFetchResult.Asleep -> {
                        online = false
                        renderStatusBadge()
                        result.cached?.let { renderVehicle(it) }
                        setCommandStatus(getString(R.string.status_refresh_asleep), R.color.text_secondary)
                    }
                    is TeslaFetchResult.Error -> setCommandStatus(result.message, R.color.error)
                }
                renderParking()
            }
        }
    }

    private fun refreshVehicleOnline() {
        if (homePullRefreshing) return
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
        currentVehicleData = data
        tvBatteryPercent.text = data?.batteryPercent?.let { getString(R.string.home_value_battery_format, it) }
            ?: getString(R.string.home_value_placeholder)
        val rangeKm = data?.batteryRangeKm ?: data?.estRangeKm
        tvRangeKm.text = rangeKm?.let { getString(R.string.home_value_range_format, it.toInt().coerceAtLeast(0)) }
            ?: getString(R.string.home_value_placeholder)
        batteryBar.progress = data?.batteryPercent ?: 0
        val limitBadge = TeslaStatusFormatter.homeChargeLimitBadge(data?.chargeLimitSoc)
        if (limitBadge != null) {
            tvChargeLimitBadge.text = limitBadge
            tvChargeLimitBadge.visibility = View.VISIBLE
        } else {
            tvChargeLimitBadge.visibility = View.GONE
        }
        tvBadgeLock.text = TeslaStatusFormatter.homeLockBadge(data?.locked)
        tvBadgeSentry.text = TeslaStatusFormatter.homeSentryBadge(data?.sentryMode)
        tvBadgeInside.text = TeslaStatusFormatter.homeInsideBadge(data?.insideTempC)
        tvBadgeOutside.text = TeslaStatusFormatter.homeOutsideBadge(data?.outsideTempC)
        tvChargeTires.text = TeslaStatusFormatter.homeChargeTiresLine(data)
        tvVehicleName.text = vehicleDisplayName()
        renderVehicleStatus(data)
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

    private fun runRemoteCommand(command: TeslaCommand) {
        if (!prefs.teslaEnabled || !repository.hasStoredCredentials()) {
            setCommandStatus(getString(R.string.toast_climate_need_config), R.color.error)
            return
        }
        if (commandBusy) {
            Toast.makeText(this, R.string.toast_command_busy, Toast.LENGTH_SHORT).show()
            return
        }
        commandBusy = true
        setCommandStatus(getString(R.string.command_preparing), R.color.primary)
        executor.execute {
            val result = repository.sendCommand(command, null) { message ->
                runOnUi {
                    setCommandStatus(
                        message,
                        if (message == TeslaRemoteCommandExecutor.DONE_PROGRESS) R.color.success else R.color.primary
                    )
                }
            }
            runOnUi {
                commandBusy = false
                // v1.2.1: 어떤 명령의 결과인지(성공·실패·이미 그 상태) 상태 줄과 토스트로 분명히 알린다.
                when (result) {
                    is TeslaCommandResult.Success -> {
                        val msg = getString(R.string.command_done_format, command.labelKo)
                        setCommandStatus(msg, R.color.success)
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                    is TeslaCommandResult.AlreadyInState -> {
                        setCommandStatus("${command.labelKo} — ${result.message}", R.color.success)
                        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
                    }
                    TeslaCommandResult.SignedCommandRequired -> {
                        setCommandStatus(getString(R.string.tesla_signed_command_short), R.color.error)
                        showSignedCommandDialog()
                    }
                    is TeslaCommandResult.Error -> {
                        val msg = getString(R.string.command_failed_format, command.labelKo, result.message)
                        setCommandStatus(msg, R.color.error)
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
                refreshVehicleOnline()
            }
        }
    }

    private fun setCommandStatus(text: String, colorRes: Int) {
        tvCommandStatus.text = text
        tvCommandStatus.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    /** v1.2.1: 브리핑 미리보기 카드 표시/숨김. */
    private fun showBriefingPreview(text: String?) {
        if (text.isNullOrBlank()) {
            tvBriefingPreview.text = ""
            tvBriefingPreview.visibility = View.GONE
        } else {
            tvBriefingPreview.text = text
            tvBriefingPreview.visibility = View.VISIBLE
        }
    }

    private fun showSignedCommandDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_signed_command_title)
            .setMessage(R.string.tesla_signed_command_message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    /**
     * v1.2.1: 수동 「브리핑」.
     * 서비스 상태·5분 쿨다운과 무관하게 화면에서 바로 실행하고, 빌드 결과·음성 엔진 상태·
     * 미디어 볼륨을 상태 줄로 보여 주며 읽을 문장을 미리보기 카드에 표시한다.
     */
    private fun runManualBriefing() {
        if (briefingRunning) {
            Toast.makeText(this, R.string.toast_briefing_building, Toast.LENGTH_SHORT).show()
            return
        }
        briefingRunning = true
        showBriefingPreview(null)
        setCommandStatus(BriefingStatusText.PREPARING, R.color.primary)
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
                    setCommandStatus(BriefingStatusText.NO_CONTENT, R.color.error)
                    Toast.makeText(this, R.string.toast_briefing_empty, Toast.LENGTH_LONG).show()
                    return@runOnUi
                }
                showBriefingPreview(BriefingStatusText.preview(result))
                val muted = ttsHelper?.isMediaVolumeZero == true
                setCommandStatus(
                    TtsFeedback.briefingStatus(BriefingStatusText.ready(result), muted),
                    if (muted) R.color.error else R.color.primary
                )
                val helper = ensureTtsHelper()
                helper.updateSettings(prefs.ttsSettings())
                helper.speak(
                    result.speech,
                    queueMode = TextToSpeech.QUEUE_FLUSH,
                    queueIfNotReady = true
                )
                // v1.2.4: 수동 브리핑은 lastDepartureBriefingAtMillis(자동 브리핑 30분 쿨다운)를
                // 갱신하지 않는다. 집에서 수동으로 들어 본 뒤 30분 안에 차에 타도 자동 브리핑이 울린다.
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
        setupTtsSettings()
    }

    // ---------------------------------------------------------------------
    // v1.2.2: TTS(음성) 설정 UI
    // ---------------------------------------------------------------------

    private fun setupTtsSettings() {
        val engineLabels = listOf(
            getString(R.string.settings_tts_engine_auto),
            getString(R.string.settings_tts_engine_system),
            getString(R.string.settings_tts_engine_google)
        )
        spinnerTtsEngine.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, engineLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        seekTtsRate.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateTtsValueLabels()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        seekTtsPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateTtsValueLabels()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        btnSelectTtsVoice.setOnClickListener { showTtsVoicePicker() }
        btnPreviewTts.setOnClickListener { previewTtsWithCurrentSettings() }
        updateTtsValueLabels()
        updateTtsVoiceLabel()
    }

    private fun ttsRateFromProgress(progress: Int): Float =
        TtsVoiceSelector.clampRate(TtsVoiceSelector.MIN_SPEECH_RATE + progress.coerceIn(0, 30) / 100f)

    private fun ttsProgressFromRate(rate: Float): Int =
        ((TtsVoiceSelector.clampRate(rate) - TtsVoiceSelector.MIN_SPEECH_RATE) * 100f).roundToInt().coerceIn(0, 30)

    private fun ttsPitchFromProgress(progress: Int): Float =
        TtsVoiceSelector.clampPitch(TtsVoiceSelector.MIN_PITCH + progress.coerceIn(0, 20) / 100f)

    private fun ttsProgressFromPitch(pitch: Float): Int =
        ((TtsVoiceSelector.clampPitch(pitch) - TtsVoiceSelector.MIN_PITCH) * 100f).roundToInt().coerceIn(0, 20)

    private fun enginePreferenceFromIndex(index: Int): String = when (index) {
        1 -> TtsEnginePolicy.PREF_SYSTEM
        2 -> TtsEnginePolicy.GOOGLE_TTS_PACKAGE
        else -> TtsEnginePolicy.PREF_AUTO
    }

    private fun engineIndexFromPreference(preference: String): Int = when (preference) {
        TtsEnginePolicy.PREF_SYSTEM -> 1
        TtsEnginePolicy.GOOGLE_TTS_PACKAGE -> 2
        else -> 0
    }

    private fun currentUiTtsSettings(): TtsSettings = TtsSettings(
        speechRate = ttsRateFromProgress(seekTtsRate.progress),
        pitch = ttsPitchFromProgress(seekTtsPitch.progress),
        voiceName = selectedTtsVoiceName,
        enginePreference = enginePreferenceFromIndex(spinnerTtsEngine.selectedItemPosition)
    )

    private fun updateTtsValueLabels() {
        tvTtsRateValue.text = String.format(Locale.US, "%.2f", ttsRateFromProgress(seekTtsRate.progress))
        tvTtsPitchValue.text = String.format(Locale.US, "%.2f", ttsPitchFromProgress(seekTtsPitch.progress))
    }

    private fun updateTtsVoiceLabel() {
        val chosen = selectedTtsVoiceName.trim()
        tvTtsVoice.text = if (chosen.isEmpty()) {
            getString(R.string.settings_tts_voice_auto)
        } else {
            chosen
        }
    }

    private fun ensureTtsHelper(): TtsHelper =
        ttsHelper ?: TtsHelper(applicationContext, ttsListener).also { ttsHelper = it }

    private fun ttsVoiceLabel(voice: TtsVoiceSelector.VoiceCandidate): String {
        val quality = when {
            voice.quality >= TtsVoiceSelector.QUALITY_VERY_HIGH -> getString(R.string.settings_tts_quality_very_high)
            voice.quality >= TtsVoiceSelector.QUALITY_HIGH -> getString(R.string.settings_tts_quality_high)
            voice.quality >= TtsVoiceSelector.QUALITY_NORMAL -> getString(R.string.settings_tts_quality_normal)
            else -> getString(R.string.settings_tts_quality_low)
        }
        val network = if (voice.requiresNetwork) {
            getString(R.string.settings_tts_voice_network)
        } else {
            getString(R.string.settings_tts_voice_local)
        }
        return "${voice.name} · $quality · $network"
    }

    private fun showTtsVoicePicker() {
        val helper = ensureTtsHelper()
        val openPicker: () -> Unit = {
            if (!ttsVoicePickerLoading) {
                ttsVoicePickerLoading = true
                // v1.2.3: engine.voices 같은 Binder IPC는 작업 스레드에서 읽고, 결과 목록을 받아 다이얼로그를 연다.
                helper.loadKoreanVoices { voices ->
                    runOnUi {
                        ttsVoicePickerLoading = false
                        if (voices.isEmpty()) {
                            Toast.makeText(this, R.string.settings_tts_voice_empty, Toast.LENGTH_LONG).show()
                        } else {
                            showTtsVoiceDialog(voices)
                        }
                    }
                }
            }
        }
        if (helper.isReady) {
            openPicker()
        } else {
            pendingAfterTtsReady = openPicker
            Toast.makeText(this, R.string.briefing_status_queued, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTtsVoiceDialog(voices: List<TtsVoiceSelector.VoiceCandidate>) {
        val labels = ArrayList<String>(voices.size + 1)
        labels += getString(R.string.settings_tts_voice_auto)
        voices.forEach { labels += ttsVoiceLabel(it) }
        val currentIndex = voices.indexOfFirst { it.name == selectedTtsVoiceName }
        val checked = if (selectedTtsVoiceName.isBlank()) 0 else currentIndex + 1
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_tts_voice_dialog_title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                selectedTtsVoiceName = if (which == 0) "" else voices[which - 1].name
                updateTtsVoiceLabel()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun previewTtsWithCurrentSettings() {
        // v1.2.3: 미리 듣기 연타 보호 — 처리 중에는 버튼을 다시 눌러도 무시한다.
        if (ttsPreviewBusy) return
        ttsPreviewBusy = true
        handler.postDelayed({ ttsPreviewBusy = false }, TTS_PREVIEW_COOLDOWN_MS)
        val helper = ensureTtsHelper()
        helper.updateSettings(currentUiTtsSettings())
        val spoken = helper.speak(
            getString(R.string.tts_preview_sample),
            queueMode = TextToSpeech.QUEUE_FLUSH,
            queueIfNotReady = true
        )
        // 엔진 초기화 실패 등으로 발화 요청이 아예 안 됐으면 곧바로 다시 누를 수 있게 한다.
        if (!spoken && !helper.hasPendingOrActiveSpeech) {
            ttsPreviewBusy = false
        }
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

        val tts = prefs.ttsSettings()
        spinnerTtsEngine.setSelection(engineIndexFromPreference(tts.enginePreference))
        seekTtsRate.progress = ttsProgressFromRate(tts.speechRate)
        seekTtsPitch.progress = ttsProgressFromPitch(tts.pitch)
        selectedTtsVoiceName = tts.voiceName
        updateTtsValueLabels()
        updateTtsVoiceLabel()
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
        val ttsSettings = currentUiTtsSettings().clamped()
        prefs.applyTtsSettings(ttsSettings)
        ttsHelper?.updateSettings(ttsSettings)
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

    /** v1.2.0: PEM 파일 선택(SAF)으로 고른 파일을 읽는다(최대 [MAX_PEM_FILE_BYTES]). 실패 시 null. */
    private fun readPemFileText(uri: Uri): String? {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(4_096)
                val out = java.io.ByteArrayOutputStream()
                while (out.size() <= MAX_PEM_FILE_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                val bytes = out.toByteArray()
                String(bytes, 0, minOf(bytes.size, MAX_PEM_FILE_BYTES), Charsets.UTF_8).trim()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun pemErrorString(error: VcpKeyError): Int = when (error) {
        VcpKeyError.EMPTY -> R.string.api_pem_error_empty
        VcpKeyError.NOT_PEM -> R.string.api_pem_error_not_pem
        VcpKeyError.UNSUPPORTED_BLOCK -> R.string.api_pem_error_unsupported
        VcpKeyError.INVALID_DER -> R.string.api_pem_error_invalid_der
        VcpKeyError.NOT_P256 -> R.string.api_pem_error_not_p256
        VcpKeyError.INVALID_PRIVATE_KEY -> R.string.api_pem_error_invalid_key
        VcpKeyError.PUBLIC_KEY_MISMATCH -> R.string.api_pem_error_public_mismatch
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
        val tilPrivateKey = view.findViewById<TextInputLayout>(R.id.tilApiPrivateKey)
        val etPrivateKey = view.findViewById<TextInputEditText>(R.id.etApiPrivateKey)
        val btnPickPem = view.findViewById<MaterialButton>(R.id.btnApiPickPem)
        val tvSigning = view.findViewById<TextView>(R.id.tvApiSigningStatus)
        val tilProxy = view.findViewById<TextInputLayout>(R.id.tilApiProxy)
        val etProxy = view.findViewById<TextInputEditText>(R.id.etApiProxy)
        val tvMessage = view.findViewById<TextView>(R.id.tvApiMessage)
        val btnTest = view.findViewById<MaterialButton>(R.id.btnApiTest)
        val btnSave = view.findViewById<MaterialButton>(R.id.btnApiSave)
        val btnClose = view.findViewById<ImageButton>(R.id.btnApiClose)

        val secureStore = TeslaSecureStore(this)
        var config = TeslaApiConfig(
            regionKey = prefs.teslaRegionKey,
            clientId = prefs.teslaClientId,
            vinInput = prefs.teslaVehicleInput,
            proxyUrl = prefs.teslaCommandProxyUrl,
            hasClientSecret = secureStore.hasSecret(TeslaSecureStore.KEY_CLIENT_SECRET),
            hasRefreshToken = secureStore.hasSecret(TeslaSecureStore.KEY_REFRESH_TOKEN),
            connectionVerified = prefs.teslaConnectionVerified,
            hasPrivateKeyPem = secureStore.hasSecret(TeslaSecureStore.KEY_VEHICLE_PRIVATE_KEY_PEM)
        )

        val regions = TeslaRegion.entries
        val regionLabels = listOf(
            getString(R.string.api_region_na),
            getString(R.string.api_region_eu),
            getString(R.string.api_region_cn)
        )
        spinnerRegion.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, regionLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinnerRegion.setSelection(TeslaRegion.fromKey(config.regionKey).ordinal.coerceIn(0, regions.size - 1))

        // 저장된 값은 그대로 채운다. 비밀값은 저장 여부만 안내하고 실제 값은 비운 채로 둔다.
        etClientId.setText(config.clientId)
        etVin.setText(config.vinInput)
        etProxy.setText(config.proxyUrl)
        listOf(tilClientId, tilClientSecret, tilRefreshToken, tilPrivateKey, tilProxy).forEach { it.error = null }
        tvMessage.text = ""

        fun applySecretPlaceholders() {
            val placeholder = getString(R.string.api_secret_saved_placeholder)
            tilClientSecret.placeholderText = if (config.hasClientSecret) placeholder else null
            tilClientSecret.helperText = if (config.hasClientSecret) getString(R.string.api_secret_saved_hint) else null
            tilRefreshToken.placeholderText = if (config.hasRefreshToken) placeholder else null
            tilRefreshToken.helperText = if (config.hasRefreshToken) getString(R.string.api_secret_saved_hint) else null
            tilPrivateKey.placeholderText = if (config.hasPrivateKeyPem) placeholder else null
            tilPrivateKey.helperText = if (config.hasPrivateKeyPem) {
                getString(R.string.api_secret_saved_hint)
            } else {
                getString(R.string.api_private_key_hint)
            }
        }

        fun applySigningStatus() {
            val textRes: Int
            val colorRes: Int
            when (config.signingStatus) {
                SigningStatus.DIRECT -> {
                    textRes = R.string.api_signing_direct
                    colorRes = R.color.success
                }
                SigningStatus.PROXY -> {
                    textRes = if (config.hasPrivateKeyPem) R.string.api_signing_proxy_and_direct else R.string.api_signing_proxy
                    colorRes = R.color.primary
                }
                SigningStatus.NONE -> {
                    textRes = R.string.api_signing_none
                    colorRes = R.color.text_secondary
                }
            }
            tvSigning.setText(textRes)
            tvSigning.setTextColor(ContextCompat.getColor(this, colorRes))
        }

        fun applyStatus(status: ApiStatus) {
            val textRes: Int
            val bgRes: Int
            val colorRes: Int
            when (status) {
                ApiStatus.CONNECTED -> {
                    textRes = R.string.api_status_connected_auto
                    bgRes = R.drawable.bg_pill_success
                    colorRes = R.color.pill_success_text
                }
                ApiStatus.STORED -> {
                    textRes = R.string.api_status_stored
                    bgRes = R.drawable.bg_pill_primary
                    colorRes = R.color.pill_primary_text
                }
                ApiStatus.ERROR -> {
                    textRes = R.string.api_status_error
                    bgRes = R.drawable.bg_pill_error
                    colorRes = R.color.pill_error_text
                }
                ApiStatus.UNSET -> {
                    textRes = R.string.api_status_unset
                    bgRes = R.drawable.bg_pill_neutral
                    colorRes = R.color.pill_neutral_text
                }
            }
            tvApiStatus.setText(textRes)
            tvApiStatus.setBackgroundResource(bgRes)
            tvApiStatus.setTextColor(ContextCompat.getColor(this, colorRes))
        }

        applySecretPlaceholders()
        applyStatus(config.status)
        applySigningStatus()

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(true)
            .create()

        dialog.setOnDismissListener {
            if (apiPemEditTarget === etPrivateKey) apiPemEditTarget = null
        }
        btnClose.setOnClickListener { dialog.dismiss() }
        btnPickPem.setOnClickListener {
            apiPemEditTarget = etPrivateKey
            try {
                pemPickerLauncher.launch(arrayOf("*/*"))
            } catch (e: Exception) {
                apiPemEditTarget = null
                Toast.makeText(this, R.string.api_pem_file_read_failed, Toast.LENGTH_SHORT).show()
            }
        }

        btnSave.setOnClickListener {
            val draft = TeslaApiDraft(
                regionKey = (regions.getOrNull(spinnerRegion.selectedItemPosition) ?: TeslaRegion.NORTH_AMERICA).key,
                clientId = etClientId.text?.toString(),
                clientSecretInput = etClientSecret.text?.toString(),
                refreshTokenInput = etRefreshToken.text?.toString(),
                vinInput = etVin.text?.toString(),
                proxyUrl = etProxy.text?.toString(),
                privateKeyPemInput = etPrivateKey.text?.toString()
            )
            val save = config.save(draft)
            val errs = save.errors
            tilClientId.error = if (SettingsValidator.ApiField.CLIENT_ID in errs) getString(R.string.api_error_client_id) else null
            tilClientSecret.error = if (SettingsValidator.ApiField.CLIENT_SECRET in errs) getString(R.string.api_error_client_secret) else null
            tilRefreshToken.error = if (SettingsValidator.ApiField.REFRESH_TOKEN in errs) getString(R.string.api_error_refresh_token) else null
            tilPrivateKey.error = save.privateKeyError?.let { getString(pemErrorString(it)) }
            tilProxy.error = if (SettingsValidator.ApiField.PROXY_URL in errs) getString(R.string.api_error_proxy) else null
            if (!save.isValid) return@setOnClickListener

            // 입력한 새 비밀값이 있을 때만 덮어쓴다(비어 있으면 저장된 값 유지).
            var storeOk = true
            save.clientSecretToStore?.let { secret ->
                if (secureStore.putSecret(TeslaSecureStore.KEY_CLIENT_SECRET, secret)) {
                    etClientSecret.setText("")
                } else {
                    storeOk = false
                }
            }
            save.refreshTokenToStore?.let { token ->
                if (secureStore.putSecret(TeslaSecureStore.KEY_REFRESH_TOKEN, token)) {
                    etRefreshToken.setText("")
                    repository.onRefreshTokenChanged()
                } else {
                    storeOk = false
                }
            }
            save.privateKeyPemToStore?.let { pem ->
                if (secureStore.putSecret(TeslaSecureStore.KEY_VEHICLE_PRIVATE_KEY_PEM, pem)) {
                    etPrivateKey.setText("")
                } else {
                    storeOk = false
                }
            }
            if (!storeOk) {
                Toast.makeText(this, R.string.api_store_failed_toast, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            config = save.config
            prefs.teslaClientId = config.clientId
            prefs.teslaRegionKey = config.regionKey
            prefs.applyTeslaVehicleInput(config.vinInput)
            prefs.teslaCommandProxyUrl = config.proxyUrl
            prefs.teslaEnabled = true
            prefs.teslaConnectionVerified = config.connectionVerified
            applySecretPlaceholders()
            applyStatus(config.status)
            applySigningStatus()
            tvMessage.text = ""
            Toast.makeText(this, R.string.api_saved_toast, Toast.LENGTH_SHORT).show()
            refreshVehicleOnline()
        }

        btnTest.setOnClickListener {
            if (!config.hasStoredCredentials) {
                tvMessage.setText(R.string.api_need_save_first)
                applyStatus(ApiStatus.UNSET)
                return@setOnClickListener
            }
            tvMessage.setText(R.string.api_testing)
            btnTest.isEnabled = false
            executor.execute {
                val check = repository.checkConnection()
                runOnUi {
                    btnTest.isEnabled = true
                    if (check.success) {
                        config = config.withConnectionVerified(true)
                        prefs.teslaConnectionVerified = true
                        applyStatus(ApiStatus.CONNECTED)
                        tvMessage.setTextColor(ContextCompat.getColor(this, R.color.success))
                        tvMessage.text = getString(R.string.api_test_ok_format, check.message)
                        check.data?.let { renderVehicle(it) }
                    } else {
                        config = config.withConnectionVerified(false)
                        prefs.teslaConnectionVerified = false
                        applyStatus(ApiStatus.ERROR)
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
        private const val MAX_RECORD_ROWS = 50
        private const val MAX_PEM_FILE_BYTES = 16 * 1024
        private const val TTS_PREVIEW_COOLDOWN_MS = 1_200L
    }
}
