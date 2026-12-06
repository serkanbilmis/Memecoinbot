package com.memebot.gate

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.memebot.gate.core.EvType
import com.memebot.gate.ui.C
import com.memebot.gate.ui.alpha
import com.memebot.gate.ui.card
import com.memebot.gate.ui.dp
import com.memebot.gate.ui.dpf
import com.memebot.gate.ui.hbox
import com.memebot.gate.ui.lp
import com.memebot.gate.ui.mono
import com.memebot.gate.ui.price
import com.memebot.gate.ui.rounded
import com.memebot.gate.ui.spacer
import com.memebot.gate.ui.tag
import com.memebot.gate.ui.text
import com.memebot.gate.ui.vbox
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "Canlı" sekmesi: Gate.io'daki memecoin alım/satımlarını gerçekleştiği anda gösterir. */
class LivePage(private val a: Activity, private val prefs: Prefs, private val openTerminal: () -> Unit) {
    private val W = LinearLayout.LayoutParams.WRAP_CONTENT
    private val M = LinearLayout.LayoutParams.MATCH_PARENT
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var filter: String? = null

    lateinit var root: View; private set
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var modeLabel: TextView
    private lateinit var screenChip: TextView
    private lateinit var botBanner: LinearLayout
    private lateinit var botText: TextView
    private lateinit var buyAmt: TextView
    private lateinit var sellAmt: TextView
    private lateinit var buyBar: View
    private lateinit var sellBar: View
    private lateinit var pctText: TextView
    private lateinit var tapeTitle: TextView
    private val coinRows = mutableListOf<CoinRow>()
    private val tapeRows = mutableListOf<TapeRow>()

    fun build(): View = with(a) {
        val body = vbox().apply { setPadding(dp(14), dp(12), dp(14), dp(24)) }

        // başlık
        val head = hbox()
        val ht = vbox()
        modeLabel = mono("GATE.IO · MEMECOIN · ANLIK", 10f, C.faint, true)
        ht.addView(modeLabel)
        ht.addView(text("Canlı Piyasa", 24f, C.text, true).apply { setPadding(0, dp(4), 0, 0) })
        head.addView(ht, LinearLayout.LayoutParams(0, W, 1f))
        status = tag("● bağlanıyor", C.amber, 11f)
        head.addView(status)
        body.addView(head)

        val ir = hbox().apply { layoutParams = lp(top = 10) }
        info = mono("", 11f, C.sub)
        ir.addView(info, LinearLayout.LayoutParams(0, W, 1f))
        screenChip = tag("", C.cyan, 10f).apply { isClickable = true; setOnClickListener { toggleScreen() } }
        ir.addView(screenChip)
        body.addView(ir)

        // botun son kararı
        botBanner = hbox().apply {
            layoutParams = lp(top = 12); setPadding(dp(12), dp(10), dp(12), dp(10)); isClickable = true
            setOnClickListener { openTerminal() }
        }
        botBanner.addView(tag("BOT", C.purple))
        botText = mono("", 11.5f, C.text, true).apply { setPadding(dp(10), 0, 0, 0); maxLines = 2 }
        botBanner.addView(botText, LinearLayout.LayoutParams(0, W, 1f))
        botBanner.addView(mono(" ›", 16f, C.faint))
        body.addView(botBanner)

        // alış / satış baskısı
        body.addView(sectionLabel("SON 60 SN · ALIŞ vs SATIŞ"))
        val pc = card(14)
        val amts = hbox()
        buyAmt = mono("ALIŞ $0", 15f, C.green, true); sellAmt = mono("SATIŞ $0", 15f, C.red, true)
        amts.addView(buyAmt); amts.addView(spacer()); amts.addView(sellAmt)
        pc.addView(amts)
        val bar = hbox().apply { layoutParams = lp(h = dp(10), top = 10) }
        buyBar = View(this).apply { background = rounded(C.green, dpf(5)) }
        sellBar = View(this).apply { background = rounded(C.red, dpf(5)) }
        bar.addView(buyBar, LinearLayout.LayoutParams(0, M, 1f))
        bar.addView(View(this), LinearLayout.LayoutParams(dp(3), M))
        bar.addView(sellBar, LinearLayout.LayoutParams(0, M, 1f))
        pc.addView(bar)
        pctText = mono("", 10.5f, C.sub).apply { setPadding(0, dp(8), 0, 0); gravity = Gravity.CENTER }
        pc.addView(pctText, lp())
        body.addView(pc)

        // coin listesi
        body.addView(sectionLabel("COİNLER · dokun: sadece o coinin işlemleri"))
        val cc = card(8)
        cc.addView(headerRow(listOf("COİN" to 84, "FİYAT" to 0, "24S" to 64, "BASKI" to 62)))
        repeat(15) { CoinRow().also { coinRows += it; cc.addView(it.row) } }
        body.addView(cc)

        // işlem şeridi
        val tl = hbox().apply { layoutParams = lp(top = 18, bottom = 8, start = 2, end = 2) }
        tl.addView(mono("CANLI İŞLEMLER", 11f, C.sub, true), LinearLayout.LayoutParams(0, W, 1f))
        tapeTitle = mono("tümü", 11f, C.cyan, true).apply { isClickable = true; setOnClickListener { filter = null } }
        tl.addView(tapeTitle)
        body.addView(tl)
        val tc = card(8)
        tc.addView(headerRow(listOf("SAAT" to 62, "COİN" to 0, "YÖN" to 54, "FİYAT" to 86, "TUTAR" to 70)))
        repeat(30) { TapeRow().also { tapeRows += it; tc.addView(it.row) } }
        body.addView(tc)
        body.addView(mono("🐋 = 2.000 USDT ve üzeri tek işlem", 10f, C.faint).apply { setPadding(dp(4), dp(8), 0, 0) })

        root = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
        applyScreen()
        root
    }

