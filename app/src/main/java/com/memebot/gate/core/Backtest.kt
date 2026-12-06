package com.memebot.gate.core

/** Çıkış gerekçesine göre gruplanmış sonuçlar. */
data class ReasonStat(val reason: String, val count: Int, val wins: Int, val pnl: Double, val avgPct: Double)

fun reasonCategory(r: String): String = when {
    r.startsWith("zarar kes") -> "zarar kes"
    r.startsWith("kâr al") -> "kâr al"
    r.startsWith("iz süren") -> "iz süren stop"
    r.startsWith("süre doldu") -> "süre doldu"
    r.startsWith("trend bozuldu") -> "trend bozuldu"
    r.startsWith("ters mum") -> "ters mum"
    r.contains("durdu") || r.contains("kapandı") -> "bot durduruldu"
    else -> "diğer"
}

fun reasonStats(trades: List<ClosedTrade>): List<ReasonStat> =
    trades.groupBy { reasonCategory(it.reason) }.map { (k, v) ->
        ReasonStat(k, v.size, v.count { it.pnl > 0 }, v.sumOf { it.pnl }, v.map { it.pnlPct }.average())
    }.sortedBy { it.pnl }

data class BtTrade(val symbol: String, val pnlPct: Double, val reason: String, val bars: Int)

data class BtResult(
    val minScore: Double, val slAtr: Double, val tpAtr: Double,
    val trades: Int, val wins: Int, val totalPct: Double, val profitFactor: Double,
    val avgWin: Double, val avgLoss: Double, val byReason: List<ReasonStat>,
) {
    val winRate get() = if (trades == 0) 0.0 else wins * 100.0 / trades
}

/**
 * Geçmiş mumlarla strateji testi.
 * Not: geçmişte alış/satış akışı, spread ve diğer borsa verisi olmadığı için puan
 * sadece mumlardan hesaplanır; gerçek botun puanından biraz farklıdır.
 */
object Backtester {
    private class Bar(val score: Double, val pass: Boolean, val atr: Double)

    /** Her mum için puanı bir kez hesaplar (ayar taramasında tekrar kullanılır). */
    private fun precompute(c: List<Candle>, cfg: Config): List<Bar?> {
        val out = ArrayList<Bar?>(c.size)
        for (i in c.indices) {
            if (i < 60) { out.add(null); continue }
            val w = c.subList(maxOf(0, i - 119), i + 1)
            val sc = Analysis.score(w, null, emptyList(), null, cfg)
            out.add(Bar(sc.value, hardFilter(sc.m, cfg) == null, sc.m["atr"] ?: 0.0))
        }
        return out
    }

    private fun simulate(sym: String, c: List<Candle>, bars: List<Bar?>, cfg: Config, exits: List<String?>): List<BtTrade> {
        val fee = cfg.feePct / 100
        val slip = 0.0005
        val mpc = minutesPerCandle(cfg.timeframe)
        val minHoldBars = Math.ceil(cfg.minHoldMinutes / mpc).toInt()
        val maxHoldBars = maxOf(1, (cfg.maxHoldMinutes / mpc).toInt())
        val cooldownBars = Math.ceil(cfg.cooldownMinutes / mpc).toInt()
        val out = mutableListOf<BtTrade>()
        var i = 60
        while (i < c.size - 1) {
            val b = bars[i]
            if (b == null || !b.pass || b.score < cfg.minScore) { i++; continue }
            // bir sonraki mumun açılışında gir (limit emirde biraz daha iyi, piyasada biraz daha kötü fiyat)
            val entry = c[i + 1].open * (if (cfg.limitOrders) 1.0 else 1 + slip)
            val st = stopsFor(cfg, b.atr)
            val slPx = entry * (1 - st[0] / 100); val tpPx = entry * (1 + st[1] / 100)
            var peak = entry
            var exitPx = c.last().close; var reason = "test sonu"; var j = i + 1
            while (j < c.size) {
                val k = c[j]
                // aynı mumda ikisi de olduysa önce zarar kes varsayılır (temkinli)
                if (k.low <= slPx) { exitPx = slPx * (1 - slip); reason = "zarar kes"; break }
                if (k.high >= tpPx) { exitPx = tpPx; reason = "kâr al"; break }
                peak = maxOf(peak, k.high)
                val gain = (peak / entry - 1) * 100
                if (gain >= st[3] && k.close <= peak * (1 - st[2] / 100)) { exitPx = k.close * (1 - slip); reason = "iz süren stop"; break }
                val held = j - i
                if (held >= minHoldBars && exits[j] != null) { exitPx = k.close * (1 - slip); reason = exits[j]!!; break }
                if (held >= maxHoldBars) { exitPx = k.close * (1 - slip); reason = "süre doldu"; break }
                j++
            }
            val pct = ((exitPx * (1 - fee)) / (entry / (1 - fee)) - 1) * 100
            out += BtTrade(sym, pct, reason, j - i)
            i = j + 1 + cooldownBars
        }
        return out
    }

