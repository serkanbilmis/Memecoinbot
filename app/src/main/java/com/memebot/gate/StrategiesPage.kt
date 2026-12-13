package com.memebot.gate

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.memebot.gate.core.Candle
import com.memebot.gate.core.DcaTest
import com.memebot.gate.core.FundingTest
import com.memebot.gate.core.GateClient
import com.memebot.gate.core.StratStatus
import com.memebot.gate.core.TrendTest
import com.memebot.gate.core.UrlHttp
import com.memebot.gate.core.EvType
import com.memebot.gate.core.STABLES
import com.memebot.gate.ui.C
import com.memebot.gate.ui.alpha
import com.memebot.gate.ui.ago
import com.memebot.gate.ui.card
import com.memebot.gate.ui.dp
import com.memebot.gate.ui.dpf
import com.memebot.gate.ui.hbox
import com.memebot.gate.ui.lp
import com.memebot.gate.ui.money
import com.memebot.gate.ui.mono
import com.memebot.gate.ui.pct
import com.memebot.gate.ui.rounded
import com.memebot.gate.ui.signed
import com.memebot.gate.ui.spacer
import com.memebot.gate.ui.tag
import com.memebot.gate.ui.text
import com.memebot.gate.ui.vbox

/** "Stratejiler" sekmesi: Trend takibi, Funding arbitrajı, DCA ve kısa vade botu. */
class StrategiesPage(private val a: Activity, private val prefs: Prefs) {
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val M = LinearLayout.LayoutParams.MATCH_PARENT
    private val ui = Handler(Looper.getMainLooper())
    private val fields = HashMap<String, EditText>()
    private val switches = HashMap<String, Switch>()
    private val chipSel = HashMap<String, String>()
    private val chipViews = HashMap<String, MutableMap<String, TextView>>()
    private val cards = HashMap<String, Card>()
    lateinit var root: View; private set
    @Volatile private var testing = false

