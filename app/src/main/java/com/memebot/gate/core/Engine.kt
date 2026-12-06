package com.memebot.gate.core

import java.util.Calendar

data class Status(
    val running: Boolean, val live: Boolean, val open: List<Pair<Position, Double>>, // pozisyon, anlık fiyat
    val openPnl: Double, val realized: Double, val trades: Int, val winRate: Double,
    val top: List<Triple<String, Double, List<String>>>, val universe: Int,
    val recent: List<ClosedTrade> = emptyList(), val cfg: Config = Config(),
)

/** Botun beyni: veri toplar, puanlar, alır, satar. Android'den bağımsız. */
class Engine(
    private val gate: GateClient,
    private val refs: List<RefExchange>,
    private val store: Store,
    val cfg: Config,
    private val log: (String) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    var universe: List<String> = emptyList(); private set
    private var lastScan = 0L
    private var lastPrune = 0L
    private var tickers: Map<String, Ticker> = emptyMap()
    private var top: List<Triple<String, Double, List<String>>> = emptyList()
    private val fee get() = cfg.feePct / 100

    fun init() {
        gate.loadPairs()
        universe = gate.pairs.keys.filter { b -> b in cfg.memeSymbols || cfg.memeKeywords.any { b.contains(it) } }.sorted()
        log("Gate.io'da ${universe.size} memecoin bulundu. Mod: ${if (cfg.live) "GERÇEK" else "SANAL"}, bütçe ${cfg.budget} USDT")
    }

    fun positions() = store.openPositions(cfg.live)

    // ---------------- ana döngü adımı (her loopSeconds) ----------------
    fun tick() {
        tickers = gate.tickers().filterKeys { it in universe }
        store.saveTickers("gateio", tickers.values)
        for (p in positions()) {
            val t = tickers[p.symbol] ?: continue
            checkExit(p, t)?.let { sell(p, t, it) }
        }
        if (now() - lastScan >= cfg.rescanSeconds * 1000L) {
            lastScan = now()
            scan()
        }
        if (now() - lastPrune > 3_600_000) { lastPrune = now(); store.prune(7) }
    }

    // ---------------- tam tarama (her rescanSeconds) ----------------
    private fun scan() {
        val cands = tickers.values.filter {
            it.quoteVolume >= cfg.minQuoteVolume && it.bid > 0 && it.ask > 0 &&
                (it.ask - it.bid) / it.ask * 100 <= cfg.maxSpreadPct
        }.sortedByDescending { it.quoteVolume }.take(cfg.deepScanCount).map { it.symbol }

        // Diğer borsalar
        val refTickers = HashMap<String, MutableList<Ticker>>()
        for (ex in refs) {
            try {
                val all = ex.tickers()
                val mine = cands.mapNotNull { all[it] }
                store.saveTickers(ex.name, mine)
                mine.forEach { refTickers.getOrPut(it.symbol) { mutableListOf() }.add(it) }
            } catch (e: Exception) { log("${ex.name} hata: ${e.message?.take(80)}") }
        }

        // Açık pozisyonlarda trend kontrolü
        for (p in positions()) {
            try {
                val why = Analysis.exitSignal(gate.candles(p.symbol, limit = 60))
                val t = tickers[p.symbol]
                if (why != null && t != null) sell(p, t, why)
            } catch (e: Exception) { log("çıkış analizi ${p.symbol}: ${e.message?.take(80)}") }
        }

        // Puanlama
        val scored = mutableListOf<Triple<String, Double, List<String>>>()
        for (sym in cands) {
            try {
                val candles = gate.candles(sym)
                var flow = gate.flow(sym).also { store.saveFlow("gateio", sym, it) }
                for (ex in refs) {
                    if (refTickers[sym]?.isNotEmpty() != true) break
                    try { ex.flow(sym)?.let { store.saveFlow(ex.name, sym, it); flow += it } } catch (_: Exception) {}
                }
                val sc = Analysis.score(candles, tickers[sym], refTickers[sym].orEmpty(), flow, cfg)
                store.saveSignal(sym, sc.value, tickers[sym]!!.last, sc.reasons)
                scored += Triple(sym, sc.value, sc.reasons)
            } catch (e: Exception) { log("analiz $sym: ${e.message?.take(80)}") }
        }
        top = scored.sortedByDescending { it.second }
        if (top.isNotEmpty()) log("En iyi: " + top.take(5).joinToString("  ") { "${it.first} ${it.second.toInt()}" })

        for ((sym, score, _) in top) {
            if (score < cfg.minScore || positions().size >= cfg.maxPositions) break
            try { buy(sym, tickers[sym]!!) } catch (e: Exception) { log("alış hatası $sym: ${e.message?.take(120)}") }
        }
    }

    // ---------------- risk ----------------
    private fun dayStart(): Long = Calendar.getInstance().apply {
        timeInMillis = now(); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun dailyLossHit() = store.closedTrades(cfg.live, dayStart()).sumOf { it.pnl } <= -cfg.budget * cfg.dailyMaxLossPct / 100

    private fun freeUsdt(): Double =
        if (!cfg.live) cfg.budget + store.closedTrades(false, 0).sumOf { it.pnl } - positions().sumOf { it.cost }
        else gate.balance("USDT")

    fun checkExit(p: Position, t: Ticker): String? {
        val price = if (t.bid > 0) t.bid else t.last
        val change = (price / p.entryPrice - 1) * 100
        if (price > p.peak) { p.peak = price; store.updatePeak(p.id, price) }
        val fromPeak = (price / p.peak - 1) * 100
        val heldMin = (now() - p.entryTs) / 60000.0
        return when {
            change <= -cfg.stopLossPct -> "zarar kes ${"%.2f".format(change)}%"
            change >= cfg.takeProfitPct -> "kâr al ${"%.2f".format(change)}%"
            (p.peak / p.entryPrice - 1) * 100 >= cfg.trailingActivatePct && fromPeak <= -cfg.trailingStopPct ->
                "iz süren stop (zirveden ${"%.2f".format(fromPeak)}%)"
            heldMin >= cfg.maxHoldMinutes -> "süre doldu"
            else -> null
        }
    }

    // ---------------- emirler ----------------
    fun buy(sym: String, t: Ticker) {
        val pos = positions()
        if (pos.size >= cfg.maxPositions || pos.any { it.symbol == sym }) return
        if (now() - store.lastExitTs(cfg.live, sym) < cfg.cooldownMinutes * 60000) return
        if (dailyLossHit()) { log("Günlük zarar limiti doldu, yeni alım yok"); return }
        var cost = minOf(cfg.budget / cfg.maxPositions, freeUsdt() * 0.98)
        val minCost = maxOf(gate.pairs[sym]?.minQuote ?: 1.0, 1.0)
        if (cost < minCost) return

        val price: Double; val amount: Double
        if (!cfg.live) {
            price = if (t.ask > 0) t.ask else t.last
            amount = cost * (1 - fee) / price
        } else {
            val r = gate.marketBuy(sym, cost)
            if (r.filledBase <= 0) { log("$sym alış dolmadı"); return }
            price = if (r.avgPrice > 0) r.avgPrice else t.last
            val bal = try { gate.balance(sym) } catch (_: Exception) { 0.0 }
            amount = if (bal > 0) minOf(r.filledBase, bal) else r.filledBase
            cost = r.filledQuote
        }
        store.insertPosition(cfg.live, Position(0, sym, now(), price, amount, cost, price))
        log("🟢 ALIŞ $sym @ ${fmt(price)}  ${"%.2f".format(cost)} USDT")
    }

    fun sell(p: Position, t: Ticker, reason: String) {
        val price: Double; val proceeds: Double
        if (!cfg.live) {
            price = if (t.bid > 0) t.bid else t.last
            proceeds = p.amount * price * (1 - fee)
        } else {
            val bal = gate.balance(p.symbol)
            val amt = gate.roundAmount(p.symbol, minOf(p.amount, bal))
            if (amt <= 0) {
                log("${p.symbol} satılacak bakiye yok, kayıt kapatıldı")
                store.closePosition(true, p.id, ClosedTrade(p.symbol, p.entryPrice, t.last, p.cost, 0.0, 0.0, "bakiye yok", now()))
                return
            }
            val r = gate.marketSell(p.symbol, amt)
            price = if (r.avgPrice > 0) r.avgPrice else t.last
            proceeds = r.filledQuote
        }
        val pnl = proceeds - p.cost
        val pct = pnl / p.cost * 100
        store.closePosition(cfg.live, p.id, ClosedTrade(p.symbol, p.entryPrice, price, p.cost, pnl, pct, reason, now()))
        log("${if (pnl >= 0) "✅" else "🔴"} SATIŞ ${p.symbol} @ ${fmt(price)}  ${"%+.2f".format(pnl)} USDT (${"%+.1f".format(pct)}%)  $reason")
    }

    fun closeAll(reason: String = "bot durduruldu") {
        val ps = positions()
        if (ps.isEmpty()) return
        val t = try { gate.tickers() } catch (e: Exception) { log("kapatma için fiyat alınamadı: ${e.message}"); return }
        for (p in ps) {
            val tk = t[p.symbol] ?: continue
            try { sell(p, tk, reason) } catch (e: Exception) { log("kapatma hatası ${p.symbol}: ${e.message?.take(100)}") }
        }
    }

    fun status(running: Boolean): Status {
        val ps = positions().map { it to (tickers[it.symbol]?.last ?: it.entryPrice) }
        val closed = store.closedTrades(cfg.live, 0)
        return Status(
            running, cfg.live, ps, ps.sumOf { (p, px) -> p.amount * px - p.cost },
            closed.sumOf { it.pnl }, closed.size,
            if (closed.isEmpty()) 0.0 else closed.count { it.pnl > 0 } * 100.0 / closed.size,
            top.take(15), universe.size, closed.sortedByDescending { it.exitTs }.take(60), cfg,
        )
    }

    private fun fmt(x: Double) = if (x >= 1) "%.4f".format(x) else "%.8g".format(x)
}
