package com.memebot.gate.core

// ---------------------------------------------------------------------------
//  Uzun vadeli stratejilerin geçmiş veri testleri
// ---------------------------------------------------------------------------

data class TrendRun(
    val breakout: Int, val atrMult: Double, val trades: Int, val wins: Int, val totalPct: Double,
    val maxDd: Double, val avgWin: Double, val avgLoss: Double, val days: Double,
) { val winRate get() = if (trades == 0) 0.0 else wins * 100.0 / trades }

data class TrendReport(
    val inSample: TrendRun, val outSample: TrendRun, val defaultOut: TrendRun,
    val btcHoldOut: Double, val grid: List<TrendRun>, val coins: Int, val splitTs: Long, val endTs: Long,
)

object TrendTest {
    private class Tr(val ts: Long, val pct: Double)

    /** Bir coin için [from, to) aralığında girişleri test eder (göstergeler tüm geçmişten). */
    private fun sim(c: List<Candle>, ind: TrendRules.Ind, btcOk: (Long) -> Boolean, atrMult: Double,
                    from: Int, to: Int, fee: Double): List<Tr> {
        val slip = 0.0007
        val out = mutableListOf<Tr>()
        var i = maxOf(from, 200)
        while (i < to - 1) {
            if (!ind.signal(i) || !btcOk(c[i].ts)) { i++; continue }
            val entry = c[i + 1].open * (1 + slip)
            var stop = entry - atrMult * ind.atr[i]
            var hi = entry
            var j = i + 1
            var exit = c[to - 1].close
            while (j < to) {
                val k = c[j]
                if (k.low <= stop) { exit = minOf(stop, k.open) * (1 - slip); break }
                hi = maxOf(hi, k.close)
                stop = maxOf(stop, hi - atrMult * ind.atr[j])
                j++
            }
            out += Tr(c[minOf(j, to - 1)].ts, (exit * (1 - fee) / (entry * (1 + fee)) - 1) * 100)
            i = j + 1
        }
        return out
    }

    private fun summarize(b: Int, a: Double, trs: List<Tr>, slots: Int, days: Double): TrendRun {
        val sorted = trs.sortedBy { it.ts }
        var eq = 0.0; var peak = 0.0; var dd = 0.0
        for (t in sorted) { eq += t.pct / slots; peak = maxOf(peak, eq); dd = minOf(dd, eq - peak) }
        val w = trs.filter { it.pct > 0 }; val l = trs.filter { it.pct <= 0 }
        return TrendRun(b, a, trs.size, w.size, trs.sumOf { it.pct } / slots, dd,
            if (w.isEmpty()) 0.0 else w.map { it.pct }.average(), if (l.isEmpty()) 0.0 else l.map { it.pct }.average(), days)
    }