    private fun sectionLabel(s: String) = a.mono(s, 11f, C.sub, true).apply { layoutParams = a.lp(top = 18, bottom = 8, start = 2) }

    private fun headerRow(cols: List<Pair<String, Int>>) = a.hbox().apply {
        setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(8))
        cols.forEach { (t, w) ->
            val tv = a.mono(t, 9.5f, C.faint, true)
            if (t == "TUTAR" || t == "24S" || t == "BASKI") tv.gravity = Gravity.END
            addView(tv, if (w == 0) LinearLayout.LayoutParams(0, W, 1f) else LinearLayout.LayoutParams(a.dp(w), W))
        }
    }

    private inner class CoinRow {
        val row = a.hbox().apply { setPadding(a.dp(6), a.dp(7), a.dp(6), a.dp(7)); isClickable = true }
        val sym = a.mono("", 12.5f, C.text, true)
        val px = a.mono("", 12f, C.text).apply { setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(2)) }
        val ch = a.mono("", 11.5f, C.sub, true).apply { gravity = Gravity.END }
        val bBar = View(a); val sBar = View(a)
        var symbol: String? = null
        init {
            row.addView(sym, LinearLayout.LayoutParams(a.dp(84), W))
            row.addView(px, LinearLayout.LayoutParams(0, W, 1f))
            row.addView(ch, LinearLayout.LayoutParams(a.dp(64), W))
            val bar = a.hbox().apply { setPadding(a.dp(10), 0, 0, 0) }
            bBar.background = rounded(C.green, a.dpf(3)); sBar.background = rounded(C.red, a.dpf(3))
            bar.addView(bBar, LinearLayout.LayoutParams(0, a.dp(6), 1f)); bar.addView(sBar, LinearLayout.LayoutParams(0, a.dp(6), 1f))
            row.addView(bar, LinearLayout.LayoutParams(a.dp(62), W))
            row.setOnClickListener { symbol?.let { filter = if (filter == it) null else it } }
        }
    }

    private inner class TapeRow {
        val row = a.hbox().apply { setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6)) }
        val time = a.mono("", 10.5f, C.faint)
        val sym = a.mono("", 12f, C.text, true)
        val side = a.tag("", C.green, 9.5f)
        val px = a.mono("", 11f, C.text)
        val amt = a.mono("", 11.5f, C.text, true).apply { gravity = Gravity.END }
        init {
            row.addView(time, LinearLayout.LayoutParams(a.dp(62), W))
            row.addView(sym, LinearLayout.LayoutParams(0, W, 1f))
            row.addView(side, LinearLayout.LayoutParams(a.dp(48), W).apply { setMargins(0, 0, a.dp(6), 0) })
            row.addView(px, LinearLayout.LayoutParams(a.dp(86), W))
            row.addView(amt, LinearLayout.LayoutParams(a.dp(70), W))
        }
    }

    private fun usd(x: Double) = when {
        x >= 1_000_000 -> "$%.2fM".format(x / 1_000_000)
        x >= 1_000 -> "$%.1fk".format(x / 1_000)
        x >= 10 -> "$%.0f".format(x)
        else -> "$%.2f".format(x)
    }

    private fun toggleScreen() {
        prefs.keepScreen = !prefs.keepScreen
        applyScreen()
    }

    fun applyScreen() {
        if (prefs.keepScreen) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::screenChip.isInitialized) screenChip.text = if (prefs.keepScreen) "☀ ekran açık" else "☾ ekran kapanabilir"
    }

    /** Saniyede birkaç kez çağrılır. */
    fun refresh() {
        val d = LiveFeed.data
        val now = System.currentTimeMillis()
        val fresh = now - d.lastMsgAt < 10_000
        val (txt, col) = when {
            LiveFeed.connected && fresh -> "● CANLI" to C.green
            LiveFeed.connected -> "● bekleniyor" to C.amber
            LiveFeed.status.startsWith("bağlantı koptu") || LiveFeed.status.startsWith("hata") -> "● koptu" to C.red
            else -> "● bağlanıyor" to C.amber
        }
        status.text = txt; status.setTextColor(col)
        status.background = rounded(alpha(col, 0x22), a.dpf(6), a.dp(1), alpha(col, 0x88))
        modeLabel.text = if (LiveFeed.allCoins) "GATE.IO · TÜM COİNLER (en hacimli 120) · ANLIK" else "GATE.IO · MEMECOIN · ANLIK"
        val ticks = d.tickViews()
        info.text = "${d.tradesPerMinute()} işlem/dk · ${ticks.size} coin" +
            (if (!LiveFeed.connected) " · ${LiveFeed.status}" else "")

        // bot bandı
        val ev = BotState.status?.events?.firstOrNull()
        botBanner.background = rounded(alpha(C.purple, 0x14), a.dpf(12), a.dp(1), alpha(C.purple, 0x66))
        val rk = BotState.status?.risk
        val riskTxt = if (BotState.running && rk != null && rk.level != "ÖLÇÜLMEDİ") " · risk ${rk.level}" else ""
        botText.text = when {
            !BotState.running -> "Bot durdu · Terminal'den başlatın"
            ev == null -> "Bot çalışıyor · ilk karar bekleniyor"
            else -> {
                val k = when (ev.type) { EvType.ENTER -> "ALDI"; EvType.EXIT -> "SATTI"; EvType.PASS -> "ONAYLADI"; EvType.FILTER -> "ELEDİ"; EvType.SCAN -> "FARK ETTİ"; EvType.ERROR -> "HATA" }
                "${clock.format(Date(ev.ts)).take(5)} · $k $${ev.symbol} · ${ev.text}"
            }
        } + riskTxt

        // baskı
        val (b, s) = d.pressure()
        buyAmt.text = "ALIŞ ${usd(b)}"; sellAmt.text = "SATIŞ ${usd(s)}"
        val tot = b + s
        val bw = if (tot > 0) (b / tot).toFloat() else 0.5f
        buyBar.layoutParams = LinearLayout.LayoutParams(0, M, bw.coerceAtLeast(0.02f))
        sellBar.layoutParams = LinearLayout.LayoutParams(0, M, (1 - bw).coerceAtLeast(0.02f))
        pctText.text = if (tot > 0) "alıcılar %${(bw * 100).toInt()} · satıcılar %${100 - (bw * 100).toInt()}" else "işlem bekleniyor..."

        // coinler
        val sorted = ticks.sortedWith(compareByDescending<com.memebot.gate.core.TickView> { it.trades60 }.thenByDescending { it.quoteVol })
        coinRows.forEachIndexed { i, r ->
            val t = sorted.getOrNull(i)
            if (t == null) { r.row.visibility = View.GONE; return@forEachIndexed }
            r.row.visibility = View.VISIBLE
            r.symbol = t.symbol
            r.sym.text = "$${t.symbol}"
            r.sym.setTextColor(if (filter == t.symbol) C.cyan else C.text)
            r.px.text = price(t.last)
            val flash = now - t.dirAt < 700
            r.px.background = if (flash) rounded(alpha(if (t.dir > 0) C.green else C.red, 0x55), a.dpf(4)) else null
            r.px.setTextColor(if (flash) C.text else if (t.dir > 0) C.green else if (t.dir < 0) C.red else C.text)
            r.ch.text = "%+.1f%%".format(t.change24); r.ch.setTextColor(C.pnl(t.change24))
            val tt = t.buy60 + t.sell60
            val w = if (tt > 0) (t.buy60 / tt).toFloat() else 0.5f
            r.bBar.layoutParams = LinearLayout.LayoutParams(0, a.dp(6), w.coerceAtLeast(0.03f))
            r.sBar.layoutParams = LinearLayout.LayoutParams(0, a.dp(6), (1 - w).coerceAtLeast(0.03f))
            r.row.background = if (filter == t.symbol) rounded(alpha(C.cyan, 0x14), a.dpf(8)) else null
        }

        // işlem şeridi
        tapeTitle.text = filter?.let { "$$it ✕" } ?: "tümü"
        val trades = d.recentTrades(tapeRows.size, filter)
        tapeRows.forEachIndexed { i, r ->
            val t = trades.getOrNull(i)
            if (t == null) { r.row.visibility = if (i == 0) View.VISIBLE else View.GONE; if (i == 0) { r.time.text = ""; r.sym.text = "işlem bekleniyor..."; r.side.text = ""; r.side.background = null; r.px.text = ""; r.amt.text = "" }; return@forEachIndexed }
            r.row.visibility = View.VISIBLE
            val c = if (t.buy) C.green else C.red
            r.time.text = clock.format(Date(t.ts))
            r.sym.text = "$${t.symbol}"
            r.side.text = if (t.buy) "ALIŞ" else "SATIŞ"; r.side.setTextColor(c)
            r.side.background = rounded(alpha(c, 0x22), a.dpf(6), a.dp(1), alpha(c, 0x88))
            r.px.text = price(t.price)
            val whale = t.usdt >= 2000
            r.amt.text = (if (whale) "🐋" else "") + usd(t.usdt); r.amt.setTextColor(c)
            val age = now - t.ts
            r.row.background = when {
                whale -> rounded(alpha(C.amber, 0x22), a.dpf(8), a.dp(1), alpha(C.amber, 0x77))
                age < 1500 -> rounded(alpha(c, 0x1C), a.dpf(8))
                else -> null
            }
        }
    }
}
