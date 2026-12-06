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

/** Giriş kuralı seçeneği. */
data class EntryVariant(val name: String, val htf: Boolean, val btc: Boolean)

data class BtResult(
    val variant: String, val htf: Boolean, val btc: Boolean,
    val minScore: Double, val slAtr: Double, val tpAtr: Double, val feePct: Double,
    val trades: Int, val wins: Int, val totalPct: Double, val profitFactor: Double,
    val avgWin: Double, val avgLoss: Double, val byReason: List<ReasonStat>,
) {
    val winRate get() = if (trades == 0) 0.0 else wins * 100.0 / trades
    val perTrade get() = if (trades == 0) 0.0 else totalPct / trades
}

data class FeeRow(val feePct: Double, val current: BtResult, val best: BtResult?)

data class BtReport(val current: BtResult, val ranked: List<BtResult>, val fees: List<FeeRow>, val days: Double, val coins: Int,
                    val orders: List<Pair<String, BtResult>> = emptyList(), val exitsCmp: List<Pair<String, BtResult>> = emptyList())

/**
 * Geçmiş mumlarla strateji testi.
 * Not: geçmişte alış/satış akışı, spread ve diğer borsa verisi olmadığı için puan
 * sadece mumlardan hesaplanır; gerçek botun puanından biraz farklıdır.
 */
object Backtester {
    private class Bar(val ts: Long, val score: Double, val pass: Boolean, val atr: Double, val htfOk: Boolean)

    val VARIANTS = listOf(
        EntryVariant("temel", htf = false, btc = false),
        EntryVariant("+1s trend", htf = true, btc = false),
        EntryVariant("+BTC filtresi", htf = false, btc = true),
        EntryVariant("+1s trend +BTC", htf = true, btc = true),
    )

    /** Her mum için puanı bir kez hesaplar (ayar taramasında tekrar kullanılır). */
    private fun precompute(c: List<Candle>, cfg: Config): List<Bar?> {
        val span = 21 * candlesPerHour(cfg.timeframe)
        val longEma = Analysis.ema(c.map { it.close }, span)
        val noHtf = cfg.copy(htfTrend = false)   // 1s trendi aşağıda tüm seri üzerinden ayrı hesaplanır
        val out = ArrayList<Bar?>(c.size)
        for (i in c.indices) {
            if (i < 60) { out.add(null); continue }
            val w = c.subList(maxOf(0, i - 119), i + 1)
            val sc = Analysis.score(w, null, emptyList(), null, noHtf)
            out.add(Bar(c[i].ts, sc.value, hardFilter(sc.m, noHtf) == null, sc.m["atr"] ?: 0.0,
                i >= span / 2 && c[i].close > longEma[i]))
        }
        return out
    }

    /** BTC için zaman damgası -> piyasa uygun mu (botun canlı piyasa filtresiyle aynı kural). */
    fun btcRegime(btc: List<Candle>, tf: String): Map<Long, Boolean> {
        if (btc.size < 30) return emptyMap()
        val n = candlesPerHour(tf)
        val e21 = Analysis.ema(btc.map { it.close }, 21)
        val out = HashMap<Long, Boolean>()
        for (i in btc.indices) {
            if (i < n) { out[btc[i].ts] = true; continue }
            val ch = (btc[i].close / btc[i - n].close - 1) * 100
            out[btc[i].ts] = !(ch < -1.0 || (btc[i].close < e21[i] && ch < -0.4))
        }
        return out
    }