    fun run(
        data: Map<String, List<Candle>>, btc: List<Candle>, cfg: TrendCfg, feePct: Double,
        breakouts: List<Int> = listOf(20, 55), atrs: List<Double> = listOf(2.5, 3.0, 3.5),
        progress: (String) -> Unit = {},
    ): TrendReport {
        val fee = feePct / 100
        val btcE = Analysis.ema(btc.map { it.close }, 200)
        val btcMap = HashMap<Long, Boolean>()
        btc.forEachIndexed { i, k -> btcMap[k.ts] = i < 200 || k.close > btcE[i] }
        val btcOk: (Long) -> Boolean = { ts -> !cfg.btcFilter || btcMap[ts] != false }
        val allTs = data.values.flatMap { it.map { k -> k.ts } }
        val start = allTs.minOrNull() ?: 0L; val end = allTs.maxOrNull() ?: 0L
        val split = start + (end - start) * 2 / 3
        fun days(a: Long, b: Long) = (b - a) / 86_400_000.0

        fun runOn(b: Int, a: Double, oos: Boolean): TrendRun {
            val trs = mutableListOf<Tr>()
            for ((_, c) in data) {
                if (c.size < 260) continue
                val ind = TrendRules.Ind(c, b)
                val si = c.indexOfFirst { it.ts >= split }.let { if (it < 0) c.size else it }
                trs += if (oos) sim(c, ind, btcOk, a, si, c.size, fee) else sim(c, ind, btcOk, a, 0, si, fee)
            }
            return summarize(b, a, trs, cfg.maxPositions, if (oos) days(split, end) else days(start, split))
        }

        val grid = mutableListOf<TrendRun>()
        var n = 0
        for (b in breakouts) for (a in atrs) {
            n++; progress("trend ayarı deneniyor $n/${breakouts.size * atrs.size} (ilk dönem)")
            grid += runOn(b, a, false)
        }
        val best = grid.filter { it.trades >= 5 }.maxByOrNull { it.totalPct } ?: grid.maxByOrNull { it.totalPct }!!
        progress("seçilen ayar son dönemde deneniyor...")
        val oos = runOn(best.breakout, best.atrMult, true)
        val defOos = runOn(cfg.breakout, cfg.atrMult, true)
        val bs = btc.firstOrNull { it.ts >= split }?.close; val be = btc.lastOrNull()?.close
        val hold = if (bs != null && be != null) (be / bs - 1) * 100 else 0.0
        return TrendReport(best, oos, defOos, hold, grid.sortedByDescending { it.totalPct }, data.size, split, end)
    }
}

// ---------------------------------------------------------------------------

data class FundingReport(
    val days: Double, val totalPct: Double, val apr: Double, val switches: Int, val costPct: Double,
    val topCoins: List<Pair<String, Int>>, val negDays: Int, val btcOnlyPct: Double, val coins: Int,
)

object FundingTest {
    /**
     * hist: coin -> [(zaman ms, oran)]. Günlük simülasyon: her gün son 7 günün ortalamasına göre
     * en iyi [maxPairs] coin tutulur, o günün gerçek funding'i kazanılır, değişimlerde komisyon ödenir.
     * Spot ile vadeli arasındaki fiyat farkı (baz) değişimi dahil değildir.
     */
    fun run(hist: Map<String, List<Pair<Long, Double>>>, cfg: FundingCfg, spotFeePct: Double, futFeePct: Double = 0.05): FundingReport {
        val day = 86_400_000L
        val daily = hist.mapValues { (_, h) -> h.groupBy { it.first / day }.mapValues { e -> e.value.sumOf { it.second } } }
        val days = daily.values.flatMap { it.keys }.toSortedSet().toList()
        if (days.size < 10) return FundingReport(0.0, 0.0, 0.0, 0, 0.0, emptyList(), 0, 0.0, hist.size)
        val legCost = (spotFeePct + futFeePct + 0.1) / 100        // bir bacak açma/kapama maliyeti (komisyon + kayma)
        val share = 1.0 / cfg.maxPairs / 2                         // her coine bütçenin yarı payı (diğer yarı teminat)
        var held = setOf<String>()
        var ret = 0.0; var cost = 0.0; var switches = 0; var negDays = 0
        val counts = HashMap<String, Int>()
        var btcRet = 0.0
        for ((idx, d) in days.withIndex()) {
            if (idx < 7) continue
            fun avgApr(s: String): Double {
                val m = daily[s] ?: return -1.0
                val win = (d - 7 until d).mapNotNull { m[it] }
                return if (win.size < 5) -1.0 else win.average() * 365 * 100
            }
            val ranked = daily.keys.map { it to avgApr(it) }.sortedByDescending { it.second }
            val keep = held.filter { avgApr(it) >= cfg.exitApr }.toMutableSet()
            for ((s, a) in ranked) { if (keep.size >= cfg.maxPairs) break; if (a >= cfg.minApr) keep += s }
            val opened = keep - held; val closed = held - keep
            switches += opened.size + closed.size
            cost += (opened.size + closed.size) * 2 * legCost * share
            held = keep
            var dayRet = 0.0
            for (s in held) { val r = daily[s]?.get(d) ?: 0.0; dayRet += r * share; counts[s] = (counts[s] ?: 0) + 1 }
            if (dayRet < 0) negDays++
            ret += dayRet
            daily["BTC"]?.get(d)?.let { btcRet += it * 0.5 }
        }
        cost += held.size * 2 * legCost * share
        val total = (ret - cost) * 100
        val span = (days.size - 7).toDouble()
        return FundingReport(span, total, total / span * 365, switches, cost * 100,
            counts.entries.sortedByDescending { it.value }.take(6).map { it.key to it.value }, negDays,
            (btcRet - 2 * 2 * legCost * 0.5) * 100, hist.size)
    }
}

