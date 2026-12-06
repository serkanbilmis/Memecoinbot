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
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.memebot.gate.core.ClosedTrade
import com.memebot.gate.core.Position
import com.memebot.gate.ui.C
import com.memebot.gate.ui.SparklineView
import com.memebot.gate.ui.TradeChartView
import com.memebot.gate.ui.ago
import com.memebot.gate.ui.avatar
import com.memebot.gate.ui.card
import com.memebot.gate.ui.dp
import com.memebot.gate.ui.dpf
import com.memebot.gate.ui.gradient
import com.memebot.gate.ui.hbox
import com.memebot.gate.ui.lp
import com.memebot.gate.ui.money
import com.memebot.gate.ui.pct
import com.memebot.gate.ui.pill
import com.memebot.gate.ui.price
import com.memebot.gate.ui.rounded
import com.memebot.gate.ui.signed
import com.memebot.gate.ui.spacer
import com.memebot.gate.ui.text
import com.memebot.gate.ui.vbox
import java.util.Calendar

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var store: SqliteStore
    private val ui = Handler(Looper.getMainLooper())
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val M = LinearLayout.LayoutParams.MATCH_PARENT

    // genel
    private lateinit var pageTitle: TextView
    private lateinit var statusPill: TextView
    private val pages = mutableListOf<View>()
    private val navIcons = mutableListOf<ImageView>()
    private val navLabels = mutableListOf<TextView>()
    private var page = 0
    private val titles = listOf("Panel", "İşlemler", "Tarayıcı", "Kayıtlar", "Ayarlar")

    // panel
    private lateinit var equityText: TextView
    private lateinit var todayText: TextView
    private lateinit var todayPill: TextView
    private lateinit var spark: SparklineView
    private lateinit var modeChip: TextView
    private lateinit var exChip: TextView
    private lateinit var startBtn: LinearLayout
    private lateinit var startIcon: ImageView
    private lateinit var startText: TextView
    private lateinit var statInTrade: TextView
    private lateinit var statOpen: TextView
    private lateinit var statReal: TextView
    private lateinit var openTitle: TextView
    private lateinit var hotPill: TextView
    private lateinit var tradesRow: LinearLayout
    private lateinit var tradesScroll: HorizontalScrollView
    private lateinit var emptyTrades: View
    private val cards = HashMap<String, TradeCard>()

    // diğer sayfalar
    private lateinit var histTotal: TextView
    private lateinit var histWin: TextView
    private lateinit var histCount: TextView
    private lateinit var histList: LinearLayout
    private var histSig = ""
    private var storeTrades: List<ClosedTrade> = emptyList()
    private var storeReadAt = 0L
    private lateinit var scanInfo: TextView
    private lateinit var scanList: LinearLayout
    private var scanSig = ""
    private lateinit var logView: TextView
    private val fields = mutableMapOf<String, EditText>()
    private lateinit var liveSwitch: Switch
    private lateinit var closeSwitch: Switch

    private var refreshErrorShown = false

    private val refresher = object : Runnable {
        override fun run() {
            try { refresh() } catch (e: Exception) {
                if (!refreshErrorShown) { refreshErrorShown = true; BotState.log("Ekran hatası: ${e.javaClass.simpleName}: ${e.message}") }
            }
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = SqliteStore(this)
        window.statusBarColor = C.bg
        window.navigationBarColor = Color.WHITE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        setContentView(buildRoot())
        showPage(0)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        CrashLog.take(this)?.let { report ->
            BotState.log("Önceki çalıştırmada hata oluştu:\n$report")
            showError("Uygulama son çalıştırmada hata verdi", report)
        }
    }

    private fun showError(title: String, detail: String) {
        val tv = text(detail, 11f, C.text).apply {
            typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Kopyala") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("hata", detail))
                Toast.makeText(this, "Kopyalandı — Claude'a yapıştırın", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    override fun onResume() { super.onResume(); ui.post(refresher) }
    override fun onPause() { super.onPause(); ui.removeCallbacks(refresher) }

    // ======================= iskelet =======================
    private fun buildRoot(): View {
        val root = vbox().apply { setBackgroundColor(C.bg) }

        val header = hbox().apply { setPadding(dp(20), dp(18), dp(20), dp(10)) }
        val titles = vbox()
        titles.addView(text("Memecoin Bot", 12f, C.sub, true))
        pageTitle = text("Panel", 26f, C.text, true).apply { setPadding(0, dp(2), 0, 0) }
        titles.addView(pageTitle)
        header.addView(titles)
        header.addView(spacer())
        statusPill = pill("○ Durdu", C.sub, C.line, 12f)
        header.addView(statusPill)
        root.addView(header)

        val content = FrameLayout(this)
        listOf(buildPanel(), buildHistory(), buildScanner(), buildLogs(), buildSettings()).forEach {
            pages += it; content.addView(it, FrameLayout.LayoutParams(M, M))
        }
        root.addView(content, LinearLayout.LayoutParams(M, 0, 1f))

        root.addView(View(this).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(M, dp(1)))
        val nav = hbox().apply { setBackgroundColor(Color.WHITE); setPadding(0, dp(8), 0, dp(10)) }
        val icons = listOf(R.drawable.ic_nav_home, R.drawable.ic_nav_trades, R.drawable.ic_nav_scan, R.drawable.ic_nav_logs, R.drawable.ic_nav_settings)
        icons.forEachIndexed { i, ic ->
            val item = vbox().apply { gravity = Gravity.CENTER; isClickable = true; setOnClickListener { showPage(i) } }
            val iv = ImageView(this).apply { setImageResource(ic) }
            item.addView(iv, LinearLayout.LayoutParams(dp(24), dp(24)))
            val lb = text(this@MainActivity.titles[i], 11f, C.faint, true).apply { setPadding(0, dp(4), 0, 0) }
            item.addView(lb)
            navIcons += iv; navLabels += lb
            nav.addView(item, LinearLayout.LayoutParams(0, W, 1f))
        }
        root.addView(nav)
        return root
    }

    private fun showPage(i: Int) {
        page = i
        pages.forEachIndexed { j, v -> v.visibility = if (j == i) View.VISIBLE else View.GONE }
        navIcons.forEachIndexed { j, v -> v.setColorFilter(if (j == i) C.primary else C.faint) }
        navLabels.forEachIndexed { j, v -> v.setTextColor(if (j == i) C.primary else C.faint) }
        pageTitle.text = titles[i]
        try { refresh() } catch (_: Exception) {}
    }

    private fun scrollPage(body: LinearLayout) = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        body.setPadding(dp(16), dp(6), dp(16), dp(24))
        addView(body)
    }

    private fun section(title: String) = text(title, 17f, C.text, true).apply { layoutParams = lp(top = 22, bottom = 10, start = 4) }

    // ======================= PANEL =======================
    private fun buildPanel(): View {
        val body = vbox()

        // Bakiye kartı
        val bal = vbox().apply {
            background = gradient(dpf(26), C.primary, C.primaryDark)
            elevation = dpf(6)
            setPadding(dp(20), dp(18), dp(20), dp(16))
        }
        val chips = hbox()
        modeChip = pill("SANAL", Color.WHITE, Color.argb(50, 255, 255, 255), 11f)
        exChip = pill("Gate.io + 5 borsa", Color.WHITE, Color.argb(35, 255, 255, 255), 11f)
        chips.addView(modeChip); chips.addView(spacer(8, 1)); chips.addView(exChip)
        bal.addView(chips)
        bal.addView(text("Toplam Varlık", 13f, Color.argb(200, 255, 255, 255)).apply { layoutParams = lp(top = 16) })
        equityText = text("$0.00", 34f, Color.WHITE, true).apply { layoutParams = lp(top = 6) }
        bal.addView(equityText)
        val today = hbox().apply { layoutParams = lp(top = 8) }
        todayText = text("Bugün $0.00", 14f, Color.argb(220, 255, 255, 255))
        todayPill = pill("+0.00%", Color.WHITE, C.green, 11f)
        today.addView(todayText); today.addView(spacer(10, 1)); today.addView(todayPill)
        bal.addView(today)
        spark = SparklineView(this)
        bal.addView(spark, lp(h = dp(74), top = 10))
        body.addView(bal)

        // Başlat / durdur
        startBtn = hbox().apply {
            gravity = Gravity.CENTER; isClickable = true; elevation = dpf(2)
            setOnClickListener { onStartStop() }
        }
        startIcon = ImageView(this).apply { setColorFilter(Color.WHITE) }
        startText = text("Botu Başlat", 16f, Color.WHITE, true).apply { setPadding(dp(8), 0, 0, 0) }
        startBtn.addView(startIcon, LinearLayout.LayoutParams(dp(22), dp(22)))
        startBtn.addView(startText)
        body.addView(startBtn, lp(h = dp(54), top = 14))

        // İstatistikler
        val stats = card(14).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = lp(top = 14) }
        fun stat(label: String): TextView {
            val col = vbox()
            val v = text("$0", 17f, C.text, true)
            col.addView(v); col.addView(text(label, 11f, C.sub).apply { setPadding(0, dp(5), 0, 0) })
            if (stats.childCount > 0) stats.addView(View(this).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(dp(1), M).apply { setMargins(dp(10), 0, dp(10), 0) })
            stats.addView(col, LinearLayout.LayoutParams(0, W, 1f))
            return v
        }
        statInTrade = stat("Pozisyondaki tutar")
        statOpen = stat("Açık K/Z")
        statReal = stat("Gerçekleşen K/Z")
        body.addView(stats)

        // Açık işlemler
        val sh = hbox().apply { layoutParams = lp(top = 22, bottom = 10, start = 4) }
        openTitle = text("Açık İşlemler (0)", 17f, C.text, true)
        hotPill = pill("🔥 0 sıcak", C.amber, C.amberBg, 11f)
        sh.addView(openTitle); sh.addView(spacer(10, 1)); sh.addView(hotPill)
        body.addView(sh)
        tradesRow = hbox().apply { setPadding(dp(2), dp(4), dp(8), dp(10)); gravity = Gravity.TOP }
        tradesScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(tradesRow)
        }
        body.addView(tradesScroll, lp())
        emptyTrades = card(20).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(text("Açık işlem yok", 15f, C.text, true))
            addView(text("Bot çalışırken uygun memecoin bulunca burada görünecek.", 13f, C.sub).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
            })
        }
        body.addView(emptyTrades)
        return scrollPage(body)
    }

    private inner class TradeCard(val sym: String) {
        val root = card(14)
        val time: TextView
        val chart = TradeChartView(this@MainActivity)
        val amount: TextView
        val pnl: TextView
        val pnlPill: TextView
        val hot: TextView

        init {
            val head = hbox()
            head.addView(avatar(sym, 40))
            val names = vbox().apply { setPadding(dp(10), 0, 0, 0) }
            val nameRow = hbox()
            nameRow.addView(text("$sym/USDT", 15f, C.text, true))
            hot = text(" 🔥", 13f); nameRow.addView(hot)
            names.addView(nameRow)
            names.addView(text("Spot · Long", 12f, C.sub).apply { setPadding(0, dp(3), 0, 0) })
            head.addView(names); head.addView(spacer())
            time = pill("⏱ 0dk", C.sub, C.bg, 11f); head.addView(time)
            root.addView(head)
            root.addView(chart, lp(h = dp(118), top = 12))
            root.addView(View(this@MainActivity).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 10))
            val foot = hbox().apply { layoutParams = lp(top = 10) }
            val c1 = vbox().apply { gravity = Gravity.CENTER_HORIZONTAL }
            c1.addView(text("Tutar", 12f, C.sub)); amount = text("$0", 15f, C.text, true).apply { setPadding(0, dp(4), 0, 0) }; c1.addView(amount)
            val c2 = vbox().apply { gravity = Gravity.CENTER_HORIZONTAL }
            c2.addView(text("K/Z", 12f, C.sub))
            val pr = hbox().apply { setPadding(0, dp(4), 0, 0) }
            pnl = text("$0", 15f, C.text, true); pnlPill = pill("0%", C.green, C.greenBg, 10f)
            pr.addView(pnl); pr.addView(spacer(6, 1)); pr.addView(pnlPill); c2.addView(pr)
            foot.addView(c1, LinearLayout.LayoutParams(0, W, 1f)); foot.addView(c2, LinearLayout.LayoutParams(0, W, 1.3f))
            root.addView(foot)
            root.layoutParams = LinearLayout.LayoutParams(dp(286), W).apply { setMargins(0, 0, dp(12), 0) }
        }

        fun bind(p: Position, px: Double, tpPct: Double, slPct: Double) {
            val value = p.amount * px
            val pl = value - p.cost
            val plPct = (px / p.entryPrice - 1) * 100
            time.text = "⏱ " + ago(p.entryTs)
            amount.text = money(p.cost)
            pnl.text = signed(pl); pnl.setTextColor(C.pnl(pl))
            pnlPill.text = pct(plPct); pnlPill.setTextColor(C.pnl(pl)); pnlPill.background = rounded(C.pnlBg(pl), dpf(50))
            hot.visibility = if (plPct >= 1.0) View.VISIBLE else View.GONE
            chart.set(BotState.priceSeries(p.symbol).ifEmpty { listOf(p.entryPrice, px) },
                p.entryPrice, p.entryPrice * (1 + tpPct / 100), p.entryPrice * (1 - slPct / 100))
        }
    }

    // ======================= İŞLEMLER =======================
    private fun buildHistory(): View {
        val body = vbox()
        val sum = card(16).apply { orientation = LinearLayout.HORIZONTAL }
        fun col(label: String): TextView {
            val c = vbox(); val v = text("-", 18f, C.text, true)
            c.addView(v); c.addView(text(label, 11f, C.sub).apply { setPadding(0, dp(5), 0, 0) })
            sum.addView(c, LinearLayout.LayoutParams(0, W, 1f)); return v
        }
        histTotal = col("Toplam K/Z"); histWin = col("Başarı oranı"); histCount = col("İşlem sayısı")
        body.addView(sum)
        body.addView(section("Son işlemler"))
        histList = card(6)
        body.addView(histList)
        return scrollPage(body)
    }

    private fun renderHistory(trades: List<ClosedTrade>) {
        val total = trades.sumOf { it.pnl }
        histTotal.text = signed(total); histTotal.setTextColor(C.pnl(total))
        histWin.text = if (trades.isEmpty()) "-" else "%%%.0f".format(trades.count { it.pnl > 0 } * 100.0 / trades.size)
        histCount.text = trades.size.toString()
        val sig = "${trades.size}:${trades.firstOrNull()?.exitTs}"
        if (sig == histSig) return
        histSig = sig
        histList.removeAllViews()
        if (trades.isEmpty()) {
            histList.addView(text("Henüz kapanan işlem yok.", 13f, C.sub).apply { setPadding(dp(12), dp(16), dp(12), dp(16)) })
            return
        }
        trades.take(60).forEachIndexed { i, t ->
            if (i > 0) histList.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), start = 58, end = 10))
            val row = hbox().apply { setPadding(dp(10), dp(12), dp(10), dp(12)) }
            row.addView(avatar(t.symbol, 38))
            val mid = vbox().apply { setPadding(dp(10), 0, dp(8), 0) }
            mid.addView(text("${t.symbol}/USDT", 14f, C.text, true))
            mid.addView(text(t.reason, 12f, C.sub).apply { setPadding(0, dp(3), 0, 0); maxLines = 1 })
            row.addView(mid, LinearLayout.LayoutParams(0, W, 1f))
            val right = vbox().apply { gravity = Gravity.END }
            right.addView(text(signed(t.pnl), 14f, C.pnl(t.pnl), true))
            right.addView(text("${pct(t.pnlPct)} · ${ago(t.exitTs)}", 11f, C.sub).apply { setPadding(0, dp(3), 0, 0) })
            row.addView(right)
            histList.addView(row)
        }
    }

    // ======================= TARAYICI =======================
    private fun buildScanner(): View {
        val body = vbox()
        scanInfo = text("", 13f, C.sub).apply { setPadding(dp(4), dp(4), dp(4), dp(8)) }
        body.addView(scanInfo)
        scanList = vbox()
        body.addView(scanList)
        return scrollPage(body)
    }

    private fun renderScanner(top: List<Triple<String, Double, List<String>>>, minScore: Double, universe: Int) {
        scanInfo.text = "Gate.io'da $universe memecoin izleniyor. Her taramada en likit 25 tanesi puanlanır; " +
            "${minScore.toInt()} puan ve üstü alınır."
        val sig = top.joinToString { it.first + it.second.toInt() }
        if (sig == scanSig) return
        scanSig = sig
        scanList.removeAllViews()
        if (top.isEmpty()) {
            scanList.addView(card(20).apply { addView(text("İlk tarama bekleniyor...", 14f, C.sub)) })
            return
        }
        for ((sym, score, reasons) in top) {
            val c = card(14).apply { layoutParams = lp(bottom = 10) }
            val head = hbox()
            head.addView(avatar(sym, 36))
            head.addView(text("$sym/USDT", 15f, C.text, true).apply { setPadding(dp(10), 0, 0, 0) })
            head.addView(spacer())
            val col = when { score >= minScore -> C.green; score >= 45 -> C.amber; else -> C.faint }
            val bgc = when { score >= minScore -> C.greenBg; score >= 45 -> C.amberBg; else -> C.bg }
            head.addView(pill("${score.toInt()} puan", col, bgc, 12f))
            c.addView(head)
            val bar = hbox().apply { layoutParams = lp(h = dp(6), top = 12); background = rounded(C.bg, dpf(6)) }
            bar.addView(View(this).apply { background = rounded(col, dpf(6)) }, LinearLayout.LayoutParams(0, M, score.toFloat().coerceAtLeast(1f)))
            bar.addView(View(this), LinearLayout.LayoutParams(0, M, (100 - score).toFloat().coerceAtLeast(0.01f)))
            c.addView(bar)
            c.addView(text(reasons.joinToString("  ·  "), 12f, C.sub).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(0f, 1.2f) })
            scanList.addView(c)
        }
    }

    // ======================= KAYITLAR =======================
    private fun buildLogs(): View {
        val body = vbox()
        logView = text("", 11f, C.text).apply { typeface = Typeface.MONOSPACE; setLineSpacing(0f, 1.25f) }
        body.addView(card(14).apply { addView(logView) })
        return scrollPage(body)
    }

    // ======================= AYARLAR =======================
    private fun field(key: String, label: String, value: String, type: Int): View {
        val box = vbox()
        box.addView(text(label, 12f, C.sub, true).apply { setPadding(dp(2), 0, 0, dp(6)) })
        val e = EditText(this).apply {
            setText(value); inputType = type; setSingleLine(); textSize = 15f; setTextColor(C.text)
            background = rounded(C.bg, dpf(12)); setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        fields[key] = e
        box.addView(e)
        return box
    }

    private fun buildSettings(): View {
        val body = vbox()
        val numT = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val pwT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val d = prefs.config()

        body.addView(section("Gate.io API"))
        val api = card(16)
        api.addView(field("key", "API Key", prefs.apiKey, pwT))
        api.addView(spacer(1, 12))
        api.addView(field("secret", "API Secret", prefs.apiSecret, pwT))
        api.addView(text("Anahtara yalnızca Spot Trade izni verin, para çekme iznini kapalı tutun. Anahtarlar telefonda şifreli saklanır.",
            12f, C.sub).apply { setPadding(0, dp(10), 0, 0) })
        body.addView(api)

        body.addView(section("Bütçe ve risk"))
        val risk = card(16)
        val items = listOf(
            Triple("budget", "Bütçe (USDT)", d.budget), Triple("max_pos", "Maks. coin", d.maxPositions.toDouble()),
            Triple("tp", "Kâr al %", d.takeProfitPct), Triple("sl", "Zarar kes %", d.stopLossPct),
            Triple("trail", "İz süren stop %", d.trailingStopPct), Triple("hold", "Maks. süre (dk)", d.maxHoldMinutes),
            Triple("min_score", "Min. puan", d.minScore), Triple("daily_loss", "Günlük zarar limiti %", d.dailyMaxLossPct),
            Triple("loop", "Döngü (sn)", d.loopSeconds.toDouble()),
        )
        items.chunked(2).forEachIndexed { i, pair ->
            val row = hbox().apply { gravity = Gravity.TOP; if (i > 0) layoutParams = lp(top = 12) }
            pair.forEachIndexed { j, (k, label, v) ->
                val s = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
                row.addView(field(k, label, s, numT), LinearLayout.LayoutParams(0, W, 1f).apply { if (j == 0) setMargins(0, 0, dp(10), 0) })
            }
            if (pair.size == 1) row.addView(spacer())
            risk.addView(row)
        }
        body.addView(risk)

        body.addView(section("Çalışma"))
        val run = card(16)
        fun sw(label: String, sub: String, on: Boolean): Switch {
            val row = hbox().apply { setPadding(0, dp(4), 0, dp(4)) }
            val t = vbox(); t.addView(text(label, 15f, C.text, true)); t.addView(text(sub, 12f, C.sub).apply { setPadding(0, dp(3), dp(8), 0) })
            row.addView(t, LinearLayout.LayoutParams(0, W, 1f))
            val s = Switch(this).apply { isChecked = on }
            row.addView(s); run.addView(row); return s
        }
        liveSwitch = sw("Gerçek işlem", "Kapalıyken sanal parayla çalışır", prefs.live)
        run.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 8, bottom = 8))
        closeSwitch = sw("Durdurunca sat", "Bot durunca açık pozisyonları kapat", prefs.closeOnStop)
        body.addView(run)

        body.addView(text("Kaydet", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.primary, dpf(16)); isClickable = true
            setOnClickListener { saveSettings(); Toast.makeText(this@MainActivity, "Kaydedildi. Bot yeniden başlatılınca geçerli olur.", Toast.LENGTH_SHORT).show() }
        }, lp(h = dp(52), top = 18))
        body.addView(text("Pil optimizasyonunu kapat", 15f, C.primary, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.card, dpf(16), dp(1), C.line); isClickable = true
            setOnClickListener { requestBatteryExemption() }
        }, lp(h = dp(50), top = 10))
        body.addView(text("Yatırım tavsiyesi değildir. Memecoinler çok oynaktır; önce sanal modda deneyin.", 12f, C.faint).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(16), dp(8), 0)
        })
        return scrollPage(body)
    }

    private fun saveSettings() {
        prefs.apiKey = fields["key"]!!.text.toString()
        prefs.apiSecret = fields["secret"]!!.text.toString()
        for (k in listOf("budget", "max_pos", "tp", "sl", "trail", "hold", "min_score", "daily_loss", "loop"))
            prefs.setNum(k, fields[k]!!.text.toString())
        prefs.live = liveSwitch.isChecked
        prefs.closeOnStop = closeSwitch.isChecked
        storeReadAt = 0
    }

    // ======================= eylemler =======================
    private fun onStartStop() {
        if (BotState.running) {
            startService(Intent(this, BotService::class.java).setAction(BotService.ACTION_STOP))
            return
        }
        saveSettings()
        if (prefs.live) {
            if (prefs.apiKey.isEmpty() || prefs.apiSecret.isEmpty()) {
                Toast.makeText(this, "Gerçek mod için Ayarlar'dan API Key ve Secret girin", Toast.LENGTH_LONG).show()
                showPage(4); return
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

    private fun startBot() {
        BotState.log("Başlat'a basıldı, servis isteniyor...")
        BotState.phase = "Başlatılıyor"
        try {
            startForegroundService(Intent(this, BotService::class.java))
        } catch (e: Throwable) {
            BotState.log("Servis başlatılamadı: ${e.javaClass.simpleName}: ${e.message}")
            try {
                startService(Intent(this, BotService::class.java))
            } catch (e2: Throwable) {
                BotState.phase = "Durdu"
                showError("Bot başlatılamadı", "${e.javaClass.name}: ${e.message}\n\n${e2.javaClass.name}: ${e2.message}")
                return
            }
        }
        Toast.makeText(this, "Bot başlatılıyor...", Toast.LENGTH_SHORT).show()
        ui.postDelayed({
            if (!BotState.running) {
                BotState.phase = "Durdu"
                showError("Bot başlamadı", "Servis 5 saniye içinde başlamadı. Son kayıtlar:\n\n" + BotState.logText().take(3000))
            }
        }, 5000)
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

    private fun dayStart(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // ======================= yenileme =======================
    private fun refresh() {
        val running = BotState.running
        val st = BotState.status

        val phase = if (running) BotState.phase else if (BotState.phase == "Başlatılıyor") "Başlatılıyor" else "Durdu"
        val (pfg, pbg) = when (phase) {
            "Çalışıyor" -> C.green to C.greenBg
            "Bağlantı hatası" -> C.red to C.redBg
            "Durdu" -> C.sub to C.line
            else -> C.amber to C.amberBg
        }
        statusPill.text = (if (phase == "Durdu") "○ " else "● ") + phase
        statusPill.setTextColor(pfg)
        statusPill.background = rounded(pbg, dpf(50))

        startText.text = if (running) "Botu Durdur" else "Botu Başlat"
        startIcon.setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
        startBtn.background = rounded(if (running) C.red else C.text, dpf(16))

        val live = st?.live ?: prefs.live
        val cfg = if (running && st != null) st.cfg else prefs.config()
        if (!running && System.currentTimeMillis() - storeReadAt > 10_000) {
            storeReadAt = System.currentTimeMillis()
            storeTrades = try { store.closedTrades(live, 0) } catch (_: Exception) { emptyList() }
        }
        val trades = if (running && st != null) st.recent else storeTrades
        val realized = if (running && st != null) st.realized else storeTrades.sumOf { it.pnl }
        val openPnl = if (running && st != null) st.openPnl else 0.0
        val open = if (running && st != null) st.open else emptyList()

        // Bakiye kartı
        modeChip.text = if (live) "GERÇEK MOD" else "SANAL MOD"
        modeChip.background = rounded(if (live) C.red else Color.argb(50, 255, 255, 255), dpf(50))
        equityText.text = money(cfg.budget + realized + openPnl)
        val day0 = dayStart()
        val todayPnl = trades.filter { it.exitTs >= day0 }.sumOf { it.pnl } + openPnl
        todayText.text = "Bugün " + signed(todayPnl)
        todayPill.text = pct(if (cfg.budget > 0) todayPnl / cfg.budget * 100 else 0.0)
        todayPill.background = rounded(if (todayPnl >= 0) C.green else C.red, dpf(50))
        spark.values = BotState.equitySeries()

        // İstatistikler
        statInTrade.text = money(open.sumOf { it.first.cost })
        statOpen.text = signed(openPnl); statOpen.setTextColor(C.pnl(openPnl))
        statReal.text = signed(realized); statReal.setTextColor(C.pnl(realized))

        // İşlem kartları
        openTitle.text = "Açık İşlemler (${open.size})"
        val hot = open.count { (p, px) -> (px / p.entryPrice - 1) * 100 >= 1.0 }
        hotPill.text = "🔥 $hot sıcak"
        hotPill.visibility = if (hot > 0) View.VISIBLE else View.GONE
        val syms = open.map { it.first.symbol }.toSet()
        cards.keys.filter { it !in syms }.forEach { tradesRow.removeView(cards.remove(it)!!.root) }
        for ((p, px) in open) {
            val c = cards.getOrPut(p.symbol) { TradeCard(p.symbol).also { tradesRow.addView(it.root) } }
            c.bind(p, px, cfg.takeProfitPct, cfg.stopLossPct)
        }
        tradesScroll.visibility = if (open.isEmpty()) View.GONE else View.VISIBLE
        emptyTrades.visibility = if (open.isEmpty()) View.VISIBLE else View.GONE

        if (page == 1) renderHistory(trades)
        if (page == 2) renderScanner(st?.top ?: emptyList(), cfg.minScore, st?.universe ?: 0)
        if (page == 3) logView.text = BotState.logText().ifEmpty { "Henüz kayıt yok. Botu başlatın." }
    }
}
