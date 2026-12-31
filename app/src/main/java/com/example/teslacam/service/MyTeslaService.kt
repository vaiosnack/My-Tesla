package com.example.teslacam.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.teslacam.R
import com.example.teslacam.briefing.AutoBriefingCoordinator
import com.example.teslacam.briefing.BriefingEngine
import com.example.teslacam.briefing.BtConnectSessionPolicy
import com.example.teslacam.briefing.DepartureBriefingGate
import com.example.teslacam.briefing.DriveStartDetector
import com.example.teslacam.data.AppPreferences
import com.example.teslacam.data.BriefingTriggerMode
import com.example.teslacam.tesla.LastLocationCache
import com.example.teslacam.tesla.ParkingSnapshotHelper
import com.example.teslacam.tesla.TeslaFileStore
import com.example.teslacam.tesla.TeslaNotifier
import com.example.teslacam.ui.MainActivity
import com.example.teslacam.util.BluetoothConnectionChecker
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 마이테슬라 포그라운드 서비스.
 *
 * - 알림이 ON일 때 실행된다(기본 OFF — 차량 블루투스에 탑승하면 자동 ON, 하차하면 자동 OFF).
 * - 1.5초 간격 GPS 위치로 속도를 확인해 「운전 시작」 브리핑 트리거와 주행 요약 기록을 처리한다.
 * - 브리핑은 시작되는 그 순간에만 실시간으로 읽어 TTS로 안내하고 저장하지 않는다.
 * - 서비스가 끝나면 주행 요약을 기록에 남기고 주차 위치 저장을 시도한다.
 */
class MyTeslaService : Service() {

    private lateinit var prefs: AppPreferences
    private lateinit var ttsHelper: TtsHelper
    private lateinit var notificationManager: NotificationManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var tripTracker: TripTracker

    private val mainHandler = Handler(Looper.getMainLooper())
    private val driveStartDetector = DriveStartDetector()
    private val autoBriefing = AutoBriefingCoordinator(DepartureBriefingGate(BRIEFING_COOLDOWN_MS))
    private var briefingExecutor: ExecutorService? = null
    private var locationUpdatesStarted = false
    private var foregroundStarted = false
    private var destroyed = false
    private var briefingInProgress = false
    private var manualStopRequested = false

    /**
     * v1.2.4: 이 서비스 세션이 실제 차량 BT 연결 이벤트(fromBtConnect=true)로 시작/알림됐는지.
     * true면 BluetoothReceiver가 실제 BT 연결을 확인했다는 뜻이므로, A2DP/HEADSET 프로필 재조회가
     * false여도 25초 폴백을 허용하고 BT 명시적 해제(onDestroy·ACTION_STOP) 전까지 유지한다.
     */
    private var btConnectOriginated = false

    /**
     * v1.2.5: 차량 BT 연결 음성 안내 예약 상태.
     * [btAnnouncementRequestedAtMs]는 이번 연결에서 안내를 요청한 시각(없으면 0)로,
     * 이 창 안에 준비되는 브리핑은 QUEUE_ADD로 이어 말해 안내를 자르지 않는다.
     */
    private var btAnnouncementScheduled = false
    private var btAnnouncementRequestedAtMs = 0L

    private val btAnnouncementRunnable = Runnable {
        btAnnouncementScheduled = false
        if (destroyed) return@Runnable
        speakBtAnnouncementNow()
    }

    /** v1.2.4: 서비스 TTS 상태를 logcat으로도 남겨 무음 원인을 진단할 수 있게 한다. */
    private val serviceTtsListener = object : TtsListener {
        override fun onTtsReady() { Log.i(TAG, "TTS 준비 완료") }
        override fun onTtsIssue(message: String) { Log.w(TAG, "TTS 상태 이상: $message") }
        override fun onTtsQueued() { Log.i(TAG, "TTS 준비 전 — 발화 대기 등록") }
        override fun onTtsStarted() { Log.i(TAG, "TTS 발화 시작") }
        override fun onTtsError(message: String) { Log.w(TAG, "TTS 오류: $message") }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(locationResult: LocationResult) {
            val location = locationResult.lastLocation ?: return
            handleLocation(location)
        }
    }