// ---------------------------------------------------------------------------

data class DcaReport(
    val days: Double, val invested: Double, val value: Double, val pnlPct: Double, val buys: Int,
    val lumpValue: Double, val lumpPct: Double, val worstPct: Double, val perCoin: List<Triple<String, Double, Double>>,
)

object DcaTest {
    /** daily: coin -> günlük mumlar. Her [interval] günde bir alım; maxTotal'a ulaşınca durur. */
    fun run(daily: Map<String, List<Candle>>, cfg: DcaCfg, feePct: Double): DcaReport {
        val fee = feePct / 100
        val step = (dcaIntervalMs(cfg.interval) / 86_400_000L).toInt()
        val wsum = cfg.weights.filterKeys { daily.containsKey(it) }.values.sum()
        val maps = daily.mapValues { (_, c) -> c.associateBy { it.ts / 86_400_000L } }
        val allDays = daily.values.flatMap { c -> c.map { it.ts / 86_400_000L } }.toSortedSet().toList()
        if (allDays.size < 40 || wsum <= 0) return DcaReport(0.0, 0.0, 0.0, 0.0, 0, 0.0, 0.0, 0.0, emptyList())
        val qty = HashMap<String, Double>(); val spent = HashMap<String, Double>()
        var invested = 0.0; var buys = 0; var worst = 0.0
        var i = 30
        while (i < allDays.size) {
            val d = allDays[i]
            if (invested + cfg.amount <= cfg.maxTotal + 0.01) {
                for ((s, w) in cfg.weights) {
                    val k = maps[s]?.get(d) ?: continue
                    var mult = 1.0
                    if (cfg.dipBonus) {
                        val past = (d - 30 until d).mapNotNull { maps[s]?.get(it)?.close }
                        if (past.size > 20 && k.close < past.average() * 0.9) mult = 1.5
                    }
                    val usdt = cfg.amount * w / wsum * mult
                    qty[s] = (qty[s] ?: 0.0) + usdt * (1 - fee) / (k.close * 1.001)
                    spent[s] = (spent[s] ?: 0.0) + usdt
                    invested += usdt
                }
                buys++
            }
            // en kötü an: değer / yatırılan
            val v = qty.entries.sumOf { (s, q) -> q * (maps[s]?.get(d)?.close ?: 0.0) }
            if (invested > 0) worst = minOf(worst, (v / invested - 1) * 100)
            i += step
        }
        val lastDay = allDays.last()
        fun lastPx(s: String) = daily[s]?.lastOrNull()?.close ?: 0.0
        val value = qty.entries.sumOf { (s, q) -> q * lastPx(s) }
        // aynı toplamı başta tek seferde yatırsaydı
        val firstDay = allDays[30]
        val lump = cfg.weights.entries.sumOf { (s, w) ->
            val p0 = maps[s]?.get(firstDay)?.close ?: return@sumOf 0.0
            invested * w / wsum * (1 - fee) / (p0 * 1.001) * lastPx(s)
        }
        val per = qty.keys.map { s -> Triple(s, spent[s] ?: 0.0, (qty[s] ?: 0.0) * lastPx(s)) }
        return DcaReport((lastDay - firstDay).toDouble(), invested, value, if (invested > 0) (value / invested - 1) * 100 else 0.0,
            buys, lump, if (invested > 0) (lump / invested - 1) * 100 else 0.0, worst, per)
    }
}
