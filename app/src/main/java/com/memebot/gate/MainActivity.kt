package com.memebot.gate

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import com.memebot.gate.core.Backtester
import com.memebot.gate.core.BtReport
import com.memebot.gate.core.BtResult
import com.memebot.gate.core.Candidate
import com.memebot.gate.core.Candle
import com.memebot.gate.core.Config
import com.memebot.gate.core.GateClient
import com.memebot.gate.core.UrlHttp
import com.memebot.gate.core.reasonStats
import com.memebot.gate.core.RiskState
import com.memebot.gate.core.Telegram
import com.memebot.gate.core.inUniverse
import com.memebot.gate.core.ClosedTrade
import com.memebot.gate.core.EvType
import com.memebot.gate.core.Event
import com.memebot.gate.core.Position
import com.memebot.gate.core.WorkerInfo
import com.memebot.gate.ui.C
import com.memebot.gate.ui.SparklineView
import com.memebot.gate.ui.TradeChartView
import com.memebot.gate.ui.ago
import com.memebot.gate.ui.alpha
import com.memebot.gate.ui.avatar
import com.memebot.gate.ui.card
import com.memebot.gate.ui.dp
import com.memebot.gate.ui.dpf
import com.memebot.gate.ui.hbox
import com.memebot.gate.ui.lp
import com.memebot.gate.ui.money
import com.memebot.gate.ui.mono
import com.memebot.gate.ui.pct
import com.memebot.gate.ui.pill
import com.memebot.gate.ui.price
import com.memebot.gate.ui.rounded
import com.memebot.gate.ui.signed
import com.memebot.gate.ui.spacer
import com.memebot.gate.ui.tag
import com.memebot.gate.ui.text
import com.memebot.gate.ui.vbox
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var store: SqliteStore
    private val ui = Handler(Looper.getMainLooper())
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val M = LinearLayout.LayoutParams.MATCH_PARENT
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    // genel
    private lateinit var header: View
    private lateinit var pageTitle: TextView
    private lateinit var statusPill: TextView
    private val pages = mutableListOf<View>()
    private val navIcons = mutableListOf<ImageView>()
    private val navLabels = mutableListOf<TextView>()
    private var page = 0
    private val titles = listOf("Canlı", "Terminal", "İşlemler", "Stratejiler", "Ayarlar", "Kayıtlar", "Tarayıcı")
    private lateinit var live: LivePage
    private lateinit var strategies: StrategiesPage

    // terminal
    private lateinit var modeTag: TextView
    private lateinit var playBtn: FrameLayout
    private lateinit var playIcon: ImageView
    private lateinit var statusLine: TextView
    private lateinit var lastTag: TextView
    private lateinit var balText: TextView
    private lateinit var tradesText: TextView
    private lateinit var winsText: TextView
    private lateinit var lossText: TextView
    private lateinit var subStats: TextView
    private lateinit var onlineText: TextView
    private val workerViews = HashMap<String, WorkerView>()
    private lateinit var hotGrid: LinearLayout
    private var hotSig = "-"
    private lateinit var pipeScan: TextView
    private lateinit var pipeAnalyst: TextView
    private lateinit var pipeExec: TextView
    private lateinit var boxFiltered: TextView
    private lateinit var boxSize: TextView
    private lateinit var boxLog: TextView
    private lateinit var boxEquity: TextView
    private lateinit var openTitle: TextView
    private lateinit var tradesRow: LinearLayout
    private lateinit var tradesScroll: HorizontalScrollView
    private lateinit var emptyTrades: View
    private val cards = HashMap<String, TradeCard>()
    private lateinit var lastSym: TextView
    private lateinit var lastPnl: TextView
    private lateinit var lastEntry: TextView
    private lateinit var lastExit: TextView
    private lateinit var lastChange: TextView
    private lateinit var lastSize: TextView
    private lateinit var lastReason: TextView
    private lateinit var startBar: View
    private lateinit var nowBar: View
    private lateinit var startVal: TextView
    private lateinit var nowVal: TextView
    private lateinit var resultWL: TextView
    private lateinit var spark: SparklineView
    private lateinit var feed: LinearLayout
    private var feedSig = "-"

    // diğer sayfalar
    private lateinit var histTotal: TextView
    private lateinit var histWin: TextView
    private lateinit var histCount: TextView
    private lateinit var histList: LinearLayout
    private var histSig = "-"
    private var storeTrades: List<ClosedTrade> = emptyList()
    private var storeReadAt = 0L
    private lateinit var scanInfo: TextView
    private lateinit var scanList: LinearLayout
    private var scanSig = "-"
    private lateinit var logView: TextView
    private val fields = mutableMapOf<String, EditText>()
    private lateinit var liveSwitch: Switch
    private val flagSwitches = mutableMapOf<String, Switch>()
    private val tfChips = mutableMapOf<String, TextView>()
    private var tfSel = "5m"
    private lateinit var reasonBox: LinearLayout
    private var reasonSig = "-"
    private lateinit var regimeText: TextView
    private lateinit var btStatus: TextView
    private lateinit var btResult: LinearLayout
    private lateinit var btApply: TextView
    private lateinit var btRun: TextView
    private var btBest: BtResult? = null
    @Volatile private var btRunning = false
    private lateinit var riskBox: LinearLayout
    private var riskSig = -1L
    private val uniChips = mutableMapOf<Boolean, TextView>()
    private var uniSel = false
    private val dayChips = mutableMapOf<Int, TextView>()
    private var daySel = 90
    private lateinit var tgStatus: TextView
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
        window.navigationBarColor = C.card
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

    private val liveTicker = object : Runnable {
        override fun run() {
            if (page == 0) try { live.refresh() } catch (e: Exception) {
                if (!refreshErrorShown) { refreshErrorShown = true; BotState.log("Canlı ekran hatası: ${e.javaClass.simpleName}: ${e.message}") }
            }
            ui.postDelayed(this, 250)
        }
    }

    override fun onResume() {
        super.onResume()
        LiveFeed.setMode(prefs.flag("all_coins", false))
        LiveFeed.acquire()
        live.applyScreen()
        ui.post(refresher); ui.post(liveTicker)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(refresher); ui.removeCallbacks(liveTicker)
        LiveFeed.release()
    }

    private fun showError(title: String, detail: String) {
        val tv = mono(detail, 11f, C.text).apply { setTextIsSelectable(true); setPadding(dp(20), dp(12), dp(20), dp(12)) }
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

    // ======================= iskelet =======================
    private fun buildRoot(): View {
        val root = vbox().apply { setBackgroundColor(C.bg) }

        val hdr = hbox().apply { setPadding(dp(20), dp(16), dp(20), dp(8)) }
        pageTitle = text("İşlemler", 24f, C.text, true)
        hdr.addView(pageTitle); hdr.addView(spacer())
        statusPill = pill("○ Durdu", C.sub, C.line, 12f)
        hdr.addView(statusPill)
        header = hdr
        root.addView(hdr)

        val content = FrameLayout(this)
        live = LivePage(this, prefs) { showPage(1) }
        strategies = StrategiesPage(this, prefs)
        listOf(live.build(), buildTerminal(), buildHistory(), strategies.build(), buildSettings(), buildLogs(), buildScanner()).forEach {
            pages += it; content.addView(it, FrameLayout.LayoutParams(M, M))
        }
        root.addView(content, LinearLayout.LayoutParams(M, 0, 1f))

        root.addView(View(this).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(M, dp(1)))
        val nav = hbox().apply { setBackgroundColor(C.card); setPadding(0, dp(8), 0, dp(10)) }
        val icons = listOf(R.drawable.ic_nav_live, R.drawable.ic_nav_home, R.drawable.ic_nav_trades, R.drawable.ic_nav_strat, R.drawable.ic_nav_settings)
        icons.forEachIndexed { i, ic ->
            val item = vbox().apply { gravity = Gravity.CENTER; isClickable = true; setOnClickListener { showPage(i) } }
            val iv = ImageView(this).apply { setImageResource(ic) }
            item.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))
            val lb = text(titles[i], 11f, C.faint, true).apply { setPadding(0, dp(4), 0, 0) }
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
        navIcons.forEachIndexed { j, v -> v.setColorFilter(if (j == i) C.cyan else C.faint) }
        navLabels.forEachIndexed { j, v -> v.setTextColor(if (j == i) C.cyan else C.faint) }
        header.visibility = if (i <= 1) View.GONE else View.VISIBLE
        pageTitle.text = titles[i]
        try { refresh() } catch (_: Exception) {}
    }

    private fun scrollPage(body: LinearLayout, topPad: Int = 6) = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        body.setPadding(dp(14), dp(topPad), dp(14), dp(24))
        addView(body)
    }

    /** Bölüm başlığı (solda), isteğe bağlı sağ metin; sağ TextView'i döndürür. */
    private fun label(parent: LinearLayout, s: String, right: String = ""): TextView {
        val row = hbox().apply { layoutParams = lp(top = 18, bottom = 8, start = 2, end = 2) }
        row.addView(mono(s, 11f, C.sub, true), LinearLayout.LayoutParams(0, W, 1f))
        val r = mono(right, 11f, C.faint)
        row.addView(r)
        parent.addView(row)
        return r
    }

    // ======================= TERMİNAL =======================
    private fun buildTerminal(): View {
        val body = vbox()

        // pencere çubuğu
        val chrome = hbox().apply { layoutParams = lp(top = 10, bottom = 12) }
        chrome.addView(mono("●", 11f, C.red)); chrome.addView(mono(" ●", 11f, C.amber)); chrome.addView(mono(" ●", 11f, C.green))
        chrome.addView(mono("   meme terminal · 3 işçi · önce gerekçe", 10f, C.faint).apply { maxLines = 1 }, LinearLayout.LayoutParams(0, W, 1f))
        modeTag = tag("sanal", C.green)
        chrome.addView(modeTag)
        body.addView(chrome)

        // başlık
        val head = hbox()
        playBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            isClickable = true; elevation = dpf(8)
            setOnClickListener { onStartStop() }
        }
        playIcon = ImageView(this).apply { setColorFilter(Color.BLACK) }
        playBtn.addView(playIcon, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        head.addView(playBtn, LinearLayout.LayoutParams(dp(68), dp(68)))
        val ht = vbox().apply { setPadding(dp(14), 0, 0, 0) }
        val tr = hbox()
        tr.addView(text("Meme Terminal", 22f, C.text, true)); tr.addView(spacer(8, 1)); tr.addView(tag("v2.0", C.amber))
        ht.addView(tr)
        statusLine = mono("○ durdu", 13f, C.sub, true).apply { setPadding(0, dp(6), 0, dp(6)) }
        ht.addView(statusLine)
        lastTag = tag("HENÜZ İŞLEM YOK", C.green)
        ht.addView(lastTag, LinearLayout.LayoutParams(W, W))
        head.addView(ht, LinearLayout.LayoutParams(0, W, 1f))
        body.addView(head)
        body.addView(mono("her işlemin bir gerekçesi var", 11f, C.faint).apply { setPadding(dp(2), dp(10), 0, 0) })

        // istatistik ızgarası
        val stats = card(14).apply { layoutParams = lp(top = 12) }
        fun cell(row: LinearLayout, label: String, color: Int): TextView {
            val c = vbox()
            val v = mono("0", 24f, color, true)
            c.addView(v); c.addView(mono(label, 10f, C.faint).apply { setPadding(0, dp(4), 0, 0) })
            row.addView(c, LinearLayout.LayoutParams(0, W, 1f)); return v
        }
        val r1 = hbox(); val r2 = hbox().apply { layoutParams = lp(top = 14) }
        balText = cell(r1, "bakiye", C.text); tradesText = cell(r1, "işlem", C.text)
        winsText = cell(r2, "kazanç", C.green); lossText = cell(r2, "kayıp", C.red)
        stats.addView(r1); stats.addView(r2)
        subStats = mono("", 10.5f, C.sub).apply { setPadding(0, dp(12), 0, 0) }
        stats.addView(subStats)
        body.addView(stats)

        // gündem riski
        label(body, "GÜNDEM RİSKİ", "korku endeksi · ABD takvimi · haberler")
        riskBox = card(12)
        body.addView(riskBox)

        // işçiler
        onlineText = label(body, "İŞÇİLER", "çevrimdışı")
        listOf(Triple("scan", C.amber, "▣"), Triple("analyst", C.purple, "◆"), Triple("exec", C.cyan, "▶")).forEach { (k, col, glyph) ->
            val wv = WorkerView(col, glyph); workerViews[k] = wv; body.addView(wv.root)
        }

        // canlı akış
        label(body, "CANLI AKIŞ · TARA → ANALİZ → İCRA")
        val flow = card(12)
        hotGrid = vbox(); flow.addView(hotGrid)
        val pipe = hbox().apply { layoutParams = lp(top = 12); gravity = Gravity.CENTER }
        fun node(col: Int): TextView = mono("-", 10f, col, true).apply {
            gravity = Gravity.CENTER; background = rounded(alpha(col, 0x18), dpf(10), dp(1), alpha(col, 0x77))
            setPadding(dp(6), dp(8), dp(6), dp(8)); setLineSpacing(0f, 1.2f)
        }
        pipeScan = node(C.amber); pipeAnalyst = node(C.purple); pipeExec = node(C.cyan)
        pipe.addView(pipeScan, LinearLayout.LayoutParams(0, W, 1f)); pipe.addView(mono(" → ", 12f, C.faint))
        pipe.addView(pipeAnalyst, LinearLayout.LayoutParams(0, W, 1f)); pipe.addView(mono(" → ", 12f, C.faint))
        pipe.addView(pipeExec, LinearLayout.LayoutParams(0, W, 1f))
        flow.addView(pipe)
        regimeText = mono("piyasa: -", 10.5f, C.sub, true).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8)); background = rounded(C.card2, dpf(10)); layoutParams = lp(top = 10)
        }
        flow.addView(regimeText)
        fun box(row: LinearLayout, title: String, col: Int, first: Boolean): TextView {
            val b = vbox().apply { background = rounded(alpha(col, 0x14), dpf(10), dp(1), alpha(col, 0x66)); setPadding(dp(10), dp(8), dp(10), dp(8)) }
            b.addView(mono(title, 9f, col, true))
            val v = mono("-", 15f, C.text, true).apply { setPadding(0, dp(4), 0, 0) }
            b.addView(v)
            row.addView(b, LinearLayout.LayoutParams(0, W, 1f).apply { if (first) setMargins(0, 0, dp(8), 0) })
            return v
        }
        val b1 = hbox().apply { layoutParams = lp(top = 10) }; val b2 = hbox().apply { layoutParams = lp(top = 8) }
        boxFiltered = box(b1, "▲ ELENDİ", C.red, true); boxSize = box(b1, "◆ POZİSYON BOYU", C.purple, false)
        boxLog = box(b2, "● GÜNLÜK", C.amber, true); boxEquity = box(b2, "◉ SON KAPANIŞ", C.cyan, false)
        flow.addView(b1); flow.addView(b2)
        body.addView(flow)

        // açık işlemler
        openTitle = label(body, "AÇIK İŞLEMLER", "0/5")
        tradesRow = hbox().apply { gravity = Gravity.TOP }
        tradesScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tradesRow) }
        body.addView(tradesScroll, lp())
        emptyTrades = card(16).apply {
            addView(mono("pozisyon yok", 13f, C.text, true))
            addView(mono("İcracı, analistin onayladığı coin gelince alım yapacak.", 11f, C.sub).apply { setPadding(0, dp(6), 0, 0) })
        }
        body.addView(emptyTrades)

        // son işlem
        label(body, "İŞLEM · GİRİŞ vs ÇIKIŞ")
        val lastCard = card(14)
        val lh = hbox()
        lastSym = mono("-", 22f, C.text, true); lh.addView(lastSym); lh.addView(spacer(8, 1)); lh.addView(tag("LONG", C.cyan))
        lh.addView(spacer()); lastPnl = mono("", 18f, C.green, true); lh.addView(lastPnl)
        lastCard.addView(lh)
        fun kv(k: String): TextView {
            val r = hbox().apply { layoutParams = lp(top = 6) }
            r.addView(mono(k, 12f, C.faint), LinearLayout.LayoutParams(dp(70), W))
            val v = mono("-", 12f, C.text, true); r.addView(v); lastCard.addView(r); return v
        }
        lastEntry = kv("giriş"); lastExit = kv("çıkış"); lastChange = kv("değişim"); lastSize = kv("tutar")
        lastReason = mono("", 11f, C.amber, true).apply { setPadding(0, dp(10), 0, 0) }
        lastCard.addView(lastReason)
        body.addView(lastCard)

        // sonuç
        label(body, "SONUÇ · başlangıç vs şimdi")
        val res = card(14)
        fun bar(name: String, col: Int): Pair<View, TextView> {
            val r = hbox().apply { layoutParams = lp(top = 6) }
            r.addView(mono(name, 11f, C.faint, true), LinearLayout.LayoutParams(dp(56), W))
            val track = FrameLayout(this).apply { background = rounded(C.card2, dpf(4)) }
            val fill = View(this).apply { background = rounded(col, dpf(4)) }
            track.addView(fill, FrameLayout.LayoutParams(0, dp(6)))
            r.addView(track, LinearLayout.LayoutParams(0, dp(6), 1f))
            val v = mono("", 12f, C.text, true).apply { setPadding(dp(10), 0, 0, 0); gravity = Gravity.END }
            r.addView(v, LinearLayout.LayoutParams(dp(104), W))
            res.addView(r); return fill to v
        }
        bar("BAŞLA", C.faint).let { startBar = it.first; startVal = it.second }
        bar("ŞİMDİ", C.cyan).let { nowBar = it.first; nowVal = it.second }
        resultWL = mono("", 11f, C.cyan, true).apply { setPadding(dp(56), dp(8), 0, 0) }
        res.addView(resultWL)
        spark = SparklineView(this).apply { lineColor = C.green }
        res.addView(spark, lp(h = dp(64), top = 10))
        body.addView(res)

        // günlük
        label(body, "GÜNLÜK", "her karar kayıtlı")
        feed = card(10)
        body.addView(feed)
        body.addView(mono("tarayıcı (kısa vade adayları) →", 12f, C.cyan, true).apply {
            isClickable = true; gravity = Gravity.END; setPadding(dp(4), dp(12), dp(4), dp(4)); setOnClickListener { showPage(6) }
        }, lp())
        body.addView(mono("tüm kayıtlar →", 12f, C.cyan, true).apply {
            isClickable = true; gravity = Gravity.END; setPadding(dp(4), dp(12), dp(4), dp(4)); setOnClickListener { showPage(5) }
        }, lp())
        return scrollPage(body, 0)
    }

    private inner class WorkerView(val color: Int, glyph: String) {
        val root = card(12).apply { layoutParams = lp(bottom = 8) }
        val name: TextView; val desc: TextView; val tagView: TextView; val rule: TextView; val action: TextView; val count: TextView; val dot: TextView
        init {
            val h = hbox()
            h.addView(mono(glyph, 16f, color, true).apply {
                gravity = Gravity.CENTER; background = rounded(alpha(color, 0x26), dpf(10), dp(1), alpha(color, 0x77))
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            val t = vbox().apply { setPadding(dp(12), 0, dp(8), 0) }
            val nr = hbox()
            name = text("-", 15f, C.text, true); nr.addView(name)
            dot = mono("  ●", 10f, C.faint); nr.addView(dot)
            t.addView(nr)
            desc = text("-", 11.5f, C.sub).apply { setPadding(0, dp(3), 0, 0) }
            t.addView(desc)
            h.addView(t, LinearLayout.LayoutParams(0, W, 1f))
            tagView = tag("-", color); h.addView(tagView)
            root.addView(h)
            rule = text("-", 12f, color, true).apply { setPadding(0, dp(10), 0, 0) }
            root.addView(rule)
            val ar = hbox().apply { setPadding(0, dp(6), 0, 0) }
            action = mono("-", 10.5f, C.faint).apply { maxLines = 2 }
            ar.addView(action, LinearLayout.LayoutParams(0, W, 1f))
            count = mono("", 10f, C.faint); ar.addView(count)
            root.addView(ar)
        }
        fun bind(w: WorkerInfo, running: Boolean) {
            name.text = w.name; desc.text = w.desc; tagView.text = w.tag; rule.text = w.rule
            action.text = "son: " + w.action
            count.text = if (w.count > 0) " x${w.count}" else ""
            val active = running && System.currentTimeMillis() - w.lastMs < 2500
            dot.setTextColor(when { !running -> C.faint; !w.ok -> C.red; active -> C.green; else -> C.amber })
            root.background = rounded(if (active) alpha(color, 0x10) else C.card, dpf(16), dp(if (active) 2 else 1),
                if (!w.ok && running) C.red else if (active) alpha(color, 0xCC) else C.line)
        }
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
            head.addView(avatar(sym, 38))
            val names = vbox().apply { setPadding(dp(10), 0, 0, 0) }
            val nameRow = hbox()
            nameRow.addView(mono("$$sym", 15f, C.text, true))
            hot = text(" 🔥", 13f); nameRow.addView(hot)
            names.addView(nameRow)
            names.addView(mono("spot · long", 11f, C.sub).apply { setPadding(0, dp(3), 0, 0) })
            head.addView(names); head.addView(spacer())
            time = tag("0dk", C.sub); head.addView(time)
            root.addView(head)
            root.addView(chart, lp(h = dp(110), top = 12))
            root.addView(View(this@MainActivity).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 10))
            val foot = hbox().apply { layoutParams = lp(top = 10) }
            val c1 = vbox()
            c1.addView(mono("tutar", 10f, C.faint)); amount = mono("$0", 14f, C.text, true).apply { setPadding(0, dp(4), 0, 0) }; c1.addView(amount)
            val c2 = vbox()
            c2.addView(mono("k/z", 10f, C.faint))
            val pr = hbox().apply { setPadding(0, dp(4), 0, 0) }
            pnl = mono("$0", 14f, C.text, true); pnlPill = tag("0%", C.green)
            pr.addView(pnl); pr.addView(spacer(6, 1)); pr.addView(pnlPill); c2.addView(pr)
            foot.addView(c1, LinearLayout.LayoutParams(0, W, 1f)); foot.addView(c2, LinearLayout.LayoutParams(0, W, 1.4f))
            root.addView(foot)
            root.layoutParams = LinearLayout.LayoutParams(dp(280), W).apply { setMargins(0, 0, dp(10), 0) }
        }

        fun bind(p: Position, px: Double, tpPct: Double, slPct: Double) {
            val pl = p.amount * px - p.cost
            val plPct = (px / p.entryPrice - 1) * 100
            time.text = ago(p.entryTs)
            amount.text = money(p.cost)
            pnl.text = signed(pl); pnl.setTextColor(C.pnl(pl))
            val c = C.pnl(pl)
            pnlPill.text = pct(plPct); pnlPill.setTextColor(c)
            pnlPill.background = rounded(alpha(c, 0x22), dpf(6), dp(1), alpha(c, 0x88))
            hot.visibility = if (plPct >= 1.0) View.VISIBLE else View.GONE
            root.background = rounded(C.card, dpf(16), dp(1), if (plPct >= 1.0) alpha(C.amber, 0xAA) else C.line)
            chart.set(BotState.priceSeries(p.symbol).ifEmpty { listOf(p.entryPrice, px) },
                p.entryPrice, p.entryPrice * (1 + (if (p.tpPct > 0) p.tpPct else tpPct) / 100),
                p.entryPrice * (1 - (if (p.slPct > 0) p.slPct else slPct) / 100))
        }
    }

    private fun renderRisk(r: RiskState?, running: Boolean) {
        val sig = if (!running || r == null) 0L else r.updated
        if (sig == riskSig) return
        riskSig = sig
        riskBox.removeAllViews()
        if (!running || r == null || r.level == "ÖLÇÜLMEDİ") {
            riskBox.addView(mono(if (running) "ilk ölçüm yapılıyor (her 10 dk'da yenilenir)..." else "bot çalışınca ölçülür · her 10 dakikada yenilenir", 11f, C.faint))
            return
        }
        val col = when (r.level) { "DÜŞÜK" -> C.green; "ORTA" -> C.amber; else -> C.red }
        val h = hbox()
        h.addView(tag(r.level, col, 12f)); h.addView(spacer(10, 1))
        h.addView(mono("${r.score}/100", 16f, col, true), LinearLayout.LayoutParams(0, W, 1f))
        h.addView(mono(ago(r.updated) + " önce", 10f, C.faint))
        riskBox.addView(h)
        val bar = hbox().apply { layoutParams = lp(h = dp(5), top = 10); background = rounded(C.card2, dpf(5)) }
        bar.addView(View(this).apply { background = rounded(col, dpf(5)) }, LinearLayout.LayoutParams(0, M, r.score.toFloat().coerceAtLeast(1f)))
        bar.addView(View(this), LinearLayout.LayoutParams(0, M, (100 - r.score).toFloat().coerceAtLeast(0.01f)))
        riskBox.addView(bar)
        val eff = when {
            r.blockEntries -> "etkisi: yeni alım yok"
            r.sizeMult < 1 -> "etkisi: pozisyonlar %${(r.sizeMult * 100).toInt()} büyüklükte" + (if (r.scoreAdd > 0) ", min. puan +${r.scoreAdd.toInt()}" else "")
            else -> "etkisi: yok, normal işlem"
        }
        riskBox.addView(mono(eff, 11f, col, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        r.reasons.forEach { riskBox.addView(mono("• $it", 10.5f, C.text).apply { setPadding(0, dp(3), 0, 0); setLineSpacing(0f, 1.15f) }) }
        if (r.events.isNotEmpty()) {
            riskBox.addView(mono("ABD MAKRO TAKVİMİ (yüksek etkili)", 9.5f, C.faint, true).apply { setPadding(0, dp(10), 0, dp(2)) })
            val f = SimpleDateFormat("EEE HH:mm", Locale("tr"))
            r.events.forEach { e -> riskBox.addView(mono("${f.format(Date(e.ts))}  ${e.title}", 10.5f, C.amber).apply { setPadding(0, dp(2), 0, 0) }) }
        }
        if (r.headlines.isNotEmpty()) {
            riskBox.addView(mono("SON HABERLER", 9.5f, C.faint, true).apply { setPadding(0, dp(10), 0, dp(2)) })
            r.headlines.take(6).forEach { hd ->
                riskBox.addView(mono((if (hd.negative) "▼ " else "· ") + hd.title + "  (${hd.source}, ${ago(hd.ts)})", 10f,
                    if (hd.negative) C.red else C.sub).apply { setPadding(0, dp(3), 0, 0); maxLines = 2 })
            }
        }
        if (r.blocked.isNotEmpty()) riskBox.addView(mono("Olumsuz haber nedeniyle alınmayacak: " + r.blocked.keys.joinToString { "$$it" }, 10.5f, C.red, true).apply { setPadding(0, dp(10), 0, 0) })
        if (r.errors.isNotEmpty()) riskBox.addView(mono("ulaşılamayan kaynak: " + r.errors.joinToString(", "), 9.5f, C.faint).apply { setPadding(0, dp(8), 0, 0) })
    }

    private fun evStyle(t: EvType): Pair<String, Int> = when (t) {
        EvType.ENTER -> "GİRİŞ" to C.green
        EvType.EXIT -> "ÇIKIŞ" to C.cyan
        EvType.FILTER -> "ELENDİ" to C.red
        EvType.PASS -> "GEÇTİ" to C.purple
        EvType.SCAN -> "TARA" to C.amber
        EvType.ERROR -> "HATA" to C.red
    }

    private fun renderFeed(events: List<Event>) {
        val sig = "${events.size}:${events.firstOrNull()?.ts}"
        if (sig == feedSig) return
        feedSig = sig
        feed.removeAllViews()
        if (events.isEmpty()) {
            feed.addView(mono("henüz karar yok — botu başlatın", 11f, C.faint).apply { setPadding(dp(6), dp(10), dp(6), dp(10)) })
            return
        }
        events.take(14).forEachIndexed { i, e ->
            val (name, col) = evStyle(e.type)
            val row = vbox().apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                if (i == 0) background = rounded(alpha(col, 0x14), dpf(10), dp(1), alpha(col, 0x55))
            }
            val top = hbox()
            top.addView(mono(clock.format(Date(e.ts)).take(5), 11f, C.faint))
            top.addView(spacer(8, 1))
            top.addView(tag(name, col).apply { minWidth = dp(64) })
            top.addView(spacer(10, 1))
            top.addView(mono("$${e.symbol}", 13f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
            e.pnl?.let { top.addView(mono(signed(it), 12f, C.pnl(it), true)) }
            row.addView(top)
            row.addView(mono(e.text, 10.5f, alpha(col, 0xCC)).apply { setPadding(dp(46), dp(4), 0, 0); maxLines = 2 })
            feed.addView(row)
        }
    }

    private fun renderHot(hot: List<Pair<String, String>>) {
        val sig = hot.joinToString { it.first + it.second }
        if (sig == hotSig) return
        hotSig = sig
        hotGrid.removeAllViews()
        if (hot.isEmpty()) { hotGrid.addView(mono("tarayıcı veri bekliyor...", 11f, C.faint)); return }
        hot.chunked(2).forEachIndexed { i, pair ->
            val row = hbox().apply { if (i > 0) layoutParams = lp(top = 8) }
            pair.forEachIndexed { j, (sym, label) ->
                val c = vbox().apply {
                    background = rounded(C.card2, dpf(10), dp(1), alpha(C.amber, 0x99)); setPadding(dp(10), dp(8), dp(10), dp(8))
                }
                val t = hbox(); t.addView(mono("$$sym", 13f, C.text, true), LinearLayout.LayoutParams(0, W, 1f)); t.addView(mono("●", 9f, C.amber))
                c.addView(t); c.addView(mono(label, 10f, C.sub).apply { setPadding(0, dp(3), 0, 0) })
                row.addView(c, LinearLayout.LayoutParams(0, W, 1f).apply { if (j == 0) setMargins(0, 0, dp(8), 0) })
            }
            if (pair.size == 1) row.addView(spacer())
            hotGrid.addView(row)
        }
    }

    // ======================= İŞLEMLER =======================
    private fun buildHistory(): View {
        val body = vbox()
        val sum = card(16).apply { orientation = LinearLayout.HORIZONTAL }
        fun col(label: String): TextView {
            val c = vbox(); val v = mono("-", 17f, C.text, true)
            c.addView(v); c.addView(mono(label, 10f, C.faint).apply { setPadding(0, dp(5), 0, 0) })
            sum.addView(c, LinearLayout.LayoutParams(0, W, 1f)); return v
        }
        histTotal = col("toplam k/z"); histWin = col("başarı"); histCount = col("işlem")
        body.addView(sum)
        label(body, "ÇIKIŞ GEREKÇESİNE GÖRE", "hangi kural kazandırıyor?")
        reasonBox = card(12)
        body.addView(reasonBox)
        label(body, "SON İŞLEMLER")
        histList = card(6)
        body.addView(histList)
        return scrollPage(body)
    }

    private fun renderHistory(trades: List<ClosedTrade>) {
        val total = trades.sumOf { it.pnl }
        histTotal.text = signed(total); histTotal.setTextColor(C.pnl(total))
        histWin.text = if (trades.isEmpty()) "-" else "%%%.0f".format(trades.count { it.pnl > 0 } * 100.0 / trades.size)
        histCount.text = trades.size.toString()
        renderReasons(trades)
        val sig = "${trades.size}:${trades.firstOrNull()?.exitTs}"
        if (sig == histSig) return
        histSig = sig
        histList.removeAllViews()
        if (trades.isEmpty()) {
            histList.addView(mono("henüz kapanan işlem yok", 12f, C.sub).apply { setPadding(dp(12), dp(16), dp(12), dp(16)) })
            return
        }
        trades.take(60).forEachIndexed { i, t ->
            if (i > 0) histList.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), start = 56, end = 10))
            val row = hbox().apply { setPadding(dp(10), dp(12), dp(10), dp(12)) }
            row.addView(avatar(t.symbol, 36))
            val mid = vbox().apply { setPadding(dp(10), 0, dp(8), 0) }
            mid.addView(mono("$${t.symbol}", 13f, C.text, true))
            mid.addView(mono(t.reason, 10.5f, C.sub).apply { setPadding(0, dp(3), 0, 0); maxLines = 1 })
            row.addView(mid, LinearLayout.LayoutParams(0, W, 1f))
            val right = vbox().apply { gravity = Gravity.END }
            right.addView(mono(signed(t.pnl), 13f, C.pnl(t.pnl), true))
            right.addView(mono("${pct(t.pnlPct)} · ${ago(t.exitTs)}", 10f, C.faint).apply { setPadding(0, dp(3), 0, 0) })
            row.addView(right)
            histList.addView(row)
        }
    }

    private fun renderReasons(trades: List<ClosedTrade>) {
        val sig = "${trades.size}:${trades.firstOrNull()?.exitTs}"
        if (sig == reasonSig) return
        reasonSig = sig
        reasonBox.removeAllViews()
        val stats = reasonStats(trades)
        if (stats.isEmpty()) { reasonBox.addView(mono("işlem oldukça burada her çıkış kuralının sonucu görünecek", 11f, C.faint)); return }
        val mx = stats.maxOf { Math.abs(it.pnl) }.coerceAtLeast(0.01)
        val head = hbox().apply { setPadding(0, 0, 0, dp(6)) }
        listOf("GEREKÇE" to 0, "ADET" to 44, "BAŞARI" to 56, "K/Z" to 74).forEach { (t, w) ->
            head.addView(mono(t, 9.5f, C.faint, true).apply { if (w > 0) gravity = Gravity.END },
                if (w == 0) LinearLayout.LayoutParams(0, W, 1f) else LinearLayout.LayoutParams(dp(w), W))
        }
        reasonBox.addView(head)
        for (r in stats) {
            val row = vbox().apply { setPadding(0, dp(6), 0, dp(6)) }
            val t = hbox()
            t.addView(mono(r.reason, 12f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
            t.addView(mono("${r.count}", 12f, C.sub).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(44), W))
            t.addView(mono("%${r.wins * 100 / r.count}", 12f, C.sub).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(56), W))
            t.addView(mono(signed(r.pnl), 12f, C.pnl(r.pnl), true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(74), W))
            row.addView(t)
            val bar = hbox().apply { layoutParams = lp(h = dp(4), top = 5) }
            val f = (Math.abs(r.pnl) / mx).toFloat().coerceIn(0.02f, 1f)
            bar.addView(View(this).apply { background = rounded(C.pnl(r.pnl), dpf(2)) }, LinearLayout.LayoutParams(0, M, f))
            bar.addView(View(this), LinearLayout.LayoutParams(0, M, 1f - f + 0.001f))
            row.addView(bar)
            reasonBox.addView(row)
        }
        val worst = stats.first()
        if (worst.pnl < 0) reasonBox.addView(mono("En çok zarar yazdıran: ${worst.reason} (${signed(worst.pnl)}). " +
            when (worst.reason) {
                "zarar kes" -> "Zarar kes çok dar olabilir; ATR çarpanını büyütmeyi veya min. puanı yükseltmeyi deneyin."
                "trend bozuldu", "ters mum" -> "Erken çıkış; min. tutma süresini uzatmayı deneyin."
                "süre doldu" -> "Hedefe ulaşamıyor; kâr al çarpanını küçültmeyi deneyin."
                else -> "Geçmiş veriyle testten farklı ayarları deneyin."
            }, 10.5f, C.amber).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(0f, 1.2f) })
    }

    // ======================= TARAYICI =======================
    private fun buildScanner(): View {
        val body = vbox()
        scanInfo = mono("", 11f, C.sub).apply { setPadding(dp(4), dp(4), dp(4), dp(8)); setLineSpacing(0f, 1.2f) }
        body.addView(scanInfo)
        scanList = vbox()
        body.addView(scanList)
        return scrollPage(body)
    }

    private fun renderScanner(cands: List<Candidate>, minScore: Double, universe: Int, scanned: Int) {
        scanInfo.text = "Gate.io'da $universe memecoin · tarayıcı $scanned likit coini sürekli günceller · " +
            "analist ${minScore.toInt()}+ puan alan ve elemeyi geçenleri onaylar"
        val sig = cands.joinToString { it.symbol + it.score.toInt() + it.passed }
        if (sig == scanSig) return
        scanSig = sig
        scanList.removeAllViews()
        if (cands.isEmpty()) {
            scanList.addView(card(18).apply { addView(mono("analist ilk puanları hesaplıyor...", 12f, C.sub)) })
            return
        }
        for (c in cands) {
            val col = when { c.passed -> C.purple; c.filter != null -> C.red; c.score >= 45 -> C.amber; else -> C.faint }
            val cv = card(12).apply { layoutParams = lp(bottom = 8) }
            if (c.passed) cv.background = rounded(alpha(C.purple, 0x12), dpf(16), dp(1), alpha(C.purple, 0x99))
            val head = hbox()
            head.addView(avatar(c.symbol, 34))
            head.addView(mono("$${c.symbol}", 14f, C.text, true).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, W, 1f))
            head.addView(tag(if (c.passed) "GEÇTİ" else if (c.filter != null) "ELENDİ" else "BEKLE", col))
            head.addView(spacer(8, 1))
            head.addView(mono("${c.score.toInt()}", 16f, col, true))
            cv.addView(head)
            val bar = hbox().apply { layoutParams = lp(h = dp(5), top = 10); background = rounded(C.card2, dpf(5)) }
            bar.addView(View(this).apply { background = rounded(col, dpf(5)) }, LinearLayout.LayoutParams(0, M, c.score.toFloat().coerceAtLeast(1f)))
            bar.addView(View(this), LinearLayout.LayoutParams(0, M, (100 - c.score).toFloat().coerceAtLeast(0.01f)))
            cv.addView(bar)
            c.filter?.let { cv.addView(mono("elendi: $it", 11f, C.red, true).apply { setPadding(0, dp(8), 0, 0) }) }
            cv.addView(mono(c.reasons.joinToString(" · "), 10.5f, C.sub).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.2f) })
            scanList.addView(cv)
        }
    }

    // ======================= KAYITLAR =======================
    private fun buildLogs(): View {
        val body = vbox()
        logView = mono("", 10.5f, C.text).apply { setLineSpacing(0f, 1.25f); setTextIsSelectable(true) }
        body.addView(card(12).apply { addView(logView) })
        return scrollPage(body)
    }

    // ======================= AYARLAR =======================
    private fun field(key: String, label: String, value: String, type: Int): View {
        val box = vbox()
        box.addView(mono(label, 10.5f, C.sub, true).apply { setPadding(dp(2), 0, 0, dp(6)) })
        val e = EditText(this).apply {
            setText(value); inputType = type; setSingleLine(); textSize = 15f; setTextColor(C.text); setHintTextColor(C.faint)
            typeface = Typeface.MONOSPACE
            background = rounded(C.card2, dpf(10), dp(1), C.line); setPadding(dp(12), dp(11), dp(12), dp(11))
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

        label(body, "COİN EVRENİ")
        val uni = card(16)
        val ur = hbox()
        uniSel = prefs.flag("all_coins", false)
        listOf(false to "Sadece memecoin", true to "Tüm coinler").forEachIndexed { i, (k, lbl) ->
            val chip = mono(lbl, 13f, C.text, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); isClickable = true
                setOnClickListener { uniSel = k; paintUni() }
            }
            uniChips[k] = chip
            ur.addView(chip, LinearLayout.LayoutParams(0, W, 1f).apply { if (i == 0) setMargins(0, 0, dp(8), 0) })
        }
        uni.addView(ur); paintUni()
        uni.addView(mono("Tüm coinler: Gate.io'daki tüm USDT pariteleri (stabil ve kaldıraçlı tokenlar hariç). Bot en hacimli 40'ını derin tarar, canlı akış en hacimli 120'yi izler.",
            10.5f, C.faint).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.2f) })
        body.addView(uni)

        label(body, "GATE.IO API")
        val api = card(16)
        api.addView(field("key", "api key", prefs.apiKey, pwT))
        api.addView(spacer(1, 12))
        api.addView(field("secret", "api secret", prefs.apiSecret, pwT))
        api.addView(mono("Yalnızca Spot Trade izni verin, para çekme kapalı kalsın. Anahtarlar telefonda şifreli saklanır.",
            10.5f, C.sub).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(0f, 1.2f) })
        body.addView(api)

        label(body, "BÜTÇE VE RİSK")
        val risk = card(16)
        val items = listOf(
            Triple("budget", "bütçe (usdt)", d.budget), Triple("max_pos", "maks. coin", d.maxPositions.toDouble()),
            Triple("tp", "kâr al %", d.takeProfitPct), Triple("sl", "zarar kes %", d.stopLossPct),
            Triple("trail", "iz süren stop %", d.trailingStopPct), Triple("hold", "maks. süre (dk)", d.maxHoldMinutes),
            Triple("min_score", "min. puan", d.minScore), Triple("daily_loss", "günlük zarar %", d.dailyMaxLossPct),
        )
        items.chunked(2).forEachIndexed { i, pair ->
            val row = hbox().apply { gravity = Gravity.TOP; if (i > 0) layoutParams = lp(top = 12) }
            pair.forEachIndexed { j, (k, lbl, v) ->
                val s = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
                row.addView(field(k, lbl, s, numT), LinearLayout.LayoutParams(0, W, 1f).apply { if (j == 0) setMargins(0, 0, dp(10), 0) })
            }
            risk.addView(row)
        }
        val budgetNote = mono("", 11f, C.cyan, true).apply { setPadding(0, dp(10), 0, 0) }
        risk.addView(budgetNote)
        fun updateBudgetNote() {
            val v = parseAmount(fields["budget"]!!.text.toString())
            val mp = parseAmount(fields["max_pos"]!!.text.toString())?.toInt()?.coerceIn(1, 10) ?: 5
            if (v == null) { budgetNote.text = "bütçe anlaşılamadı"; budgetNote.setTextColor(C.red); return }
            budgetNote.text = "anlaşılan bütçe: ${"%,.2f".format(v)} USDT · işlem başına ~${"%,.2f".format(v / mp)} USDT" +
                (if (v > 100_000) "\n⚠ çok yüksek; gerçek modda bu kadar parayı riske atmak istediğinizden emin olun" else "")
            budgetNote.setTextColor(if (v > 100_000) C.amber else C.cyan)
        }
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { updateBudgetNote() }
        }
        fields["budget"]!!.addTextChangedListener(watcher)
        fields["max_pos"]!!.addTextChangedListener(watcher)
        updateBudgetNote()
        body.addView(risk)

        label(body, "STRATEJİ")
        val strat = card(16)
        strat.addView(mono("mum zaman dilimi", 10.5f, C.sub, true).apply { setPadding(dp(2), 0, 0, dp(6)) })
        val tfRow = hbox()
        tfSel = prefs.timeframe
        listOf("1m" to "1 dk", "5m" to "5 dk", "15m" to "15 dk", "1h" to "1 sa").forEachIndexed { i, (k, lbl) ->
            val chip = mono(lbl, 13f, C.text, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); isClickable = true
                setOnClickListener { tfSel = k; paintTf() }
            }
            tfChips[k] = chip
            tfRow.addView(chip, LinearLayout.LayoutParams(0, W, 1f).apply { if (i < 3) setMargins(0, 0, dp(8), 0) })
        }
        strat.addView(tfRow)
        paintTf()
        strat.addView(mono("Kısa zaman dilimi = daha çok işlem, daha çok komisyon ve gürültü. Uzun zaman dilimi = daha az ama daha büyük hedefli işlem.", 10.5f, C.faint).apply { setPadding(0, dp(8), 0, dp(4)) })
        fun fsw(key: String, title: String, sub: String, on: Boolean) {
            strat.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 10, bottom = 8))
            val row = hbox()
            val t = vbox(); t.addView(text(title, 14.5f, C.text, true)); t.addView(mono(sub, 10.5f, C.sub).apply { setPadding(0, dp(4), dp(8), 0) })
            row.addView(t, LinearLayout.LayoutParams(0, W, 1f))
            val sw = Switch(this).apply { isChecked = on }
            flagSwitches[key] = sw; row.addView(sw); strat.addView(row)
        }
        fsw("atr_stops", "Oynaklığa göre zarar kes / kâr al", "coinin ATR'sine göre ayarlanır (sabit % yerine)", d.atrStops)
        fsw("early_exits", "Erken çıkış sinyalleri", "\"trend bozuldu\" ve \"ters mum\" ile hedeften önce sat (önerilmez: işlemleri küçük zararla keser)", d.earlyExits)
        fsw("htf", "1 saatlik trend filtresi", "sadece 1 saatlik grafikte trend yukarıyken al", d.htfTrend)
        fsw("pullback", "Geri çekilme bekle", "pompanın tepesinden alma; EMA21 üstünde geri çekilmede al", d.requirePullback)
        fsw("market_filter", "Piyasa filtresi", "BTC düşerken veya satıcılar baskınken alım yapma", d.marketFilter)
        fsw("risk_filter", "Gündem riski filtresi", "korku endeksi, ABD verileri ve olumsuz haberlere göre alımı azalt/durdur", d.riskFilter)
        fsw("limit_orders", "Limit emirle al", "en iyi alış fiyatından bekleyen emir; ${d.limitWaitSec} sn'de dolmazsa iptal", d.limitOrders)
        val sr = hbox().apply { gravity = Gravity.TOP; layoutParams = lp(top = 14) }
        sr.addView(field("sl_atr", "zarar kes × ATR", d.slAtr.toString(), numT), LinearLayout.LayoutParams(0, W, 1f).apply { setMargins(0, 0, dp(8), 0) })
        sr.addView(field("tp_atr", "kâr al × ATR", d.tpAtr.toString(), numT), LinearLayout.LayoutParams(0, W, 1f).apply { setMargins(0, 0, dp(8), 0) })
        sr.addView(field("min_hold", "min. tutma (dk)", d.minHoldMinutes.toLong().toString(), numT), LinearLayout.LayoutParams(0, W, 1f))
        strat.addView(sr)
        strat.addView(field("fee", "komisyon % (tek yön · Gate.io hesabınızdaki oran)", d.feePct.toString(), numT).apply { layoutParams = lp(top = 12) })
        strat.addView(mono("Oynaklık açıkken yukarıdaki sabit 'kâr al %' ve 'zarar kes %' kullanılmaz.", 10.5f, C.faint).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(strat)

        label(body, "GEÇMİŞ VERİYLE TEST")
        val bt = card(16)
        bt.addView(mono("Gate.io'dan seçili evrendeki en likit 20 coinin ve BTC'nin geçmişini indirir (1 dk mumda en fazla 7 gün); mevcut ayarınızı ve 36 kombinasyonu " +
            "(giriş kuralı × min. puan × zarar kes/kâr al) dener, komisyonun etkisini gösterir. Geçmişte alış/satış akışı verisi olmadığından puan sadece mumlardan hesaplanır.",
            10.5f, C.sub).apply { setLineSpacing(0f, 1.2f) })
        btRun = text("Testi başlat", 15f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.amber, dpf(12)); isClickable = true
            setOnClickListener { runBacktest() }
        }
        val dr = hbox().apply { layoutParams = lp(top = 12) }
        daySel = prefs.btDays
        listOf(30 to "30 gün", 90 to "90 gün (3 ay)").forEachIndexed { i, (k, lbl) ->
            val chip = mono(lbl, 12.5f, C.text, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(9), 0, dp(9)); isClickable = true
                setOnClickListener { daySel = k; paintDays() }
            }
            dayChips[k] = chip
            dr.addView(chip, LinearLayout.LayoutParams(0, W, 1f).apply { if (i == 0) setMargins(0, 0, dp(8), 0) })
        }
        bt.addView(dr); paintDays()
        bt.addView(btRun, lp(h = dp(46), top = 12))
        btStatus = mono("", 11f, C.amber, true).apply { setPadding(0, dp(10), 0, 0) }
        bt.addView(btStatus)
        btResult = vbox(); bt.addView(btResult)
        btApply = text("En iyi ayarı uygula", 15f, C.cyan, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.card, dpf(12), dp(1), alpha(C.cyan, 0x99)); isClickable = true
            visibility = View.GONE; setOnClickListener { applyBest() }
        }
        bt.addView(btApply, lp(h = dp(46), top = 12))
        body.addView(bt)

        label(body, "TELEGRAM BİLDİRİMLERİ")
        val tgc = card(16)
        tgc.addView(mono("1) Telegram'da @BotFather'a /newbot yazıp bir bot oluşturun, verdiği token'ı aşağıya girin.\n" +
            "2) Kendi botunuza Telegram'dan herhangi bir mesaj atın.\n3) 'Chat ID bul'a basın, sonra 'Test mesajı' ile deneyin.",
            10.5f, C.sub).apply { setLineSpacing(0f, 1.25f) })
        tgc.addView(field("tg_token", "bot token", prefs.tgToken, pwT).apply { layoutParams = lp(top = 12) })
        tgc.addView(field("tg_chat", "chat id", prefs.tgChat, InputType.TYPE_CLASS_TEXT).apply { layoutParams = lp(top = 10) })
        val tgb = hbox().apply { layoutParams = lp(top = 12) }
        fun tbtn(t: String, act: () -> Unit) = text(t, 14f, C.cyan, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.card, dpf(12), dp(1), alpha(C.cyan, 0x99)); isClickable = true
            setPadding(0, dp(12), 0, dp(12)); setOnClickListener { act() }
        }
        tgb.addView(tbtn("Chat ID bul") { findChatId() }, LinearLayout.LayoutParams(0, W, 1f).apply { setMargins(0, 0, dp(8), 0) })
        tgb.addView(tbtn("Test mesajı") { testTelegram() }, LinearLayout.LayoutParams(0, W, 1f))
        tgc.addView(tgb)
        tgStatus = mono("", 11f, C.amber, true).apply { setPadding(0, dp(8), 0, 0) }
        tgc.addView(tgStatus)
        fun tsw(key: String, title: String, on: Boolean) {
            tgc.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 10, bottom = 6))
            val row = hbox()
            row.addView(text(title, 14f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
            val sw = Switch(this).apply { isChecked = on }
            flagSwitches[key] = sw; row.addView(sw); tgc.addView(row)
        }
        tsw("n_trades", "Alım ve satışlar", d.notifyTrades)
        tsw("n_risk", "Risk, piyasa filtresi ve hatalar", d.notifyRisk)
        tsw("n_summary", "6 saatte bir özet", d.notifySummary)
        body.addView(tgc)

        label(body, "ÇALIŞMA")
        val run = card(16)
        fun sw(title: String, sub: String, on: Boolean): Switch {
            val row = hbox().apply { setPadding(0, dp(4), 0, dp(4)) }
            val t = vbox(); t.addView(text(title, 15f, C.text, true)); t.addView(mono(sub, 10.5f, C.sub).apply { setPadding(0, dp(4), dp(8), 0) })
            row.addView(t, LinearLayout.LayoutParams(0, W, 1f))
            val s = Switch(this).apply { isChecked = on }
            row.addView(s); run.addView(row); return s
        }
        liveSwitch = sw("Gerçek işlem", "kapalıyken sanal parayla çalışır", prefs.live)
        run.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 8, bottom = 8))
        closeSwitch = sw("Durdurunca sat", "kapalıyken pozisyonlar kayıtlı kalır, bot yeniden başlayınca yönetmeye devam eder", prefs.closeOnStop)
        body.addView(run)

        body.addView(text("Kaydet", 16f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.cyan, dpf(14)); isClickable = true
            setOnClickListener { saveSettings(); Toast.makeText(this@MainActivity, "Kaydedildi. Bot yeniden başlatılınca geçerli olur.", Toast.LENGTH_SHORT).show() }
        }, lp(h = dp(52), top = 18))
        body.addView(text("Pil optimizasyonunu kapat", 15f, C.cyan, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.card, dpf(14), dp(1), C.line); isClickable = true
            setOnClickListener { requestBatteryExemption() }
        }, lp(h = dp(50), top = 10))
        body.addView(mono("Yatırım tavsiyesi değildir. Memecoinler çok oynaktır; önce sanal modda deneyin.", 10.5f, C.faint).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(16), dp(8), 0)
        })
        return scrollPage(body)
    }

    private fun paintUni() = uniChips.forEach { (k, v) ->
        val on = k == uniSel
        v.setTextColor(if (on) Color.BLACK else C.sub)
        v.background = rounded(if (on) C.cyan else C.card2, dpf(10), dp(1), if (on) C.cyan else C.line)
    }

    private fun paintDays() = dayChips.forEach { (k, v) ->
        val on = k == daySel
        v.setTextColor(if (on) Color.BLACK else C.sub)
        v.background = rounded(if (on) C.amber else C.card2, dpf(10), dp(1), if (on) C.amber else C.line)
    }

    private fun findChatId() {
        val token = fields["tg_token"]!!.text.toString().trim()
        if (token.isEmpty()) { tgStatus.text = "Önce bot token'ı girin"; return }
        tgStatus.text = "aranıyor..."
        Thread {
            val id = Telegram.findChatId(UrlHttp(), token)
            ui.post {
                if (id != null) { fields["tg_chat"]!!.setText(id); prefs.tgToken = token; prefs.tgChat = id; tgStatus.text = "Chat ID bulundu: $id" }
                else tgStatus.text = "Bulunamadı. Token'ı kontrol edin ve botunuza Telegram'dan bir mesaj atıp tekrar deneyin."
            }
        }.start()
    }

    private fun testTelegram() {
        val token = fields["tg_token"]!!.text.toString().trim(); val chat = fields["tg_chat"]!!.text.toString().trim()
        if (token.isEmpty() || chat.isEmpty()) { tgStatus.text = "Token ve chat id gerekli"; return }
        tgStatus.text = "gönderiliyor..."
        Thread {
            val ok = Telegram(UrlHttp(), token, chat).send("✅ Meme Terminal bağlantı testi başarılı. Bildirimler bu sohbete gelecek.")
            ui.post {
                tgStatus.text = if (ok) "Test mesajı gönderildi ✓" else "Gönderilemedi. Token / chat id'yi kontrol edin."
                if (ok) { prefs.tgToken = token; prefs.tgChat = chat }
            }
        }.start()
    }

    private fun paintTf() = tfChips.forEach { (k, v) ->
        val on = k == tfSel
        v.setTextColor(if (on) Color.BLACK else C.sub)
        v.background = rounded(if (on) C.cyan else C.card2, dpf(10), dp(1), if (on) C.cyan else C.line)
    }

    private fun runBacktest() {
        if (btRunning) return
        saveSettings()
        btRunning = true
        btRun.text = "Test çalışıyor..."
        btResult.removeAllViews(); btApply.visibility = View.GONE
        val cfg = prefs.config()
        val days = if (cfg.timeframe == "1m") minOf(7.0, prefs.btDays.toDouble()) else prefs.btDays.toDouble()
        Thread {
            try {
                val post = { m: String -> ui.post { btStatus.text = m } }
                post("Gate.io'ya bağlanılıyor...")
                val g = GateClient(UrlHttp())
                g.loadPairs()
                val memes = g.pairs.keys.filter { inUniverse(it, cfg) }.toSet()
                val top = g.tickers().values.filter { it.symbol in memes }.sortedByDescending { it.quoteVolume }.take(20).map { it.symbol }
                val data = LinkedHashMap<String, List<Candle>>()
                top.forEachIndexed { i, sym ->
                    post("${days.toInt()} günlük mumlar indiriliyor ${i + 1}/${top.size} · $sym")
                    try { data[sym] = g.candlesHistory(sym, cfg.timeframe, days) } catch (_: Exception) {}
                }
                post("BTC verisi indiriliyor...")
                val btc = try { g.candlesHistory("BTC", cfg.timeframe, days) } catch (_: Exception) { emptyList() }
                val rep = Backtester.sweep(data, btc, cfg) { post(it) }
                ui.post { showBacktest(rep, cfg) }
            } catch (e: Exception) {
                ui.post { btStatus.text = "Test başarısız: ${e.javaClass.simpleName} ${e.message?.take(80) ?: ""}" }
            } finally {
                btRunning = false
                ui.post { btRun.text = "Testi tekrar çalıştır" }
            }
        }.start()
    }

    private fun showBacktest(rep: BtReport, cfg: Config) {
        btStatus.text = "${rep.coins} coin · ${cfg.timeframe} mum · ${"%.1f".format(rep.days)} günlük veri · komisyon %${cfg.feePct}"
        btResult.removeAllViews()
        fun row(title: String, r: BtResult, col: Int) {
            val c = vbox().apply {
                background = rounded(alpha(col, 0x12), dpf(10), dp(1), alpha(col, 0x66)); setPadding(dp(10), dp(8), dp(10), dp(8)); layoutParams = lp(top = 8)
            }
            val h = hbox()
            h.addView(mono(title, 11f, col, true), LinearLayout.LayoutParams(0, W, 1f))
            h.addView(mono("%+.2f%%".format(r.totalPct), 14f, C.pnl(r.totalPct), true))
            c.addView(h)
            c.addView(mono("giriş: ${r.variant} · puan ${r.minScore.toInt()}+ · ZK ${r.slAtr}×ATR · KA ${r.tpAtr}×ATR", 10.5f, C.text).apply { setPadding(0, dp(4), 0, 0) })
            c.addView(mono("${r.trades} işlem · başarı %${r.winRate.toInt()} · kâr faktörü ${"%.2f".format(r.profitFactor)} · " +
                "ort. kazanç %${"%.2f".format(r.avgWin)} / kayıp %${"%.2f".format(r.avgLoss)}", 10f, C.sub).apply { setPadding(0, dp(3), 0, 0) })
            btResult.addView(c)
        }
        row("MEVCUT AYARINIZ", rep.current, C.sub)
        rep.ranked.take(5).forEachIndexed { i, r -> row(if (i == 0) "EN İYİ" else "${i + 1}.", r, if (i == 0) C.green else C.purple) }

        // komisyon etkisi
        val fc = vbox().apply {
            background = rounded(alpha(C.amber, 0x10), dpf(10), dp(1), alpha(C.amber, 0x66)); setPadding(dp(10), dp(8), dp(10), dp(8)); layoutParams = lp(top = 12)
        }
        fc.addView(mono("KOMİSYON ETKİSİ (tek yön)", 11f, C.amber, true))
        val hh = hbox().apply { setPadding(0, dp(6), 0, dp(2)) }
        listOf("komisyon" to 0, "mevcut" to 92, "en iyi" to 92).forEach { (t, w) ->
            hh.addView(mono(t, 9.5f, C.faint, true).apply { if (w > 0) gravity = Gravity.END },
                if (w == 0) LinearLayout.LayoutParams(0, W, 1f) else LinearLayout.LayoutParams(dp(w), W))
        }
        fc.addView(hh)
        for (f in rep.fees) {
            val r = hbox().apply { setPadding(0, dp(4), 0, dp(4)) }
            r.addView(mono(if (f.feePct == 0.0) "%0 (komisyonsuz)" else "%${f.feePct}", 11.5f, if (f.feePct == cfg.feePct) C.cyan else C.text, true), LinearLayout.LayoutParams(0, W, 1f))
            r.addView(mono("%+.2f%%".format(f.current.totalPct), 11.5f, C.pnl(f.current.totalPct), true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(92), W))
            val bt = f.best?.totalPct ?: 0.0
            r.addView(mono("%+.2f%%".format(bt), 11.5f, C.pnl(bt), true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(92), W))
            fc.addView(r)
        }
        val gross = rep.fees.firstOrNull { it.feePct == 0.0 }?.current
        val note = when {
            gross == null -> ""
            gross.totalPct <= 0 -> "Komisyonsuz bile zararda: giriş sinyalinin üstünlüğü yok. Komisyonu düşürmek tek başına yetmez."
            rep.current.totalPct < 0 -> "Komisyonsuz kârda, komisyonla zararda: kârı komisyon yiyor. Daha düşük komisyon veya daha az/büyük hedefli işlem gerekli."
            else -> "Mevcut komisyonla da kârda görünüyor (geçmiş veride)."
        }
        fc.addView(mono(note, 10.5f, C.amber).apply { setPadding(0, dp(6), 0, 0); setLineSpacing(0f, 1.2f) })
        btResult.addView(fc)

        fun cmpCard(title: String, rows: List<Pair<String, BtResult>>, col: Int) {
            if (rows.isEmpty()) return
            val cc = vbox().apply {
                background = rounded(alpha(col, 0x10), dpf(10), dp(1), alpha(col, 0x66)); setPadding(dp(10), dp(8), dp(10), dp(8)); layoutParams = lp(top = 10)
            }
            cc.addView(mono(title, 11f, col, true))
            for ((name, r) in rows) {
                val rr = hbox().apply { setPadding(0, dp(5), 0, dp(3)) }
                rr.addView(mono(name, 11.5f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
                rr.addView(mono("${r.trades} işl · %${r.winRate.toInt()} · ", 10.5f, C.sub))
                rr.addView(mono("%+.2f%%".format(r.totalPct), 11.5f, C.pnl(r.totalPct), true))
                cc.addView(rr)
            }
            btResult.addView(cc)
        }
        cmpCard("EMİR TÜRÜ (en iyi ayarla)", rep.orders, C.cyan)
        cmpCard("ERKEN ÇIKIŞ (en iyi ayarla)", rep.exitsCmp, C.purple)

        val worst = rep.current.byReason.firstOrNull()
        btResult.addView(mono(
            (if (worst != null) "Mevcut ayarda en çok zarar: ${worst.reason} (${worst.count} işlem). " else "") +
            "Limit emir testte artık sadece fiyat emrin altına inerse doluyor (gerçekteki gibi). Dikkat: geçmişte iyi çalışan ayar gelecekte de çalışacak demek değildir. Önce sanal modda deneyin.",
            10.5f, C.faint).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(0f, 1.2f) })
        btBest = rep.ranked.firstOrNull()?.takeIf { it.trades > 0 }
        btApply.visibility = if (btBest != null) View.VISIBLE else View.GONE
    }

    private fun applyBest() {
        val b = btBest ?: return
        fields["min_score"]?.setText(b.minScore.toLong().toString())
        fields["sl_atr"]?.setText(b.slAtr.toString())
        fields["tp_atr"]?.setText(b.tpAtr.toString())
        flagSwitches["atr_stops"]?.isChecked = true
        flagSwitches["htf"]?.isChecked = b.htf
        flagSwitches["market_filter"]?.isChecked = b.btc
        saveSettings()
        Toast.makeText(this, "Uygulandı: ${b.variant}, puan ${b.minScore.toInt()}+, ZK ${b.slAtr}×ATR, KA ${b.tpAtr}×ATR. Botu yeniden başlatın.", Toast.LENGTH_LONG).show()
    }

    private fun saveSettings() {
        prefs.apiKey = fields["key"]!!.text.toString()
        prefs.apiSecret = fields["secret"]!!.text.toString()
        for (k in listOf("budget", "max_pos", "tp", "sl", "trail", "hold", "min_score", "daily_loss", "sl_atr", "tp_atr", "min_hold", "fee"))
            prefs.setNum(k, fields[k]!!.text.toString())
        flagSwitches.forEach { (k, sw) -> prefs.setFlag(k, sw.isChecked) }
        prefs.timeframe = tfSel
        prefs.setFlag("all_coins", uniSel)
        prefs.btDays = daySel
        prefs.tgToken = fields["tg_token"]!!.text.toString()
        prefs.tgChat = fields["tg_chat"]!!.text.toString()
        LiveFeed.setMode(uniSel)
        prefs.live = liveSwitch.isChecked
        prefs.closeOnStop = closeSwitch.isChecked
        storeReadAt = 0
    }

    // ======================= eylemler =======================
    private fun onStartStop() {
        if (BotState.running) {
            BotState.log("Durdur'a basıldı")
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

    private val idleWorkers = listOf(
        WorkerInfo("scan", "TARAYICI", "TARA", "Borsaları tarar, mum ve alış/satış akışı çıkarır", "sadece veri toplar, işlem yapmaz", "durdu", "bot başlatılınca çalışır", 0, 0, true),
        WorkerInfo("analyst", "ANALİST", "ANALİZ", "Tarayıcının verisinden alınabilir coinleri puanlar", "elemeyi geçmeyen hiçbir coin alınmaz", "durdu", "bot başlatılınca çalışır", 0, 0, true),
        WorkerInfo("exec", "İCRACI", "İCRA", "En iyi 5 coini alır, kâr al / zarar kes ile satar", "her işlemin bir gerekçesi var", "durdu", "bot başlatılınca çalışır", 0, 0, true),
    )

    // ======================= yenileme =======================
    private fun refresh() {
        val running = BotState.running
        val st = BotState.status
        val live = st?.live ?: prefs.live
        val cfg = if (running && st != null) st.cfg else prefs.config()

        val phase = if (running) BotState.phase else if (BotState.phase == "Başlatılıyor") "Başlatılıyor" else "Durdu"
        val pc = when (phase) { "Çalışıyor" -> C.green; "Bağlantı hatası" -> C.red; "Durdu" -> C.sub; else -> C.amber }
        statusPill.text = (if (phase == "Durdu") "○ " else "● ") + phase
        statusPill.setTextColor(pc)
        statusPill.background = rounded(alpha(pc, 0x22), dpf(50), dp(1), alpha(pc, 0x66))
        statusLine.text = (if (phase == "Durdu") "○ " else "● ") + phase.lowercase(Locale("tr")) + (if (running) " · " + clock.format(Date()) else "")
        statusLine.setTextColor(pc)
        playIcon.setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
        val mc = if (live) C.red else C.green
        modeTag.text = if (live) "gerçek" else "sanal"
        modeTag.setTextColor(mc)
        modeTag.background = rounded(alpha(mc, 0x22), dpf(6), dp(1), alpha(mc, 0x88))

        if (!running && System.currentTimeMillis() - storeReadAt > 10_000) {
            storeReadAt = System.currentTimeMillis()
            storeTrades = try { store.closedTrades(live, 0) } catch (_: Exception) { emptyList() }
        }
        val live2 = running && st != null
        val trades = if (live2) st!!.recent else storeTrades
        val realized = if (live2) st!!.realized else storeTrades.sumOf { it.pnl }
        val openPnl = if (live2) st!!.openPnl else 0.0
        val open = if (live2) st!!.open else emptyList()
        val equity = cfg.budget + realized + openPnl
        val wins = if (live2) st!!.wins else trades.count { it.pnl > 0 }
        val losses = if (live2) st!!.losses else trades.size - wins
        val tradeCount = if (live2) st!!.trades else trades.size

        // istatistikler
        balText.text = money(equity)
        tradesText.text = tradeCount.toString()
        winsText.text = wins.toString()
        lossText.text = losses.toString()
        val todayPnl = trades.filter { it.exitTs >= dayStart() }.sumOf { it.pnl } + openPnl
        subStats.text = "açık k/z ${signed(openPnl)} · bugün ${signed(todayPnl)}"

        val last = trades.firstOrNull()
        val lastEv = st?.events?.firstOrNull()
        lastTag.text = when {
            lastEv != null -> "SON: ${evStyle(lastEv.type).first} $${lastEv.symbol}"
            last != null -> "SON: ÇIKIŞ $${last.symbol}"
            else -> "HENÜZ İŞLEM YOK"
        }

        // işçiler
        val ws = if (running) st?.workers.orEmpty() else emptyList()
        onlineText.text = if (running && ws.isNotEmpty()) "${ws.count { it.ok }}/3 çevrimiçi" else "çevrimdışı"
        (if (ws.isEmpty()) idleWorkers else ws).forEach { workerViews[it.key]?.bind(it, running && ws.isNotEmpty()) }

        // canlı akış
        renderHot(if (running) st?.hot.orEmpty() else emptyList())
        val filtered = st?.candidates?.count { it.filter != null } ?: 0
        pipeScan.text = "TARAYICI\n${st?.scanned ?: 0} izlenen"
        pipeAnalyst.text = "ANALİST\n${st?.passed ?: 0} geçti"
        val pend = st?.pending?.size ?: 0
        pipeExec.text = "İCRACI\n${open.size}/${cfg.maxPositions} açık" + (if (pend > 0 && running) " · $pend emir" else "")
        if (running && st != null) {
            regimeText.text = (if (st.regimeOk) "✓ piyasa uygun · " else "✗ alım durduruldu · ") + st.regime
            regimeText.setTextColor(if (st.regimeOk) C.green else C.red)
        } else { regimeText.text = "piyasa: bot çalışınca ölçülür · ${cfg.timeframe} mum"; regimeText.setTextColor(C.sub) }
        boxFiltered.text = "$filtered coin"
        boxSize.text = "%${(100.0 / cfg.maxPositions).toInt()} bütçe"
        boxLog.text = "satır #${st?.events?.size ?: 0}"
        boxEquity.text = last?.let { signed(it.pnl) } ?: "-"
        boxEquity.setTextColor(last?.let { C.pnl(it.pnl) } ?: C.text)

        // açık işlemler
        openTitle.text = "${open.size}/${cfg.maxPositions}"
        val syms = open.map { it.first.symbol }.toSet()
        cards.keys.filter { it !in syms }.forEach { tradesRow.removeView(cards.remove(it)!!.root) }
        for ((p, px) in open) {
            val c = cards.getOrPut(p.symbol) { TradeCard(p.symbol).also { tradesRow.addView(it.root) } }
            c.bind(p, px, cfg.takeProfitPct, cfg.stopLossPct)
        }
        tradesScroll.visibility = if (open.isEmpty()) View.GONE else View.VISIBLE
        emptyTrades.visibility = if (open.isEmpty()) View.VISIBLE else View.GONE

        // son işlem
        if (last == null) {
            lastSym.text = "-"; lastPnl.text = ""; lastEntry.text = "-"; lastExit.text = "-"; lastChange.text = "-"; lastSize.text = "-"
            lastReason.text = "henüz kapanan işlem yok"
        } else {
            lastSym.text = "$${last.symbol}"
            lastPnl.text = signed(last.pnl); lastPnl.setTextColor(C.pnl(last.pnl))
            lastEntry.text = price(last.entryPrice); lastExit.text = price(last.exitPrice)
            lastChange.text = pct((last.exitPrice / last.entryPrice - 1) * 100); lastChange.setTextColor(C.pnl(last.pnl))
            lastSize.text = money(last.cost)
            lastReason.text = "gerekçe: ${last.reason} · ${ago(last.exitTs)} önce"
        }

        // sonuç
        val mx = maxOf(cfg.budget, equity, 1.0)
        val trackW = (startBar.parent as? View)?.width ?: 0
        if (trackW > 0) {
            startBar.layoutParams = FrameLayout.LayoutParams((trackW * cfg.budget / mx).toInt(), dp(6))
            nowBar.layoutParams = FrameLayout.LayoutParams((trackW * equity / mx).toInt(), dp(6))
            nowBar.background = rounded(if (equity >= cfg.budget) C.cyan else C.red, dpf(4))
        }
        startVal.text = money(cfg.budget); nowVal.text = money(equity); nowVal.setTextColor(C.pnl(equity - cfg.budget))
        resultWL.text = "$wins K / $losses Z · ${pct(if (cfg.budget > 0) (equity / cfg.budget - 1) * 100 else 0.0)}"
        spark.lineColor = if (equity >= cfg.budget) C.green else C.red
        spark.values = BotState.equitySeries()

        renderFeed(st?.events.orEmpty())
        renderRisk(st?.risk, running)

        if (page == 2) renderHistory(trades)
        if (page == 3) strategies.refresh()
        if (page == 6) renderScanner(st?.candidates.orEmpty(), cfg.minScore, st?.universe ?: 0, st?.scanned ?: 0)
        if (page == 5) logView.text = BotState.logText().ifEmpty { "Henüz kayıt yok. Botu başlatın." }
    }
}
