package com.memebot.gate

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var statusView: TextView
    private lateinit var posView: TextView
    private lateinit var topView: TextView
    private lateinit var logView: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private val fields = mutableMapOf<String, EditText>()
    private val ui = Handler(Looper.getMainLooper())

    private val refresher = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(buildUi())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() { super.onResume(); ui.post(refresher) }
    override fun onPause() { super.onPause(); ui.removeCallbacks(refresher) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String, size: Float = 14f, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(2))
    }

    private fun field(key: String, hint: String, value: String, type: Int) = EditText(this).apply {
        this.hint = hint; setText(value); inputType = type; setSingleLine()
        fields[key] = this
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        val numType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val pwType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val d = prefs.config()

        root.addView(label("Gate.io Memecoin Bot", 22f, true))
        statusView = label("", 16f, true); root.addView(statusView)

        root.addView(label("Ayarlar", 18f, true))
        root.addView(label("Gate.io API Key (sadece Spot Trade izni)"))
        root.addView(field("key", "API Key", prefs.apiKey, pwType))
        root.addView(label("Gate.io API Secret"))
        root.addView(field("secret", "API Secret", prefs.apiSecret, pwType))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun col(parent: LinearLayout, key: String, title: String, value: Double) {
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            c.addView(label(title, 12f))
            c.addView(field(key, title, value.toString(), numType))
            parent.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        }
        col(row1, "budget", "Bütçe (USDT)", d.budget)
        col(row1, "min_score", "Min. puan", d.minScore)
        col(row1, "loop", "Döngü (sn)", d.loopSeconds.toDouble())
        col(row2, "tp", "Kâr al %", d.takeProfitPct)
        col(row2, "sl", "Zarar kes %", d.stopLossPct)
        root.addView(row1); root.addView(row2)

        val liveBox = CheckBox(this).apply { text = "GERÇEK işlem (kapalıyken sanal mod)"; isChecked = prefs.live }
        val closeBox = CheckBox(this).apply { text = "Durdurunca açık pozisyonları sat"; isChecked = prefs.closeOnStop }
        root.addView(liveBox); root.addView(closeBox)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = Button(this).apply { text = "BAŞLAT" }
        stopBtn = Button(this).apply { text = "DURDUR" }
        btnRow.addView(startBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnRow.addView(stopBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(btnRow)
        root.addView(Button(this).apply {
            text = "Pil optimizasyonunu kapat (arka planda kesintisiz çalışma)"
            setOnClickListener { requestBatteryExemption() }
        })

        startBtn.setOnClickListener {
            prefs.apiKey = fields["key"]!!.text.toString()
            prefs.apiSecret = fields["secret"]!!.text.toString()
            for (k in listOf("budget", "min_score", "loop", "tp", "sl")) prefs.setNum(k, fields[k]!!.text.toString())
            prefs.live = liveBox.isChecked
            prefs.closeOnStop = closeBox.isChecked
            if (prefs.live) {
                if (prefs.apiKey.isEmpty() || prefs.apiSecret.isEmpty()) {
                    Toast.makeText(this, "Gerçek mod için API Key ve Secret gerekli", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                AlertDialog.Builder(this)
                    .setTitle("Gerçek para ile işlem")
                    .setMessage("Bot ${prefs.config().budget} USDT bütçeyle GERÇEK alım-satım yapacak. " +
                        "Memecoinler çok oynaktır; bütçenin tamamını kaybedebilirsiniz. Devam edilsin mi?")
                    .setPositiveButton("Evet, başlat") { _, _ -> startBot() }
                    .setNegativeButton("İptal", null)
                    .show()
            } else startBot()
        }
        stopBtn.setOnClickListener {
            startService(Intent(this, BotService::class.java).setAction(BotService.ACTION_STOP))
        }

        root.addView(label("Açık pozisyonlar", 18f, true))
        posView = label("-"); root.addView(posView)
        root.addView(label("En iyi adaylar", 18f, true))
        topView = label("-", 12f); root.addView(topView)
        root.addView(label("Kayıtlar", 18f, true))
        logView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f }
        root.addView(logView)

        return ScrollView(this).apply { addView(root) }
    }

    private fun startBot() {
        val i = Intent(this, BotService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        Toast.makeText(this, "Bot başlatıldı", Toast.LENGTH_SHORT).show()
    }

    private fun requestBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)!!
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Zaten kapalı", Toast.LENGTH_SHORT).show(); return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun fmt(x: Double) = if (x >= 1) "%.4f".format(x) else "%.8g".format(x)

    private fun refresh() {
        val running = BotState.running
        startBtn.isEnabled = !running
        stopBtn.isEnabled = running
        val st = BotState.status
        statusView.text = buildString {
            append(if (running) "● Çalışıyor" else "○ Durdu")
            if (st != null) {
                append(if (st.live) "  (GERÇEK)" else "  (SANAL)")
                append("\nAçık K/Z: %+.2f  |  Gerçekleşen: %+.2f USDT".format(st.openPnl, st.realized))
                append("\nİşlem: ${st.trades}  |  Başarı: %%%.0f  |  Coin: ${st.universe}".format(st.winRate))
            }
        }
        statusView.setTextColor(if (running) Color.rgb(0, 140, 60) else Color.GRAY)
        posView.text = st?.open?.takeIf { it.isNotEmpty() }?.joinToString("\n") { (p, px) ->
            val pct = (px / p.entryPrice - 1) * 100
            "${p.symbol}: giriş ${fmt(p.entryPrice)} → ${fmt(px)}  (%+.2f%%)".format(pct)
        } ?: "-"
        topView.text = st?.top?.takeIf { it.isNotEmpty() }?.joinToString("\n") { (s, sc, r) ->
            "${s}  ${sc.toInt()}  · ${r.take(3).joinToString(", ")}"
        } ?: "-"
        logView.text = BotState.logText()
    }
}