    private val fallbackTick = object : Runnable {
        override fun run() {
            if (destroyed) return
            val now = SystemClock.elapsedRealtime()
            if (driveStartDetector.isArmed && !driveStartDetector.hasTriggered) {
                // v1.2.4: fromBtConnect 세션은 프로필 재조회가 false여도 폴백 허용을 유지한다.
                refreshFallbackAllowed()
                if (driveStartDetector.onTick(now)) {
                    triggerAutoBriefing()
                }
                mainHandler.postDelayed(this, FALLBACK_TICK_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        prefs = AppPreferences(this)
        ttsHelper = TtsHelper(this, serviceTtsListener)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        tripTracker = TripTracker()
        briefingExecutor = Executors.newSingleThreadExecutor()
        createNotificationChannel()
        TeslaNotifier.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // 사용자가 알림의 「중지」를 직접 누른 경우: 같은 연결이 유지되는 동안 자동으로 다시 켜지 않는다.
                manualStopRequested = true
                btConnectOriginated = false
                prefs.autoStartManualStop = true
                prefs.alertsEnabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                if (foregroundStarted) updateNotification() else stopSelf()
                return START_NOT_STICKY
            }
            ACTION_BRIEFING -> {
                if (!ensureForeground()) return START_NOT_STICKY
                // 수동 브리핑 요청으로 서비스를 처음 켰을 때는 「운전 시작」 자동 트리거를 무장하지 않는다.
                begin(armDriveStart = false)
                triggerManualBriefing()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (!ensureForeground()) return START_NOT_STICKY
                prefs.alertsEnabled = true
                // v1.2.4: BluetoothReceiver가 실제 차량 BT 연결 이벤트에서 보낸 요청인지 전달받는다.
                val fromBtConnect = intent?.getBooleanExtra(EXTRA_FROM_BT_CONNECT, false) == true
                // v1.2.5: 실제 BT 연결 이벤트(BluetoothReceiver)가 보낸 요청일 때만 연결 음성 안내를 낸다.
                // (BootReceiver·앱 열기·스위치 ON의 fromBtConnect=true는 새 연결이 아니므로 안내하지 않는다.)
                val announceBtConnect = intent?.getBooleanExtra(EXTRA_ANNOUNCE_BT_CONNECT, false) == true
                begin(armDriveStart = true, fromBtConnect = fromBtConnect, announceBtConnect = announceBtConnect)
            }
            else -> {
                if (!ensureForeground()) return START_NOT_STICKY
                prefs.alertsEnabled = true
                begin()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        running = false
        btConnectOriginated = false
        btAnnouncementScheduled = false
        btAnnouncementRequestedAtMs = 0L
        val manualStop = manualStopRequested || manualStopRequestedStatic
        manualStopRequestedStatic = false
        // v1.2.2: 사용자가 수동으로 끈 경우 주행 중 좌표를 주차 위치로 덮어쓰지 않는다.
        if (ServiceStopPolicy.shouldSaveParkingSnapshotOnDestroy(manualStop)) {
            try {
                ParkingSnapshotHelper.saveOnServiceDestroy(this)
            } catch (e: Exception) {
                Log.w(TAG, "서비스 종료 주차 스냅샷 저장 실패", e)
            }
        } else {
            Log.i(TAG, "수동 중지로 서비스 종료 — 주차 위치 스냅샷 저장 생략")
        }
        try {
            if (tripTracker.isActive) {
                tripTracker.setEndBattery(runCatching { TeslaFileStore(this).loadCachedVehicleData()?.batteryPercent }.getOrNull())
                tripTracker.finish()?.let { TripHistoryStore.getInstance(this).add(it) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "주행 기록 저장 실패", e)
        }
        if (locationUpdatesStarted) {
            fusedLocationClient.removeLocationUpdates(locationCallback)
            locationUpdatesStarted = false
        }
        mainHandler.removeCallbacksAndMessages(null)
        driveStartDetector.disarm()
        briefingExecutor?.shutdownNow()
        briefingExecutor = null
        ttsHelper.shutdown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // 포그라운드 알림
    // ---------------------------------------------------------------------

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun ensureForeground(): Boolean {
        if (foregroundStarted) {
            updateNotification()
            return true
        }
        return try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), serviceType)
            foregroundStarted = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForeground 실패", e)
            stopSelf()
            false
        }
    }

    private fun updateNotification() {
        if (!foregroundStarted || destroyed) return
        notificationManager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, MyTeslaService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tesla)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text_on))
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_stop, getString(R.string.notification_action_stop), stopPendingIntent)
            .build()
    }

    // ---------------------------------------------------------------------
    // 시작
    // ---------------------------------------------------------------------

    private fun begin(
        armDriveStart: Boolean = true,
        fromBtConnect: Boolean = false,
        announceBtConnect: Boolean = false
    ) {
        val btSessionPreviouslyActive = btConnectOriginated
        if (fromBtConnect) btConnectOriginated = true
        // v1.2.5: dedupe를 통과한 실제 차량 BT 연결마다 음성 안내를 한 번 예약한다.
        // 서비스가 새로 시작되든 이미 실행 중이든(fromBtConnect 재수신) 동일하게 발화한다.
        if (announceBtConnect) scheduleBtConnectedAnnouncement()
        if (locationUpdatesStarted) {
            // v1.2.4: 서비스가 이미 실행 중일 때 차량 BT 연결(fromBtConnect=true)이 다시 들어오면
            // (앱에서 알림을 켜 둔 채 차에 타거나, 직전 하차 이벤트를 놓친 채 재연결)
            // 즉시 빠져나가지 말고 재무장·BT_CONNECT 트리거 경로를 타게 한다.
            if (armDriveStart && fromBtConnect) {
                handleBtConnectWhileRunning(btSessionPreviouslyActive)
            }
            return
        }
        if (!hasLocationPermission()) {
            Log.w(TAG, "위치 권한이 없어 서비스를 종료합니다.")
            stopSelf()
            return
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LOCATION_INTERVAL_MS)
            .setMinUpdateIntervalMillis(LOCATION_INTERVAL_MS)
            .setMinUpdateDistanceMeters(0f)
            .setWaitForAccurateLocation(false)
            .build()
        try {
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            locationUpdatesStarted = true
        } catch (e: SecurityException) {
            Log.e(TAG, "위치 업데이트 권한 거부", e)
            stopSelf()
            return
        }
        if (!tripTracker.isActive) {
            val cachedBattery = runCatching { TeslaFileStore(this).loadCachedVehicleData()?.batteryPercent }.getOrNull()
            tripTracker.start(System.currentTimeMillis(), cachedBattery)
        }

        if (!armDriveStart) return
        val now = SystemClock.elapsedRealtime()
        when (prefs.briefingTriggerMode) {
            BriefingTriggerMode.BT_CONNECT -> triggerAutoBriefing()
            BriefingTriggerMode.DRIVE_START -> {
                // v1.2.4: fromBtConnect로 시작됐으면 프로필 재조회가 false여도(바인딩 직후) 폴백을 허용한다.
                val connectedNow = BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)
                val allowFallback = BtConnectSessionPolicy.fallbackAllowed(btConnectOriginated, connectedNow)
                if (!allowFallback) {
                    Log.i(TAG, "차량 BT 연결이 확인되지 않아 운전 시작 감지를 무장하되 25초 폴백은 막습니다.")
                }
                driveStartDetector.arm(now, allowFallback = allowFallback)
                mainHandler.removeCallbacks(fallbackTick)
                mainHandler.postDelayed(fallbackTick, FALLBACK_TICK_MS)
            }
            BriefingTriggerMode.MANUAL -> Unit
        }
    }

    /**
     * v1.2.4: 서비스가 이미 실행 중인 상태에서 차량 BT 연결(fromBtConnect=true)이 다시 들어온 경우.
     * 「운전 시작」이면 감지를 다시 무장하고, 「BT 연결 시」면 브리핑을 즉시 시도한다.
     */
    private fun handleBtConnectWhileRunning(btSessionPreviouslyActive: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val action = BtConnectSessionPolicy.rearmAction(
            mode = prefs.briefingTriggerMode,
            alreadySpokenThisSession = autoBriefing.hasSpokenThisSession,
            btConnectSessionActive = btSessionPreviouslyActive,
            detectorArmed = driveStartDetector.isArmed,
            detectorTriggered = driveStartDetector.hasTriggered
        )
        when (action) {
            BtConnectSessionPolicy.RearmAction.TRIGGER_NOW -> {
                Log.i(TAG, "실행 중 서비스에 차량 BT 연결 수신 — BT 연결 브리핑 트리거")
                triggerAutoBriefing()
            }
            BtConnectSessionPolicy.RearmAction.ARM -> {
                Log.i(TAG, "실행 중 서비스에 차량 BT 연결 수신 — 운전 시작 감지 재무장(폴백 허용)")
                driveStartDetector.arm(now, allowFallback = true)
                mainHandler.removeCallbacks(fallbackTick)
                mainHandler.postDelayed(fallbackTick, FALLBACK_TICK_MS)
            }
            BtConnectSessionPolicy.RearmAction.ENSURE_FALLBACK -> {
                // 같은 연결의 늦은 프로필 이벤트 — 무장 시각은 유지하고 폴백 허용만 보장한다.
                driveStartDetector.setFallbackAllowed(true)
            }
            BtConnectSessionPolicy.RearmAction.NONE -> {
                Log.i(TAG, "실행 중 서비스 차량 BT 연결 수신 — 추가 재무장 없음(수동 모드 또는 이미 발화)")
            }
        }
    }

    /** v1.2.4: 프로필 재조회 결과로 폴백 허용 여부를 갱신한다. fromBtConnect 세션은 유지한다. */
    private fun refreshFallbackAllowed() {
        val connectedNow = BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)
        driveStartDetector.setFallbackAllowed(
            BtConnectSessionPolicy.fallbackAllowed(btConnectOriginated, connectedNow)
        )
    }

    private fun handleLocation(location: Location) {
        val speedMps = if (location.hasSpeed()) location.speed.toDouble() else null
        val speedKmh = speedMps?.times(3.6)
        LastLocationCache.record(
            lat = location.latitude,
            lon = location.longitude,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
            speedMps = speedMps,
            timeMillis = if (location.time > 0L) location.time else System.currentTimeMillis()
        )
        tripTracker.onLocation(
            lat = location.latitude,
            lon = location.longitude,
            speedKmh = speedKmh?.toFloat(),
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null
        )
        if (prefs.briefingTriggerMode == BriefingTriggerMode.DRIVE_START &&
            driveStartDetector.isArmed && !driveStartDetector.hasTriggered
        ) {
            refreshFallbackAllowed()
            if (driveStartDetector.onLocation(speedKmh, SystemClock.elapsedRealtime())) {
                triggerAutoBriefing()
            }
        }
    }

    // ---------------------------------------------------------------------
    // 브리핑(실시간 — 저장하지 않음)
    // ---------------------------------------------------------------------

    /**
     * 자동 트리거(운전 시작·BT 연결) 브리핑.
     * v1.2.2: 같은 주행(서비스 인스턴스)에서는 정확히 1회만 울리고, 서비스가 재시작돼도
     * 30분([BRIEFING_COOLDOWN_MS]) 안에는 다시 울리지 않는다.
     */
    private fun triggerAutoBriefing() {
        val nowWall = System.currentTimeMillis()
        when (autoBriefing.decide(nowWall, prefs.lastDepartureBriefingAtMillis)) {
            DepartureBriefingGate.Decision.SPEAK -> Unit
            DepartureBriefingGate.Decision.SKIP_ALREADY_SPOKEN -> {
                Log.i(TAG, "이번 주행에서 자동 브리핑은 이미 처리되어 건너뜀")
                return
            }
            DepartureBriefingGate.Decision.SKIP_COOLDOWN -> {
                Log.i(TAG, "자동 브리핑 쿨다운(30분)으로 건너뜀: ${nowWall - prefs.lastDepartureBriefingAtMillis}ms 경과")
                return
            }
        }
        // v1.2.4: 여기서 쿨다운 시각을 미리 기록하지 않는다. 실제 TTS 발화 요청이 성공해야만
        // runBriefing(auto = true)이 기록하므로, 생성 실패·빈 문장·TTS 거절 시 다음 트리거에서 재시도된다.
        runBriefing(auto = true)
    }

    /** 사용자가 직접 누른 수동 브리핑 — 쿨다운·자동 브리핑 세션 상태와 무관하게 즉시 실행한다. */
    private fun triggerManualBriefing() {
        // v1.2.4: 수동 브리핑은 lastDepartureBriefingAtMillis·자동 브리핑 게이트를 건드리지 않는다.
        runBriefing(auto = false)
    }

    private fun runBriefing(auto: Boolean) {
        if (briefingInProgress || destroyed) {
            if (auto) completeAutoBriefing(false)
            return
        }
        val executor = briefingExecutor
        if (executor == null) {
            if (auto) completeAutoBriefing(false)
            return
        }
        briefingInProgress = true
        executor.execute {
            val result = try {
                BriefingEngine.build(applicationContext, prefs)
            } catch (e: Exception) {
                Log.w(TAG, "브리핑 생성 실패(생략): ${e.javaClass.simpleName}")
                null
            }
            mainHandler.post {
                briefingInProgress = false
                if (destroyed) return@post
                if (result == null) {
                    Log.w(TAG, "브리핑 생성 결과가 없어 발화하지 않음")
                    if (auto) completeAutoBriefing(false)
                    return@post
                }
                if (result.hasSpeech) {
                    ttsHelper.updateSettings(prefs.ttsSettings())
                    // v1.2.5: BT 연결 안내가 방금 요청됐으면 안내를 먼저 큐에 넣고
                    // 브리핑은 QUEUE_ADD로 이어 말해 안내가 잘리지 않게 한다.
                    val queueAfterAnnouncement = prepareQueueAfterBtAnnouncement()
                    val queueMode = if (queueAfterAnnouncement) {
                        TextToSpeech.QUEUE_ADD
                    } else {
                        TextToSpeech.QUEUE_FLUSH
                    }
                    val spoken = ttsHelper.speak(
                        result.speech,
                        queueMode = queueMode,
                        queueIfNotReady = true
                    )
                    val speechRequested = spoken || ttsHelper.hasPendingOrActiveSpeech
                    if (auto) {
                        // v1.2.4: 실제 발화 요청이 성공했을 때만 30분 쿨다운 시각을 기록한다.
                        // 실패하면 시각을 남기지 않고 같은 세션의 다음 트리거에서 다시 시도한다.
                        val recordedAt = completeAutoBriefing(speechRequested)
                        if (recordedAt != null) {
                            prefs.lastDepartureBriefingAtMillis = recordedAt
                        }
                    }
                    Log.i(TAG, "브리핑 발화 요청(auto=$auto): started=$spoken, pending=${ttsHelper.hasPendingOrActiveSpeech}, sources=${result.sourceSummary}")
                } else {
                    Log.w(TAG, "브리핑 문장이 비어 있어 발화하지 않음")
                    if (auto) completeAutoBriefing(false)
                }
                result.safetyWarning?.let { TeslaNotifier.notifySafety(this, it) }
            }
        }
    }

    /**
     * v1.2.4: 자동 브리핑 시도의 성공/실패를 게이트와 쿨다운에 반영한다.
     * 성공 시에만 쿨다운 시각(ms)을 돌려주고, 실패 시에는 게이트를 다시 열어 재시도할 수 있게 한 뒤
     * 「운전 시작」 모드에서는 감지를 다시 무장해 다음 폴백/주행 속도에서 다시 시도한다.
     */
    private fun completeAutoBriefing(speechRequested: Boolean): Long? {
        val recordedAt = autoBriefing.completeAttempt(speechRequested, System.currentTimeMillis())
        if (recordedAt == null && !destroyed &&
            prefs.briefingTriggerMode == BriefingTriggerMode.DRIVE_START &&
            driveStartDetector.isArmed
        ) {
            val now = SystemClock.elapsedRealtime()
            val connectedNow = BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)
            val allowFallback = BtConnectSessionPolicy.fallbackAllowed(btConnectOriginated, connectedNow)
            driveStartDetector.arm(now, allowFallback = allowFallback)
            mainHandler.removeCallbacks(fallbackTick)
            mainHandler.postDelayed(fallbackTick, FALLBACK_TICK_MS)
            Log.i(TAG, "자동 브리핑 실패 — 운전 시작 감지 재무장(폴백 허용=$allowFallback)")
        }
        return recordedAt
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------------
    // v1.2.5: 차량 블루투스 연결 음성 안내
    // ---------------------------------------------------------------------

    /** A2DP 연결 직후 차량 오디오 라우팅을 위한 짧은 지연 뒤 한 번 발화하도록 예약한다. */
    private fun scheduleBtConnectedAnnouncement() {
        btAnnouncementRequestedAtMs = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacks(btAnnouncementRunnable)
        btAnnouncementScheduled = true
        mainHandler.postDelayed(btAnnouncementRunnable, BtConnectAnnouncePolicy.ANNOUNCE_DELAY_MS)
        Log.i(TAG, "차량 BT 연결 음성 안내 예약(${BtConnectAnnouncePolicy.ANNOUNCE_DELAY_MS}ms 뒤)")
    }

    /** 차량 BT 연결 안내 문장을 기존 서비스 TtsHelper(설정의 음성·속도·볼륨/스트림)로 발화한다. */
    private fun speakBtAnnouncementNow() {
        if (destroyed) return
        ttsHelper.updateSettings(prefs.ttsSettings())
        val spoken = ttsHelper.speak(
            getString(R.string.bt_connected_tts_message),
            queueMode = TextToSpeech.QUEUE_FLUSH,
            queueIfNotReady = true
        )
        Log.i(TAG, "차량 BT 연결 음성 안내 요청: started=$spoken, pending=${ttsHelper.hasPendingOrActiveSpeech}")
    }

    /**
     * v1.2.5: BT 연결 안내 창 안에서 브리핑을 말하려는 경우.
     * 예약된 안내가 아직 발화 전이면 지금 먼저 요청해 큐 맨 앞에 넣고,
     * 브리핑은 QUEUE_ADD로 이어 말하게 한다(반환값 true).
     */
    private fun prepareQueueAfterBtAnnouncement(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val inWindow = BtConnectAnnouncePolicy.isAnnouncementWindow(btAnnouncementRequestedAtMs, now)
        if (!BtConnectAnnouncePolicy.briefingShouldQueueAfterAnnouncement(inWindow)) return false
        if (btAnnouncementScheduled) {
            mainHandler.removeCallbacks(btAnnouncementRunnable)
            btAnnouncementScheduled = false
            speakBtAnnouncementNow()
        }
        return true
    }

    companion object {
        private const val TAG = "MyTeslaService"

        const val ACTION_START = "com.example.teslacam.action.START"
        const val ACTION_STOP = "com.example.teslacam.action.STOP"
        const val ACTION_BRIEFING = "com.example.teslacam.action.BRIEFING"
        const val ACTION_REFRESH_NOTIFICATION = "com.example.teslacam.action.REFRESH_NOTIFICATION"

        /** v1.2.4: 실제 차량 BT 연결 이벤트(BluetoothReceiver)에서 보낸 시작 요청임을 알리는 extra. */
        const val EXTRA_FROM_BT_CONNECT = "com.example.teslacam.extra.FROM_BT_CONNECT"

        /** v1.2.5: 실제 차량 BT 연결 이벤트(BluetoothReceiver)이므로 연결 음성 안내도 발화하라는 extra. */
        const val EXTRA_ANNOUNCE_BT_CONNECT = "com.example.teslacam.extra.ANNOUNCE_BT_CONNECT"

        private const val CHANNEL_ID = "mytesla_alert_channel"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_OPEN_APP = 1002
        private const val REQUEST_STOP = 1003

        private const val LOCATION_INTERVAL_MS = 1_500L
        private const val FALLBACK_TICK_MS = 1_000L

        /** 같은 출발에서 서비스가 곧바로 재시작돼도 자동 브리핑을 중복하지 않는 간격(30분). */
        const val BRIEFING_COOLDOWN_MS = DepartureBriefingGate.DEFAULT_COOLDOWN_MS

        /** 시작 요청 직후 서비스 onCreate가 아직 안 된 짧은 유예 구간(ms). UI 상태 동기화에 쓴다. */
        private const val START_PENDING_WINDOW_MS = 5_000L

        @Volatile
        private var running = false

        /** 사용자가 스위치로 알림을 껐을 때(onCreate 전 stopService 포함) 수동 중지임을 표시. */
        @Volatile
        private var manualStopRequestedStatic = false

        @Volatile
        private var startRequestedAtMs = 0L

        fun isRunning(): Boolean = running

        /** startForegroundService 요청 직후 서비스가 아직 onCreate 전인 짧은 유예 구간인지. */
        fun isStartPending(): Boolean {
            val at = startRequestedAtMs
            if (at == 0L) return false
            val elapsed = SystemClock.elapsedRealtime() - at
            return elapsed in 0..START_PENDING_WINDOW_MS
        }

        fun start(
            context: Context,
            fromBtConnect: Boolean = false,
            announceBtConnect: Boolean = false
        ) {
            startRequestedAtMs = SystemClock.elapsedRealtime()
            val intent = Intent(context, MyTeslaService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_FROM_BT_CONNECT, fromBtConnect)
                .putExtra(EXTRA_ANNOUNCE_BT_CONNECT, announceBtConnect)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MyTeslaService::class.java))
        }

        /**
         * 사용자가 스위치를 직접 꺼서 서비스를 중지한다.
         * v1.2.2: 수동 중지 플래그를 세워 onDestroy에서 주차 위치 스냅샷을 저장하지 않게 한다.
         */
        fun stopByUser(context: Context) {
            if (!running) {
                context.stopService(Intent(context, MyTeslaService::class.java))
                return
            }
            manualStopRequestedStatic = true
            val intent = Intent(context, MyTeslaService::class.java).setAction(ACTION_STOP)
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "수동 중지 요청 실패 — stopService로 대체", e)
                context.stopService(Intent(context, MyTeslaService::class.java))
            }
        }

        /** 실행 중인 서비스에 한 번 브리핑을 요청한다. 서비스가 꺼져 있으면 false. */
        fun requestBriefing(context: Context): Boolean {
            if (!running) return false
            val intent = Intent(context, MyTeslaService::class.java).setAction(ACTION_BRIEFING)
            return try {
                context.startService(intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "브리핑 요청 실패", e)
                false
            }
        }

        fun refreshNotification(context: Context) {
            if (!running) return
            val intent = Intent(context, MyTeslaService::class.java).setAction(ACTION_REFRESH_NOTIFICATION)
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "알림 갱신 요청 실패", e)
            }
        }
    }
}
