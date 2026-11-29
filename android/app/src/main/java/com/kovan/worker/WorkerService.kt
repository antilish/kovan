package com.kovan.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Arka planda görev alan ön plan servisi. */
class WorkerService : Service(), EngineHost {

    companion object {
        const val ACTION_STOP = "com.kovan.worker.STOP"
        private const val CHANNEL_ID = "kovan_worker"
        private const val NOTIFICATION_ID = 1
        private const val MAX_TEMPERATURE_C = 45.0
        private const val MIN_BATTERY_PERCENT = 15
    }

    private var engine: WorkerEngine? = null
    private lateinit var prefs: Prefs
    private lateinit var probe: DeviceProbe

    private val lockGuard = Any()
    private var locksHeld = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotificationText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        probe = DeviceProbe(this, prefs.deviceId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "KOVAN worker", NotificationManager.IMPORTANCE_LOW,
            )
            channel.description = "Arka planda çalışan KOVAN görevleri"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() çağrısından sonra hemen ön plana geçmek zorunlu.
        // Android 12+ arka plandan başlatmayı engelleyebilir; çökmek yerine dur.
        try {
            enterForeground("Başlıyor…")
        } catch (e: Exception) {
            ServiceState.state = "Servis başlatılamadı: ${e.javaClass.simpleName}"
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val base = prefs.baseUrl
        val token = prefs.token
        if (base.isNullOrEmpty() || token.isNullOrEmpty()) {
            ServiceState.state = "Önce bilgisayara bağlan"
            stopSelf()
            return START_NOT_STICKY
        }

        if (engine == null) {
            ServiceState.running = true
            ServiceState.done = 0
            ServiceState.failed = 0
            ServiceState.state = "Başlıyor"
            engine = WorkerEngine(KovanClient(base, token), this).also { it.start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        engine?.stop()
        engine = null
        setLocks(false)
        ServiceState.running = false
        if (ServiceState.state.startsWith("Görev") || ServiceState.state.startsWith("Başlıyor")) {
            ServiceState.state = "Durdu"
        }
        super.onDestroy()
    }

    // ---- EngineHost ----
    override fun report(): Map<String, Any?> = probe.report()

    override fun pauseReason(): String? {
        val charging = probe.isCharging()
        val battery = probe.batteryLevel()
        val temperature = probe.temperatureC()

        val reason = when {
            prefs.onlyWhileCharging && charging != true -> "şarjda değil"
            temperature != null && temperature >= MAX_TEMPERATURE_C ->
                "cihaz çok sıcak (${temperature.toInt()}°C)"
            charging != true && battery != null && battery < MIN_BATTERY_PERCENT ->
                "pil düşük (%$battery)"
            else -> null
        }
        // Beklerken uyku kilidi tutup pili boşuna harcamayalım.
        setLocks(reason == null)
        return reason
    }

    override fun onState(text: String) {
        ServiceState.state = text
        updateNotification(text)
    }

    override fun onTaskDone(done: Int, failed: Int) {
        ServiceState.done = done
        ServiceState.failed = failed
    }

    override fun onUnauthorized() {
        prefs.clearPairing()
        ServiceState.state = "Eşleştirme geçersiz, yeniden bağlan"
        stopSelf()
    }

    // ---- yardımcılar ----
    private fun setLocks(held: Boolean) {
        synchronized(lockGuard) {
            if (held == locksHeld) return
            locksHeld = held
            if (held) {
                val power = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kovan:worker").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                @Suppress("DEPRECATION")
                wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                    ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "kovan:wifi")
                    ?.apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            } else {
                wakeLock?.let { if (it.isHeld) it.release() }
                wifiLock?.let { if (it.isHeld) it.release() }
                wakeLock = null
                wifiLock = null
            }
        }
    }

    private fun enterForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        lastNotificationText = text
    }

    private fun updateNotification(text: String) {
        if (text == lastNotificationText) return
        lastNotificationText = text
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, WorkerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

        @Suppress("DEPRECATION")
        return builder
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("KOVAN worker")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Durdur", stop)
            .build()
    }
}
