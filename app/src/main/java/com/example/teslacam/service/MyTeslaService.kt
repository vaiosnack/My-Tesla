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
import com.example.teslacam.briefing.BriefingEngine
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
    private var briefingExecutor: ExecutorService? = null
    private var locationUpdatesStarted = false
    private var foregroundStarted = false
    private var destroyed = false
    private var briefingInProgress = false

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
        ttsHelper = TtsHelper(this)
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
                begin()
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
        try {
            ParkingSnapshotHelper.saveOnServiceDestroy(this)
        } catch (e: Exception) {
            Log.w(TAG, "서비스 종료 주차 스냅샷 저장 실패", e)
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

    private fun begin(armDriveStart: Boolean = true) {
        if (locationUpdatesStarted) return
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

        val now = SystemClock.elapsedRealtime()
        when (prefs.briefingTriggerMode) {
            BriefingTriggerMode.BT_CONNECT -> triggerAutoBriefing()
            BriefingTriggerMode.DRIVE_START -> {
                if (!armDriveStart) return
                // v1.2.1: 서비스가 실제로 실행됐다면(차량 BT 자동 시작·수동 알림 시작·재부팅 복원)
                // 「운전 시작」 감지를 무장한다. 예전에는 이 순간 BT 연결 판정이 한 번만 맞아야 해서,
                // 권한·타이밍·기기 미선택 등으로 판정이 어긋나면 자동 브리핑이 영구히 울리지 않았다.
                if (!BluetoothConnectionChecker.isTargetDeviceConnected(this, prefs)) {
                    Log.i(TAG, "차량 BT 연결 판정은 false이지만 서비스가 실행 중이므로 운전 시작 브리핑 감지를 무장합니다.")
                }
                driveStartDetector.arm(now)
                mainHandler.removeCallbacks(fallbackTick)
                mainHandler.postDelayed(fallbackTick, FALLBACK_TICK_MS)
            }
            BriefingTriggerMode.MANUAL -> Unit
        }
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
        tripTracker.onLocation(location.latitude, location.longitude, speedKmh?.toFloat())
        if (prefs.briefingTriggerMode == BriefingTriggerMode.DRIVE_START &&
            driveStartDetector.isArmed && !driveStartDetector.hasTriggered
        ) {
            if (driveStartDetector.onLocation(speedKmh, SystemClock.elapsedRealtime())) {
                triggerAutoBriefing()
            }
        }
    }

    // ---------------------------------------------------------------------
    // 브리핑(실시간 — 저장하지 않음)
    // ---------------------------------------------------------------------

    /** 자동 트리거(운전 시작·BT 연결) 브리핑. 같은 출발에서 5분 안에 다시 트리거되면 건너뛴다. */
    private fun triggerAutoBriefing() {
        val nowWall = System.currentTimeMillis()
        val last = prefs.lastDepartureBriefingAtMillis
        if (last > 0L && nowWall >= last && nowWall - last < BRIEFING_COOLDOWN_MS) {
            Log.i(TAG, "자동 브리핑 쿨다운(5분)으로 건너뜀: ${nowWall - last}ms 경과")
            return
        }
        prefs.lastDepartureBriefingAtMillis = nowWall
        runBriefing()
    }

    private fun triggerManualBriefing() {
        runBriefing()
    }

    private fun runBriefing() {
        if (briefingInProgress || destroyed) return
        val executor = briefingExecutor ?: return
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
                    return@post
                }
                if (result.hasSpeech) {
                    val spoken = ttsHelper.speak(
                        result.speech,
                        queueMode = TextToSpeech.QUEUE_FLUSH,
                        queueIfNotReady = true
                    )
                    Log.i(TAG, "자동 브리핑 발화 요청: started=$spoken, sources=${result.sourceSummary}")
                } else {
                    Log.w(TAG, "브리핑 문장이 비어 있어 발화하지 않음")
                }
                result.safetyWarning?.let { TeslaNotifier.notifySafety(this, it) }
            }
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "MyTeslaService"

        const val ACTION_START = "com.example.teslacam.action.START"
        const val ACTION_STOP = "com.example.teslacam.action.STOP"
        const val ACTION_BRIEFING = "com.example.teslacam.action.BRIEFING"
        const val ACTION_REFRESH_NOTIFICATION = "com.example.teslacam.action.REFRESH_NOTIFICATION"

        private const val CHANNEL_ID = "mytesla_alert_channel"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_OPEN_APP = 1002
        private const val REQUEST_STOP = 1003

        private const val LOCATION_INTERVAL_MS = 1_500L
        private const val FALLBACK_TICK_MS = 1_000L

        /** 같은 출발에서 서비스가 곧바로 재시작돼도 자동 브리핑을 중복하지 않는 간격(5분). */
        const val BRIEFING_COOLDOWN_MS = 5L * 60L * 1000L

        @Volatile
        private var running = false

        fun isRunning(): Boolean = running

        fun start(context: Context) {
            val intent = Intent(context, MyTeslaService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MyTeslaService::class.java))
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