    private fun simulate(sym: String, c: List<Candle>, bars: List<Bar?>, exits: List<String?>,
                         cfg: Config, v: EntryVariant, btcOk: Map<Long, Boolean>): List<BtTrade> {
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
            val ok = b != null && b.pass && b.score >= cfg.minScore &&
                (!v.htf || b.htfOk) && (!v.btc || btcOk[b.ts] != false)
            if (!ok) { i++; continue }
            val half = 0.0005   // alış-satış farkının yarısı (yaklaşık)
            val entry: Double
            if (cfg.limitOrders) {
                // Limit emir en iyi alış fiyatına konur; ancak sonraki mumda fiyat bu seviyenin ALTINA inerse dolar.
                // Yani dolduğunda fiyat zaten aleyhe gitmiştir (gerçek borsadaki gibi).
                val limitPx = c[i].close * (1 - half)
                if (c[i + 1].low >= limitPx) { i++; continue }   // dolmadı, iptal
                entry = limitPx
            } else entry = c[i + 1].open * (1 + half + slip)    // piyasa emri: satış fiyatından + kayma
            val st = stopsFor(cfg, b!!.atr)
            val slPx = entry * (1 - st[0] / 100); val tpPx = entry * (1 + st[1] / 100)
            var peak = entry
            var exitPx = c.last().close; var reason = "test sonu"; var j = i + 1
            while (j < c.size) {
                val k = c[j]
                if (k.low <= slPx) { exitPx = slPx * (1 - slip); reason = "zarar kes"; break }   // temkinli: önce zarar kes
                if (k.high >= tpPx) { exitPx = tpPx; reason = "kâr al"; break }
                peak = maxOf(peak, k.high)
                if ((peak / entry - 1) * 100 >= st[3] && k.close <= peak * (1 - st[2] / 100)) { exitPx = k.close * (1 - slip); reason = "iz süren stop"; break }
                val held = j - i
                if (cfg.earlyExits && held >= minHoldBars && exits[j] != null) { exitPx = k.close * (1 - slip); reason = exits[j]!!; break }
                if (held >= maxHoldBars) { exitPx = k.close * (1 - slip); reason = "süre doldu"; break }
                j++
            }
            val pct = (exitPx * (1 - fee) / (entry * (1 + fee)) - 1) * 100
            out += BtTrade(sym, pct, reason, j - i)
            i = j + 1 + cooldownBars
        }
        return out
    }

    private fun summarize(cfg: Config, v: EntryVariant, trades: List<BtTrade>): BtResult {
        val w = trades.filter { it.pnlPct > 0 }; val l = trades.filter { it.pnlPct <= 0 }
        val gw = w.sumOf { it.pnlPct }; val gl = -l.sumOf { it.pnlPct }
        val total = trades.sumOf { it.pnlPct } / cfg.maxPositions   // her işlem bütçenin 1/maks. coin kadarı
        val byReason = trades.groupBy { reasonCategory(it.reason) }.map { (k, vv) ->
            ReasonStat(k, vv.size, vv.count { it.pnlPct > 0 }, vv.sumOf { it.pnlPct } / cfg.maxPositions, vv.map { it.pnlPct }.average())
        }.sortedBy { it.pnl }
        return BtResult(v.name, v.htf, v.btc, cfg.minScore, cfg.slAtr, cfg.tpAtr, cfg.feePct, trades.size, w.size, total,
            if (gl > 0) gw / gl else if (gw > 0) 99.0 else 0.0,
            if (w.isEmpty()) 0.0 else gw / w.size, if (l.isEmpty()) 0.0 else -gl / l.size, byReason)
    }

    /** Mevcut ayar + giriş varyantları × min. puan × zarar kes/kâr al taraması + komisyon karşılaştırması. */
    fun sweep(
        data: Map<String, List<Candle>>, btc: List<Candle>, base: Config,
        scores: List<Double> = listOf(60.0, 70.0, 80.0),
        exitsGrid: List<Pair<Double, Double>> = listOf(1.0 to 3.0, 1.5 to 3.0, 2.0 to 4.5),
        fees: List<Double> = listOf(0.0, 0.075, 0.1, 0.2),
        progress: (String) -> Unit = {},
    ): BtReport {
        val pre = HashMap<String, Pair<List<Bar?>, List<String?>>>()
        var k = 0
        for ((sym, c) in data) {
            k++; progress("puanlar hesaplanıyor $k/${data.size} · $sym")
            if (c.size < 100) continue
            val exits = c.indices.map { i -> if (i < 30) null else Analysis.exitSignal(c.subList(maxOf(0, i - 59), i + 1)) }
            pre[sym] = precompute(c, base) to exits
        }
        val btcOk = btcRegime(btc, base.timeframe)
        fun runWith(cfg: Config, v: EntryVariant): BtResult {
            val all = mutableListOf<BtTrade>()
            for ((sym, p) in pre) all += simulate(sym, data[sym]!!, p.first, p.second, cfg, v, btcOk)
            return summarize(cfg, v, all)
        }
        val curV = VARIANTS.first { it.htf == base.htfTrend && it.btc == base.marketFilter }
        progress("mevcut ayar test ediliyor...")
        val current = runWith(base, curV)
        val grid = mutableListOf<BtResult>()
        var n = 0
        val totalRuns = VARIANTS.size * scores.size * exitsGrid.size
        for (v in VARIANTS) for (s in scores) for ((sl, tp) in exitsGrid) {
            n++; if (n % 6 == 0) progress("ayarlar deneniyor $n/$totalRuns")
            grid += runWith(base.copy(minScore = s, slAtr = sl, tpAtr = tp, atrStops = true), v)
        }
        val ranked = grid.sortedWith(compareByDescending<BtResult> { it.trades >= 15 }.thenByDescending { it.totalPct })
        val best = ranked.firstOrNull()
        progress("komisyon etkisi hesaplanıyor...")
        val feeRows = fees.map { f ->
            FeeRow(f, runWith(base.copy(feePct = f), curV),
                best?.let { b -> runWith(base.copy(feePct = f, minScore = b.minScore, slAtr = b.slAtr, tpAtr = b.tpAtr, atrStops = true),
                    VARIANTS.first { it.name == b.variant }) })
        }
        progress("emir türü ve çıkış kuralı karşılaştırılıyor...")
        val bestCfg = best?.let { b -> base.copy(minScore = b.minScore, slAtr = b.slAtr, tpAtr = b.tpAtr, atrStops = true) } ?: base
        val bestV = best?.let { b -> VARIANTS.first { it.name == b.variant } } ?: curV
        val orders = listOf(
            "limit emir" to runWith(bestCfg.copy(limitOrders = true), bestV),
            "piyasa emri" to runWith(bestCfg.copy(limitOrders = false), bestV),
        )
        val exitsCmp = listOf(
            "erken çıkış kapalı" to runWith(bestCfg.copy(earlyExits = false), bestV),
            "erken çıkış açık" to runWith(bestCfg.copy(earlyExits = true), bestV),
        )
        val days = data.values.maxOfOrNull { if (it.size > 1) (it.last().ts - it.first().ts) / 86_400_000.0 else 0.0 } ?: 0.0
        return BtReport(current, ranked, feeRows, days, pre.size, orders, exitsCmp)
    }
}