    // ---------------------------------------------------------------- yardımcılar
    private fun field(key: String, label: String, value: String, numeric: Boolean = true): View = with(a) {
        val box = vbox()
        box.addView(mono(label, 10f, C.sub, true).apply { setPadding(dp(2), 0, 0, dp(5)) })
        val e = EditText(this).apply {
            setText(value); inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
            setSingleLine(); textSize = 14f; setTextColor(C.text)
            background = rounded(C.card2, dpf(10), dp(1), C.line); setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        fields[key] = e; box.addView(e); box
    }

    private fun row2(v1: View, v2: View) = a.hbox().apply {
        gravity = Gravity.TOP; layoutParams = a.lp(top = 10)
        addView(v1, LinearLayout.LayoutParams(0, W, 1f).apply { setMargins(0, 0, a.dp(8), 0) })
        addView(v2, LinearLayout.LayoutParams(0, W, 1f))
    }

    private fun chips(key: String, label: String, options: List<Pair<String, String>>, current: String): View = with(a) {
        val box = vbox().apply { layoutParams = lp(top = 10) }
        box.addView(mono(label, 10f, C.sub, true).apply { setPadding(dp(2), 0, 0, dp(5)) })
        val r = hbox(); val map = LinkedHashMap<String, TextView>()
        chipSel[key] = current
        options.forEachIndexed { i, (k, l) ->
            val c = mono(l, 12f, C.text, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)); isClickable = true
                setOnClickListener { chipSel[key] = k; paint(key) }
            }
            map[k] = c
            r.addView(c, LinearLayout.LayoutParams(0, W, 1f).apply { if (i < options.size - 1) setMargins(0, 0, dp(6), 0) })
        }
        chipViews[key] = map
        box.addView(r); paint(key); box
    }

    private fun paint(key: String) = chipViews[key]?.forEach { (k, v) ->
        val on = chipSel[key] == k
        v.setTextColor(if (on) Color.BLACK else C.sub)
        v.background = rounded(if (on) C.cyan else C.card2, a.dpf(8), a.dp(1), if (on) C.cyan else C.line)
    }

    private fun sw(parent: LinearLayout, key: String, title: String, sub: String, on: Boolean) = with(a) {
        val r = hbox().apply { layoutParams = lp(top = 10) }
        val t = vbox(); t.addView(text(title, 13.5f, C.text, true))
        if (sub.isNotEmpty()) t.addView(mono(sub, 10f, C.sub).apply { setPadding(0, dp(3), dp(8), 0) })
        r.addView(t, LinearLayout.LayoutParams(0, W, 1f))
        val s = Switch(this).apply { isChecked = on }
        switches[key] = s; r.addView(s); parent.addView(r)
    }

    private fun btn(t: String, col: Int, act: () -> Unit) = a.text(t, 14f, if (col == C.cyan || col == C.amber) Color.BLACK else col, true).apply {
        gravity = Gravity.CENTER; isClickable = true; setPadding(0, a.dp(11), 0, a.dp(11))
        background = if (col == C.cyan || col == C.amber) rounded(col, a.dpf(12)) else rounded(C.card, a.dpf(12), a.dp(1), alpha(col, 0x99))
        setOnClickListener { act() }
    }

    private inner class Card(val key: String, val color: Int, title: String, desc: String, badge: String?) {
        val root = a.card(14).apply { layoutParams = a.lp(bottom = 12) }
        val enable: Switch
        val stats = ArrayList<TextView>()
        val action: TextView
        val posBox: LinearLayout
        val tableBox: LinearLayout
        val evBox: LinearLayout
        val settings: LinearLayout
        val testOut: LinearLayout
        var sig = ""

        init {
            with(a) {
                val h = hbox()
                h.addView(mono("■", 14f, color, true).apply { setPadding(0, 0, dp(8), 0) })
                h.addView(text(title, 17f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
                badge?.let { h.addView(tag(it, C.amber, 9.5f)); h.addView(spacer(8, 1)) }
                enable = Switch(this); h.addView(enable)
                switches["${key}_on"] = enable
                root.addView(h)
                root.addView(mono(desc, 10.5f, C.sub).apply { setPadding(0, dp(6), 0, 0); setLineSpacing(0f, 1.2f) })
                val sr = hbox().apply { layoutParams = lp(top = 12); background = rounded(C.card2, dpf(10)); setPadding(dp(10), dp(8), dp(10), dp(8)) }
                listOf("bütçe", "yatırılan", "değer", "k/z").forEach { l ->
                    val c = vbox(); val v = mono("-", 12.5f, C.text, true)
                    c.addView(v); c.addView(mono(l, 9f, C.faint).apply { setPadding(0, dp(3), 0, 0) })
                    stats += v; sr.addView(c, LinearLayout.LayoutParams(0, W, 1f))
                }
                root.addView(sr)
                action = mono("-", 10.5f, color, true).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.15f) }
                root.addView(action)
                posBox = vbox(); root.addView(posBox)
                tableBox = vbox(); root.addView(tableBox)
                evBox = vbox(); root.addView(evBox)
                settings = vbox().apply { layoutParams = lp(top = 12) }
                root.addView(View(this).apply { setBackgroundColor(C.line) }, lp(h = dp(1), top = 12))
                root.addView(mono("AYARLAR", 9.5f, C.faint, true).apply { setPadding(0, dp(10), 0, 0) })
                root.addView(settings)
                testOut = vbox(); root.addView(testOut)
            }
        }

        fun bind(s: StratStatus?, running: Boolean) {
            if (s == null) {
                stats.forEach { it.text = "-" }
                action.text = if (!enable.isChecked) "kapalı" else if (running) "başlatılıyor..." else "bot durdu · Terminal'den ▶ ile başlatın"
                action.setTextColor(C.sub)
                if (sig != "none") { sig = "none"; posBox.removeAllViews(); tableBox.removeAllViews(); evBox.removeAllViews() }
                return
            }
            val pnl = s.realized + s.value - s.invested
            stats[0].text = money(s.budget); stats[1].text = money(s.invested); stats[2].text = money(s.value)
            stats[3].text = signed(pnl); stats[3].setTextColor(C.pnl(pnl))
            action.text = (if (!s.ok) "⚠ " else "") + s.action + (if (s.next.isNotEmpty()) "\n" + s.next else "") +
                "\n${s.trades} kapanan işlem · gerçekleşen ${signed(s.realized)}" + (if (s.live) " · GERÇEK" else " · sanal")
            action.setTextColor(if (s.ok) color else C.red)
            val newSig = s.positions.joinToString { it.symbol + "%.4f".format(it.price) } + "|" + s.table.hashCode() + "|" + s.events.firstOrNull()?.ts
            if (newSig == sig) return
            sig = newSig
            with(a) {
                posBox.removeAllViews()
                if (s.positions.isNotEmpty()) {
                    posBox.addView(mono("POZİSYONLAR", 9.5f, C.faint, true).apply { setPadding(0, dp(10), 0, dp(2)) })
                    s.positions.forEach { p ->
                        val r = vbox().apply { setPadding(dp(8), dp(6), dp(8), dp(6)); background = rounded(C.card2, dpf(8)); layoutParams = lp(top = 4) }
                        val t = hbox()
                        t.addView(mono("$${p.symbol}", 12.5f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
                        t.addView(mono("${signed(p.pnl)} (${pct(p.pnlPct)})", 12f, C.pnl(p.pnl), true))
                        r.addView(t)
                        r.addView(mono("${money(p.cost)} · ${p.info} · ${ago(p.since)}", 10f, C.sub).apply { setPadding(0, dp(3), 0, 0) })
                        posBox.addView(r)
                    }
                }
                tableBox.removeAllViews()
                if (s.table.isNotEmpty()) {
                    tableBox.addView(mono(if (key == "fund") "EN İYİ FUNDING FIRSATLARI" else "COİNLER", 9.5f, C.faint, true).apply { setPadding(0, dp(10), 0, dp(4)) })
                    val all = listOf(s.tableHead) + s.table
                    all.forEachIndexed { i, row ->
                        val r = hbox().apply { setPadding(0, dp(3), 0, dp(3)) }
                        row.forEachIndexed { j, cell ->
                            val col = when {
                                i == 0 -> C.faint
                                cell.startsWith("↑") || cell == "KIRILIM" -> C.green
                                cell.startsWith("↓") -> C.red
                                else -> C.text
                            }
                            r.addView(mono(cell, if (i == 0) 9f else 10.5f, col, i > 0 && j == 0).apply { if (j > 0) gravity = Gravity.END },
                                LinearLayout.LayoutParams(0, W, if (j == 0) 1.1f else 1f))
                        }
                        tableBox.addView(r)
                    }
                }
                evBox.removeAllViews()
                if (s.events.isNotEmpty()) {
                    evBox.addView(mono("SON OLAYLAR", 9.5f, C.faint, true).apply { setPadding(0, dp(10), 0, dp(2)) })
                    s.events.take(4).forEach { e ->
                        val c = when (e.type) { EvType.ENTER -> C.green; EvType.EXIT -> C.cyan; EvType.ERROR, EvType.FILTER -> C.red; else -> C.sub }
                        evBox.addView(mono("${ago(e.ts)} · $${e.symbol} · ${e.text}" + (e.pnl?.let { " · ${signed(it)}" } ?: ""), 10f, c)
                            .apply { setPadding(0, dp(3), 0, 0); maxLines = 2 })
                    }
                }
            }
        }

        fun showResult(lines: List<Pair<String, Int>>) = with(a) {
            testOut.removeAllViews()
            val box = vbox().apply { background = rounded(alpha(color, 0x10), dpf(10), dp(1), alpha(color, 0x66)); setPadding(dp(10), dp(8), dp(10), dp(8)); layoutParams = lp(top = 10) }
            lines.forEach { (t, c) -> box.addView(mono(t, 10.5f, c, c != C.sub).apply { setPadding(0, dp(3), 0, 0); setLineSpacing(0f, 1.15f) }) }
            testOut.addView(box)
        }

        fun status(msg: String) = with(a) {
            testOut.removeAllViews(); testOut.addView(mono(msg, 10.5f, C.amber, true).apply { setPadding(0, dp(10), 0, 0) })
        }
    }

    // ---------------------------------------------------------------- sayfa
    fun build(): View = with(a) {
        val body = vbox().apply { setPadding(dp(14), dp(6), dp(14), dp(24)) }
        body.addView(mono("Her strateji kendi bütçesiyle, aynı anda çalışabilir. Değişiklikler 'Kaydet'ten sonra, bot yeniden başlatılınca geçerli olur. " +
            "Gerçek/sanal mod Ayarlar'daki 'Gerçek işlem' anahtarına bağlıdır (funding arbitrajı şimdilik sadece sanal).", 10.5f, C.sub)
            .apply { setPadding(dp(4), 0, dp(4), dp(12)); setLineSpacing(0f, 1.2f) })

        // ---- Trend
        val tc = prefs.trendCfg()
        val trend = Card("trend", C.green, "Trend takibi",
            "4 saatlik veya günlük mumlarda, büyük coinlerde güçlü bir yükseliş başladığında alır (son N mumun zirvesi kırılır, EMA50 > EMA200). " +
                "ATR'ye göre iz süren stopla trend bitene kadar tutar. Ayda birkaç işlem; yatay piyasada küçük zararlar, trendlerde büyük kazançlar hedefler.", null)
        trend.enable.isChecked = prefs.trendOn
        trend.settings.addView(row2(field("trend_budget", "bütçe (usdt)", fmtNum(tc.budget)), field("trend_max", "maks. pozisyon", tc.maxPositions.toString())))
        trend.settings.addView(chips("trend_tf", "mum", listOf("4h" to "4 saat", "1d" to "1 gün"), tc.tf))
        trend.settings.addView(row2(field("trend_breakout", "kırılım (mum sayısı)", tc.breakout.toString()), field("trend_atr", "iz süren stop × ATR", fmtNum(tc.atrMult))))
        trend.settings.addView(field("trend_coins", "coinler (virgülle)", tc.coins.joinToString(", "), numeric = false).apply { layoutParams = lp(top = 10) })
        sw(trend.settings, "trend_btc", "BTC filtresi", "BTC 200 mumluk ortalamanın altındayken yeni alım yapma", tc.btcFilter)
        trend.settings.addView(btn("İleriye dönük test (2 yıl)", C.amber) { runTrendTest(trend) }, lp(top = 12))
        cards["trend"] = trend; body.addView(trend.root)

        // ---- Funding
        val fc = prefs.fundCfg()
        val fund = Card("fund", C.purple, "Funding arbitrajı",
            "Spotta coin alır, vadelide aynı miktarda açığa satar: fiyat hareketi birbirini götürür, vadeli işlemlerin 8 saatte bir ödediği funding ücreti toplanır. " +
                "Yön tahmini yoktur; getiri funding oranına bağlıdır ve oran eksiye dönebilir. Şimdilik gerçek Gate.io verisiyle SANAL çalışır.", "SANAL")
        fund.enable.isChecked = prefs.fundOn
        fund.settings.addView(row2(field("fund_budget", "bütçe (usdt)", fmtNum(fc.budget)), field("fund_pairs", "maks. coin", fc.maxPairs.toString())))
        fund.settings.addView(row2(field("fund_min_apr", "giriş: yıllık % (7g ort.)", fmtNum(fc.minApr)), field("fund_exit_apr", "çıkış: yıllık % altı", fmtNum(fc.exitApr))))
        fund.settings.addView(btn("Geçmiş funding analizi (90 gün)", C.amber) { runFundingTest(fund) }, lp(top = 12))
        cards["fund"] = fund; body.addView(fund.root)

        // ---- DCA
        val dc = prefs.dcaCfg()
        val dca = Card("dca", C.cyan, "Düzenli alım (DCA)",
            "Belirlediğiniz aralıkla sabit tutarda alım yapar, satmaz. Fiyat 30 günlük ortalamanın %10 altındaysa 1,5 kat alır (isteğe bağlı). " +
                "Kısa vadeli kâr değil, uzun vadeli birikim içindir. İlk alım bot başlar başlamaz yapılır.", null)
        dca.enable.isChecked = prefs.dcaOn
        dca.settings.addView(row2(field("dca_amount", "her alım (usdt)", fmtNum(dc.amount)), field("dca_max", "toplam üst limit (usdt)", fmtNum(dc.maxTotal))))
        dca.settings.addView(chips("dca_interval", "sıklık", listOf("daily" to "her gün", "weekly" to "haftalık", "monthly" to "aylık"), dc.interval))
        dca.settings.addView(field("dca_weights", "coinler ve ağırlık (ör. BTC:60, ETH:40)", dc.weights.entries.joinToString(", ") { "${it.key}:${fmtNum(it.value)}" }, numeric = false)
            .apply { layoutParams = lp(top = 10) })
        sw(dca.settings, "dca_dip", "Düşüşte fazla al", "fiyat 30 günlük ortalamanın %10 altındaysa 1,5 kat", dc.dipBonus)
        dca.settings.addView(btn("1 yıllık simülasyon", C.amber) { runDcaTest(dca) }, lp(top = 12))
        cards["dca"] = dca; body.addView(dca.root)

        // ---- Kısa vade
        val sc = card(14).apply { layoutParams = lp(bottom = 12) }
        val sh = hbox()
        sh.addView(mono("■", 14f, C.red, true).apply { setPadding(0, 0, dp(8), 0) })
        sh.addView(text("Kısa vadeli memecoin botu", 16f, C.text, true), LinearLayout.LayoutParams(0, W, 1f))
        val scs = Switch(this).apply { isChecked = prefs.scalpOn }; switches["scalp_on"] = scs; sh.addView(scs)
        sc.addView(sh)
        sc.addView(mono("Önceki 3 işçili dakikalık bot (Terminal sekmesi). Testlerinizde sürekli zarar ettiği için varsayılan olarak kapalı.", 10.5f, C.sub)
            .apply { setPadding(0, dp(6), 0, 0); setLineSpacing(0f, 1.2f) })
        body.addView(sc)

        body.addView(btn("Kaydet", C.cyan) { save() }, lp(top = 4))
        body.addView(mono("Hiçbiri yatırım tavsiyesi değildir. Önce sanal modda en az birkaç hafta izleyin.", 10f, C.faint)
            .apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(14), dp(8), 0) })

        root = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
        root
    }

    private fun fmtNum(v: Double) = if (v == Math.floor(v) && Math.abs(v) < 1e12) v.toLong().toString() else v.toString()

    fun save() {
        listOf("trend_budget", "trend_max", "trend_breakout", "trend_atr", "fund_budget", "fund_pairs", "fund_min_apr", "fund_exit_apr",
            "dca_amount", "dca_max").forEach { k -> fields[k]?.let { prefs.setNum(k, it.text.toString()) } }
        fields["trend_coins"]?.let { prefs.setStr("trend_coins", it.text.toString()) }
        fields["dca_weights"]?.let { prefs.setStr("dca_weights", it.text.toString()) }
        chipSel["trend_tf"]?.let { prefs.setStr("trend_tf", it) }
        chipSel["dca_interval"]?.let { prefs.setStr("dca_interval", it) }
        listOf("trend_on", "dca_on", "fund_on", "scalp_on", "trend_btc", "dca_dip").forEach { k -> switches[k]?.let { prefs.setFlag(k, it.isChecked) } }
        val w = prefs.dcaCfg().weights
        Toast.makeText(a, "Kaydedildi. Bot çalışıyorsa durdurup yeniden başlatın." +
            (if (w.isEmpty()) " (DCA coin listesi okunamadı)" else ""), Toast.LENGTH_LONG).show()
    }

    fun refresh() {
        val running = BotState.running
        val ss = BotState.strats.associateBy { it.key }
        cards["trend"]?.bind(ss["trend"], running)
        cards["fund"]?.bind(ss["funding"], running)
        cards["dca"]?.bind(ss["dca"], running)
    }

    // ---------------------------------------------------------------- testler
    private fun bg(card: Card, block: (post: (String) -> Unit) -> List<Pair<String, Int>>) {
        if (testing) { Toast.makeText(a, "Başka bir test çalışıyor", Toast.LENGTH_SHORT).show(); return }
        save()
        testing = true
        card.status("başlıyor...")
        Thread {
            val res = try { block { m -> ui.post { card.status(m) } } } catch (e: Exception) {
                listOf("Test başarısız: ${e.javaClass.simpleName} ${e.message?.take(100) ?: ""}" to C.red)
            }
            ui.post { card.showResult(res); testing = false }
        }.start()
    }

    private fun runTrendTest(card: Card) = bg(card) { post ->
        val cfg = prefs.trendCfg()
        val fee = prefs.config().feePct
        val g = GateClient(UrlHttp()); post("Gate.io'ya bağlanılıyor..."); g.loadPairs()
        val days = if (cfg.tf == "1d") 1095.0 else 730.0
        val data = LinkedHashMap<String, List<Candle>>()
        cfg.coins.filter { g.pairs.containsKey(it) }.forEachIndexed { i, s ->
            post("${cfg.tf} mumlar indiriliyor ${i + 1}/${cfg.coins.size} · $s")
            try { data[s] = g.candlesHistory(s, cfg.tf, days) } catch (_: Exception) {}
        }
        val btc = data["BTC"] ?: g.candlesHistory("BTC", cfg.tf, days)
        val r = TrendTest.run(data, btc, cfg, fee) { post(it) }
        val out = mutableListOf<Pair<String, Int>>()
        fun line(t: String, v: com.memebot.gate.core.TrendRun) =
            "$t: ${pct(v.totalPct)} · ${v.trades} işlem · başarı %${v.winRate.toInt()} · en büyük düşüş ${"%.1f".format(v.maxDd)}% · ort. kazanç %${"%.1f".format(v.avgWin)} / kayıp %${"%.1f".format(v.avgLoss)}"
        out += "${r.coins} coin · ${cfg.tf} mum · ilk dönem ${"%.0f".format(r.inSample.days)} gün (ayar seçimi), son dönem ${"%.0f".format(r.outSample.days)} gün (hiç görülmemiş veri)" to C.sub
        out += line("İlk dönemde en iyi (N=${r.inSample.breakout}, ATR×${r.inSample.atrMult})", r.inSample) to C.text
        out += line("→ AYNI AYAR SON DÖNEMDE", r.outSample) to C.pnl(r.outSample.totalPct)
        out += line("Sizin ayarınız son dönemde (N=${cfg.breakout}, ATR×${cfg.atrMult})", r.defaultOut) to C.pnl(r.defaultOut.totalPct)
        out += "Karşılaştırma: aynı son dönemde sadece BTC tutmak ${pct(r.btcHoldOut)}" to C.sub
        out += (when {
            r.outSample.trades < 3 -> "Son dönemde çok az işlem var; sonuç anlamlı değil. Daha uzun süre sanal izleyin."
            r.outSample.totalPct > 0 && r.outSample.totalPct > r.btcHoldOut -> "Görülmemiş veride de kârlı ve BTC tutmaktan iyi görünüyor (geçmişte). Sanal modda izlemeye değer."
            r.outSample.totalPct > 0 -> "Görülmemiş veride kârlı ama sadece BTC tutmaktan kötü. Trend takibinin asıl faydası düşüşlerde korumadır; düşüş rakamına bakın."
            else -> "Görülmemiş veride zararda. Bu coin/mum seçimiyle stratejiyi gerçek parayla kullanmayın."
        }) to C.amber
        out += "Toplam getiri, bütçenin ${cfg.maxPositions} eşit parçaya bölündüğü varsayımıyla hesaplanır." to C.faint
        out
    }

    private fun runFundingTest(card: Card) = bg(card) { post ->
        val cfg = prefs.fundCfg()
        val fee = prefs.config().feePct
        val g = GateClient(UrlHttp()); post("vadeli sözleşmeler alınıyor..."); g.loadPairs()
        val vols = g.futuresVolumes()
        val cs = g.futuresContracts().filter { !it.delisting && g.pairs.containsKey(it.base) && it.base !in STABLES }
            .sortedByDescending { vols[it.name] ?: 0.0 }.take(25)
        val hist = LinkedHashMap<String, List<Pair<Long, Double>>>()
        cs.forEachIndexed { i, c ->
            post("funding geçmişi ${i + 1}/${cs.size} · ${c.base}")
            try { hist[c.base] = g.fundingHistoryDays(c.name, 90.0) } catch (_: Exception) {}
        }
        val r = FundingTest.run(hist, cfg, fee)
        listOf(
            "${r.coins} en hacimli vadeli sözleşme · ${"%.0f".format(r.days)} gün · giriş %${cfg.minApr.toInt()}/yıl, çıkış %${cfg.exitApr.toInt()}/yıl" to C.sub,
            "Strateji: toplam ${pct(r.totalPct)} → yıllık ~${pct(r.apr)} (bütçenin tamamına göre)" to C.pnl(r.totalPct),
            "Komisyon/kayma maliyeti ${"%.2f".format(r.costPct)}% · coin değişimi ${r.switches} kez · eksi funding günü ${r.negDays}" to C.text,
            "Sadece BTC'de sürekli hedge: ${pct(r.btcOnlyPct)}" to C.sub,
            "En çok tutulan: " + r.topCoins.joinToString { "${it.first} (${it.second} gün)" } to C.text,
            "Not: spot ile vadeli arasındaki fiyat farkı (baz) değişimi ve tasfiye riski hesaba katılmaz; gerçek sonuç biraz farklı olur." to C.faint,
        )
    }

    private fun runDcaTest(card: Card) = bg(card) { post ->
        val cfg = prefs.dcaCfg()
        val fee = prefs.config().feePct
        val g = GateClient(UrlHttp()); post("Gate.io'ya bağlanılıyor..."); g.loadPairs()
        val daily = LinkedHashMap<String, List<Candle>>()
        cfg.weights.keys.filter { g.pairs.containsKey(it) }.forEach { s ->
            post("günlük mumlar indiriliyor · $s")
            try { daily[s] = g.candlesHistory(s, "1d", 400.0) } catch (_: Exception) {}
        }
        if (daily.isEmpty()) return@bg listOf("Coin bulunamadı: ${cfg.weights.keys.joinToString()}" to C.red)
        val r = DcaTest.run(daily, cfg, fee)
        listOf(
            "${"%.0f".format(r.days)} gün · ${r.buys} alım · ${cfg.interval} · ${"%.2f".format(cfg.amount)} USDT/alım" to C.sub,
            "Yatırılan ${money(r.invested)} → bugünkü değer ${money(r.value)} (${pct(r.pnlPct)})" to C.pnl(r.pnlPct),
            "Aynı parayı başta tek seferde yatırsaydı: ${pct(r.lumpPct)}" to C.sub,
            "En kötü an: yatırılanın ${pct(r.worstPct)} " to C.text,
        ) + r.perCoin.map { (s, spent, v) -> "  $s: ${money(spent)} → ${money(v)} (${pct((v / spent - 1) * 100)})" to C.sub } +
            listOf("DCA kısa vadeli kâr için değildir; sonuç büyük ölçüde coinin o dönemdeki yönüne bağlıdır." to C.faint)
    }
}
