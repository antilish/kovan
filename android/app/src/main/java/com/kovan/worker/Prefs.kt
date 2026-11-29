package com.kovan.worker

import android.content.Context
import java.security.SecureRandom

/** Uygulamaya özel (diğer uygulamaların okuyamadığı) basit ayar deposu. */
class Prefs(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("kovan", Context.MODE_PRIVATE)

    var baseUrl: String?
        get() = prefs.getString("base_url", null)
        set(value) {
            prefs.edit().putString("base_url", value).apply()
        }

    var token: String?
        get() = prefs.getString("token", null)
        set(value) {
            prefs.edit().putString("token", value).apply()
        }

    var onlyWhileCharging: Boolean
        get() = prefs.getBoolean("only_charging", true)
        set(value) {
            prefs.edit().putBoolean("only_charging", value).apply()
        }

    val isPaired: Boolean
        get() = !token.isNullOrEmpty() && !baseUrl.isNullOrEmpty()

    var deviceId: String
        get() = prefs.getString("device_id", null) ?: newDeviceId()
        private set(value) {
            prefs.edit().putString("device_id", value).apply()
        }

    fun newDeviceId(): String {
        val bytes = ByteArray(3)
        SecureRandom().nextBytes(bytes)
        val id = "android-" + bytes.joinToString("") { "%02x".format(it) }
        deviceId = id
        return id
    }

    fun clearPairing() {
        prefs.edit().remove("token").apply()
    }
}

/** Servis ile ekran arasında paylaşılan anlık durum. */
object ServiceState {
    @Volatile var running: Boolean = false
    @Volatile var state: String = "Durdu"
    @Volatile var done: Int = 0
    @Volatile var failed: Int = 0
}