    private fun summarize(cfg: Config, trades: List<BtTrade>): BtResult {
        val w = trades.filter { it.pnlPct > 0 }; val l = trades.filter { it.pnlPct <= 0 }
        val gw = w.sumOf { it.pnlPct }; val gl = -l.sumOf { it.pnlPct }
        // her işlem bütçenin 1/maxPositions'ı ile yapılır
        val total = trades.sumOf { it.pnlPct } / cfg.maxPositions
        val byReason = trades.groupBy { reasonCategory(it.reason) }.map { (k, v) ->
            ReasonStat(k, v.size, v.count { it.pnlPct > 0 }, v.sumOf { it.pnlPct } / cfg.maxPositions, v.map { it.pnlPct }.average())
        }.sortedBy { it.pnl }
        return BtResult(cfg.minScore, cfg.slAtr, cfg.tpAtr, trades.size, w.size, total,
            if (gl > 0) gw / gl else if (gw > 0) 99.0 else 0.0,
            if (w.isEmpty()) 0.0 else gw / w.size, if (l.isEmpty()) 0.0 else -gl / l.size, byReason)
    }

    /**
     * data: coin -> mumlar. Mevcut ayarı ve bir ayar ızgarasını test eder.
     * Dönen liste: ilk eleman mevcut ayar, kalanlar en iyiden kötüye.
     */
    fun sweep(
        data: Map<String, List<Candle>>, base: Config,
        scores: List<Double> = listOf(60.0, 70.0, 80.0),
        sls: List<Double> = listOf(1.0, 1.5, 2.0),
        tps: List<Double> = listOf(2.0, 3.0, 4.5),
        progress: (String) -> Unit = {},
    ): List<BtResult> {
        val pre = HashMap<String, Pair<List<Bar?>, List<String?>>>()
        var k = 0
        for ((sym, c) in data) {
            k++; progress("puanlar hesaplanıyor $k/${data.size} · $sym")
            if (c.size < 100) continue
            val exits = c.indices.map { i -> if (i < 30) null else Analysis.exitSignal(c.subList(maxOf(0, i - 59), i + 1)) }
            pre[sym] = precompute(c, base) to exits
        }
        fun runWith(cfg: Config): BtResult {
            val all = mutableListOf<BtTrade>()
            for ((sym, p) in pre) all += simulate(sym, data[sym]!!, p.first, cfg, p.second)
            return summarize(cfg, all)
        }
        progress("ayarlar deneniyor...")
        val current = runWith(base)
        val grid = mutableListOf<BtResult>()
        for (s in scores) for (sl in sls) for (tp in tps) {
            grid += runWith(base.copy(minScore = s, slAtr = sl, tpAtr = tp, atrStops = true))
        }
        // en az 10 işlem yapan ayarlar arasında toplam getiriye göre sırala
        val ranked = grid.sortedWith(compareByDescending<BtResult> { it.trades >= 10 }.thenByDescending { it.totalPct })
        return listOf(current) + ranked
    }
}
