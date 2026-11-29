package com.kovan.worker

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.io.IOException

class MainActivity : Activity() {

    private companion object {
        const val BG = 0xFF0E1116.toInt()
        const val SURFACE = 0xFF151A22.toInt()
        const val FIELD = 0xFF0F141B.toInt()
        const val BORDER = 0xFF232C39.toInt()
        const val TEXT = 0xFFE6E9EF.toInt()
        const val MUTED = 0xFF8B95A5.toInt()
        const val ACCENT = 0xFFF6B73C.toInt()
        const val GOOD = 0xFF3ECF8E.toInt()
        const val BAD = 0xFFEF5B5B.toInt()
        const val REQUEST_NOTIFICATIONS = 11
    }

    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var pairCard: LinearLayout
    private lateinit var runCard: LinearLayout
    private lateinit var addressInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var connectButton: Button
    private lateinit var pairMessage: TextView
    private lateinit var stateText: TextView
    private lateinit var detailText: TextView
    private lateinit var chargingSwitch: Switch
    private lateinit var toggleButton: Button

    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())

        prefs.baseUrl?.let { addressInput.setText(it) }
        handleLink(intent)
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresher)
    }

    override fun onPause() {
        handler.removeCallbacks(refresher)
        super.onPause()
    }

    // ---------------------------------------------------------------- arayüz
    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics,
    ).toInt()

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.setColor(color)
        drawable.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) drawable.setStroke(dp(1), strokeColor)
        return drawable
    }

    private fun label(
        text: String,
        sizeSp: Float = 14f,
        color: Int = TEXT,
        bold: Boolean = false,
    ): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(color)
        if (bold) view.setTypeface(view.typeface, Typeface.BOLD)
        return view
    }

    private fun input(hint: String): EditText {
        val view = EditText(this)
        view.hint = hint
        view.setHintTextColor(MUTED)
        view.setTextColor(TEXT)
        view.setSingleLine(true)
        view.background = rounded(FIELD, 10, BORDER)
        view.setPadding(dp(14), dp(12), dp(14), dp(12))
        return view
    }

    private fun button(text: String, primary: Boolean): Button {
        val view = Button(this)
        view.text = text
        view.isAllCaps = false
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        view.setTextColor(if (primary) 0xFF1A1405.toInt() else TEXT)
        view.setTypeface(view.typeface, Typeface.BOLD)
        view.background = if (primary) rounded(ACCENT, 12) else rounded(0xFF222B38.toInt(), 12, 0xFF2D3848.toInt())
        view.stateListAnimator = null
        return view
    }

    private fun card(): LinearLayout {
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.background = rounded(SURFACE, 16, BORDER)
        layout.setPadding(dp(18), dp(16), dp(18), dp(16))
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        params.topMargin = dp(14)
        layout.layoutParams = params
        return layout
    }

    private fun spaced(view: View, topDp: Int = 10): View {
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        params.topMargin = dp(topDp)
        view.layoutParams = params
        return view
    }

    private fun buildUi(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(28), dp(20), dp(28))

        root.addView(label("⬡  KOVAN", 28f, ACCENT, true))
        root.addView(label("Telefonunu hesaplama kümesine kat", 14f, MUTED))

        // --- bağlanma kartı
        pairCard = card()
        pairCard.addView(label("Bilgisayara bağlan", 17f, TEXT, true))
        pairCard.addView(
            spaced(
                label(
                    "Bilgisayarda KOVAN > Cihaz bağla sayfasını aç. QR kodu telefonun " +
                        "kamerasıyla okutup “KOVAN ile aç” seçeneğini seçersen alanlar " +
                        "kendiliğinden dolar. Elle girmek için bilgisayarın adresini " +
                        "ve ekrandaki kodu yaz.",
                    13f, MUTED,
                ),
                8,
            ),
        )
        addressInput = input("Bilgisayar adresi (örn. 192.168.1.20:8000)")
        addressInput.inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT
        pairCard.addView(spaced(addressInput, 14))
        codeInput = input("Eşleştirme kodu (ABCD-EFGH)")
        codeInput.inputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        pairCard.addView(spaced(codeInput, 10))
        connectButton = button("Bağlan ve başlat", true)
        connectButton.setOnClickListener { connect() }
        pairCard.addView(spaced(connectButton, 14))
        pairMessage = label("", 13f, BAD)
        pairCard.addView(spaced(pairMessage, 10))
        root.addView(pairCard)

        // --- çalışma kartı
        runCard = card()
        stateText = label("Durdu", 20f, ACCENT, true)
        runCard.addView(stateText)
        detailText = label("", 13f, MUTED)
        runCard.addView(spaced(detailText, 10))

        chargingSwitch = Switch(this)
        chargingSwitch.text = "Yalnızca şarjdayken çalış"
        chargingSwitch.setTextColor(TEXT)
        chargingSwitch.isChecked = prefs.onlyWhileCharging
        chargingSwitch.setOnCheckedChangeListener { _, checked -> prefs.onlyWhileCharging = checked }
        runCard.addView(spaced(chargingSwitch, 14))

        toggleButton = button("Başlat", true)
        toggleButton.setOnClickListener { toggleWorker() }
        runCard.addView(spaced(toggleButton, 14))

        val batteryButton = button("Pil optimizasyonunu kapat", false)
        batteryButton.setOnClickListener { openBatterySettings() }
        runCard.addView(spaced(batteryButton, 10))

        val unpairButton = button("Bağlantıyı kes", false)
        unpairButton.setOnClickListener { unpair() }
        runCard.addView(spaced(unpairButton, 10))
        root.addView(runCard)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(BG)
        scroll.isFillViewport = true
        scroll.addView(root)
        return scroll
    }

    // ---------------------------------------------------------------- eylemler
    private fun handleLink(source: Intent?) {
        val link: Uri = source?.data ?: return
        val parsed = Links.parse(link.toString())
        parsed.baseUrl?.let { addressInput.setText(it) }
        parsed.code?.let { codeInput.setText(it) }
        if (!prefs.isPaired && parsed.baseUrl != null && parsed.code != null) {
            connect()
        }
    }

    private fun connect() {
        val base = Links.normalizeBase(addressInput.text.toString())
        val code = codeInput.text.toString().trim()
        if (base == null) {
            pairMessage.text = "Adres geçersiz. Örnek: 192.168.1.20:8000"
            return
        }
        if (code.length < 4) {
            pairMessage.text = "Eşleştirme kodunu yaz."
            return
        }

        connectButton.isEnabled = false
        pairMessage.setTextColor(MUTED)
        pairMessage.text = "Bağlanıyor…"
        val appContext = applicationContext

        Thread {
            var error: String? = null
            try {
                val client = KovanClient(base)
                var id = prefs.deviceId
                val token = try {
                    client.pair(code, DeviceProbe(appContext, id).report())
                } catch (e: ApiException) {
                    if (e.status != 409) throw e
                    // Bu kimlik sunucuda zaten kayıtlı: yeni kimlikle aynı kodu dene.
                    id = prefs.newDeviceId()
                    client.pair(code, DeviceProbe(appContext, id).report())
                }
                prefs.baseUrl = base
                prefs.token = token
            } catch (e: ApiException) {
                error = when (e.status) {
                    401 -> "Kod geçersiz veya süresi dolmuş. Bilgisayardan yeni kod al."
                    429 -> "Çok fazla deneme. Bir dakika bekle."
                    else -> "Sunucu hatası ${e.status}: ${e.message}"
                }
            } catch (e: IOException) {
                error = "Bilgisayara ulaşılamıyor. Aynı Wi-Fi'de olduğunu, adresi ve " +
                    "bilgisayardaki “Ağ erişimi”nin açık olduğunu kontrol et."
            } catch (e: JsonException) {
                error = "Beklenmeyen sunucu cevabı."
            }

            runOnUiThread {
                connectButton.isEnabled = true
                if (error == null) {
                    pairMessage.text = ""
                    startWorker()
                } else {
                    pairMessage.setTextColor(BAD)
                    pairMessage.text = error
                }
                refresh()
            }
        }.start()
    }

    private fun startWorker() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQUEST_NOTIFICATIONS)
        }
        val intent = Intent(this, WorkerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun toggleWorker() {
        if (ServiceState.running) {
            stopService(Intent(this, WorkerService::class.java))
        } else {
            startWorker()
        }
        handler.postDelayed({ refresh() }, 300)
    }

    private fun unpair() {
        stopService(Intent(this, WorkerService::class.java))
        prefs.clearPairing()
        ServiceState.state = "Durdu"
        ServiceState.running = false
        codeInput.setText("")
        refresh()
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun refresh() {
        val paired = prefs.isPaired
        pairCard.visibility = if (paired) View.GONE else View.VISIBLE
        runCard.visibility = if (paired) View.VISIBLE else View.GONE
        if (!paired) return

        val running = ServiceState.running
        stateText.text = if (running) ServiceState.state else "Durdu"
        stateText.setTextColor(if (running) GOOD else ACCENT)
        toggleButton.text = if (running) "Durdur" else "Başlat"

        val probe = DeviceProbe(this, prefs.deviceId)
        val battery = probe.batteryLevel()
        val charging = probe.isCharging()
        val batteryText = when {
            battery == null -> "bilinmiyor"
            charging == true -> "%$battery ⚡ şarjda"
            else -> "%$battery"
        }
        detailText.text =
            "Tamamlanan görev: ${ServiceState.done}\n" +
                "Hatalı görev: ${ServiceState.failed}\n" +
                "Pil: $batteryText\n" +
                "Cihaz: ${prefs.deviceId}\n" +
                "Bilgisayar: ${prefs.baseUrl}"
    }
}
