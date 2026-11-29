package com.kovan.worker

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build

/** Cihazın donanım ve pil durumunu KOVAN cihaz raporuna çevirir. */
class DeviceProbe(private val context: Context, private val deviceId: String) {

    private fun batteryIntent(): Intent? =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    fun batteryLevel(): Int? {
        val intent = batteryIntent() ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return level * 100 / scale
    }

    fun isCharging(): Boolean? {
        val intent = batteryIntent() ?: return null
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        if (plugged > 0) return true
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (status == -1) return null
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    /** Pil sıcaklığı (°C); okunamazsa null. */
    fun temperatureC(): Double? {
        val intent = batteryIntent() ?: return null
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (tenths == Int.MIN_VALUE) return null
        return tenths / 10.0
    }

    fun thermalStatus(): String? {
        val celsius = temperatureC() ?: return null
        return when {
            celsius < 38.0 -> "normal"
            celsius < 42.0 -> "warm"
            celsius < 45.0 -> "hot"
            else -> "critical"
        }
    }

    fun report(): Map<String, Any?> {
        val memory = ActivityManager.MemoryInfo()
        val activityManager =
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        activityManager?.getMemoryInfo(memory)
        val total = if (activityManager != null) memory.totalMem else null
        val available = if (total != null) minOf(memory.availMem, total) else null

        val tablet = context.resources.configuration.smallestScreenWidthDp >= 600
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()

        return mapOf(
            "device_id" to deviceId,
            "hostname" to "$manufacturer $model".trim().take(100).ifEmpty { null },
            "operating_system" to "Android",
            "os_version" to Build.VERSION.RELEASE,
            "architecture" to Build.SUPPORTED_ABIS.firstOrNull(),
            "processor_name" to Build.HARDWARE.orEmpty().take(100).ifEmpty { null },
            "cpu_cores" to maxOf(1, Runtime.getRuntime().availableProcessors()),
            // Android 8+ uygulamaların toplam CPU kullanımını okumasına izin vermez.
            "cpu_usage" to null,
            "total_ram" to total,
            "available_ram" to available,
            "gpu_information" to null,
            "supported_capabilities" to Compute.SUPPORTED_TYPES,
            "device_type" to if (tablet) "tablet" else "phone",
            "battery_level" to batteryLevel(),
            "is_charging" to isCharging(),
            "thermal_status" to thermalStatus(),
        )
    }
}
