package com.memebot.gate.core

import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

// ---------------------------------------------------------------------------
//  Üç işçili bot:
//   1) TARAYICI  – borsaları tarar, mum + alış/satış akışı + piyasa durumu (her ~2 sn)
//   2) ANALİST   – puanlar, şüphelileri eler, geri çekilme bekler          (her ~2 sn)
//   3) İCRACI    – en iyi 5 coini limit emirle alır, ATR'li kurallarla satar (her ~1 sn)
// ---------------------------------------------------------------------------

enum class EvType { SCAN, PASS, FILTER, ENTER, EXIT, ERROR }

data class Event(val ts: Long, val type: EvType, val symbol: String, val text: String, val pnl: Double? = null)

data class WorkerInfo(
    val key: String, val name: String, val tag: String, val desc: String, val rule: String,
    val state: String, val action: String, val count: Long, val lastMs: Long, val ok: Boolean,
)

data class Snapshot(
    val symbol: String, val candles: List<Candle>, val flow: Flow, val refFlow: Flow?, val ts: Long,
)

data class Candidate(
    val symbol: String, val score: Double, val reasons: List<String>, val plus: List<String>, val price: Double,
    val passed: Boolean, val filter: String?, val ts: Long, val atr: Double = 0.0,
)

data class Pending(
    val symbol: String, val price: Double, val cost: Double, val amount: Double, val created: Long,
    val reason: String, val atr: Double, val orderId: String? = null,
)

data class Status(
    val running: Boolean, val live: Boolean, val open: List<Pair<Position, Double>>,
    val openPnl: Double, val realized: Double, val trades: Int, val winRate: Double,
    val top: List<Triple<String, Double, List<String>>>, val universe: Int,
    val recent: List<ClosedTrade> = emptyList(), val cfg: Config = Config(),
    val workers: List<WorkerInfo> = emptyList(), val events: List<Event> = emptyList(),
    val candidates: List<Candidate> = emptyList(), val hot: List<Pair<String, String>> = emptyList(),
    val scanned: Int = 0, val passed: Int = 0, val wins: Int = 0, val losses: Int = 0,
    val regimeOk: Boolean = true, val regime: String = "-", val pending: List<Pending> = emptyList(),
    val risk: RiskState = RiskState.empty(),
)

/** Bir işçinin canlı durumu (iş parçacıkları arasında güvenli). */
class WorkerState(val key: String, val name: String, val tag: String, val desc: String, val rule: String) {
    @Volatile var state = "bekliyor"
    @Volatile var action = "-"
    @Volatile var count = 0L
    @Volatile var lastMs = 0L
    @Volatile var ok = true
    fun did(a: String, now: Long) { action = a; count++; lastMs = now; ok = true; state = "çalışıyor" }
    fun fail(a: String, now: Long) { action = a; lastMs = now; ok = false; state = "hata" }
    fun info() = WorkerInfo(key, name, tag, desc, rule, state, action, count, lastMs, ok)
}

/** Zarar kes / kâr al / iz süren stop / devreye girme yüzdeleri (ATR'den veya sabit ayarlardan). */
fun stopsFor(cfg: Config, atr: Double): DoubleArray =
    if (cfg.atrStops && atr > 0) doubleArrayOf(
        (cfg.slAtr * atr).coerceIn(1.0, 10.0),
        (cfg.tpAtr * atr).coerceIn(1.5, 30.0),
        (cfg.trailAtr * atr).coerceIn(0.6, 8.0),
        (cfg.trailActAtr * atr).coerceIn(0.8, 15.0),
    ) else doubleArrayOf(cfg.stopLossPct, cfg.takeProfitPct, cfg.trailingStopPct, cfg.trailingActivatePct)

fun candlesPerHour(tf: String) = when (tf) { "1m" -> 60; "15m" -> 4; "1h" -> 1; else -> 12 }
fun minutesPerCandle(tf: String) = when (tf) { "1m" -> 1.0; "15m" -> 15.0; "1h" -> 60.0; else -> 5.0 }

val STABLES = setOf("USDC", "FDUSD", "DAI", "TUSD", "USDP", "BUSD", "USDD", "PYUSD", "EURT", "EURC", "GUSD", "USDE", "USD1",
    "RLUSD", "USDS", "USDJ", "USTC", "LUSD", "FRAX", "SUSD", "CUSD", "USDX", "USDB", "USDT0", "EUR", "GBP", "TRY")
private val LEVERAGED = Regex(".*\\d+[LS]$")

/** Coin, seçilen evrende mi? (memecoin listesi ya da stabil/kaldıraçlı hariç tüm coinler) */
fun inUniverse(base: String, cfg: Config): Boolean =
    if (cfg.allCoins) base !in STABLES && !LEVERAGED.matches(base)
    else base in cfg.memeSymbols || cfg.memeKeywords.any { base.contains(it) }

/** Analist ve geçmiş veri testinin ortak "sert eleme" kuralları (sadece mum verisiyle). */
fun hardFilter(m: Map<String, Double>, cfg: Config): String? = when {
    (m["mom5"] ?: 0.0) > 8 -> "son 5 mumda %${"%.1f".format(m["mom5"])} pump, kovalanmaz"
    (m["rsi"] ?: 50.0) > 82 -> "RSI ${(m["rsi"] ?: 0.0).toInt()}, aşırı alım"
    cfg.htfTrend && (m["htf"] ?: 1.0) < 0.5 -> "1 saatlik trend aşağı"
    cfg.requirePullback && (m["aboveEma21"] ?: 1.0) < 0.5 -> "fiyat EMA21 altında, trend yok"
    cfg.requirePullback && (m["pull"] ?: 1.0) < 0.4 -> "tepeye çok yakın, geri çekilme bekleniyor"
    cfg.requirePullback && (m["pull"] ?: 0.0) > 3.0 -> "tepeden ${"%.1f".format(m["pull"])} ATR düşmüş, sert düşüş"
    else -> null
}

class Bot(
    private val gate: GateClient,
    private val refs: List<RefExchange>,
    private val store: Store,
    val cfg: Config,
    private val log: (String) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val scanEveryMs: Long = 2000,
    private val analyzeEveryMs: Long = 2000,
    private val execEveryMs: Long = 1000,
    private val riskEngine: RiskEngine? = null,
    private val notify: (String) -> Unit = {},
) {
    @Volatile var risk: RiskState = RiskState.empty(); private set
    @Volatile private var lastBtcChange: Double? = null
    private var lastRiskAt = 0L
    private var lastSummaryAt = 0L
    @Volatile var universe: List<String> = emptyList(); private set
    @Volatile private var tickers: Map<String, Ticker> = emptyMap()
    @Volatile private var tickersAt = 0L
    @Volatile private var refTickers: Map<String, List<Ticker>> = emptyMap()
    @Volatile private var candidates: List<Candidate> = emptyList()
    @Volatile private var hot: List<Pair<String, String>> = emptyList()
    @Volatile var regimeOk = true; private set
    @Volatile var regime = "henüz ölçülmedi"; private set
    private val snapshots = ConcurrentHashMap<String, Snapshot>()
    private val pending = ConcurrentHashMap<String, Pending>()
    private val events = ArrayDeque<Event>()
    private val reported = ConcurrentHashMap<String, Long>()
    @Volatile var running = false; private set
    private val threads = mutableListOf<Thread>()

    val scanner = WorkerState("scan", "TARAYICI", "TARA", "Borsaları tarar, mum, alış/satış akışı ve piyasa durumunu çıkarır", "sadece veri toplar, işlem yapmaz")
    val analyst = WorkerState("analyst", "ANALİST", "ANALİZ", "Puanlar, şüphelileri eler, geri çekilme bekler", "elemeyi geçmeyen hiçbir coin alınmaz")
    val executor = WorkerState("exec", "İCRACI", "İCRA", "En iyi 5 coini alır, oynaklığa göre zarar kes / kâr al uygular", "her işlemin bir gerekçesi var")

    private val fee get() = cfg.feePct / 100

    fun init() {
        gate.loadPairs()
        universe = gate.pairs.keys.filter { inUniverse(it, cfg) }.sorted()
        lastSummaryAt = now()
        log("Gate.io'da ${universe.size} ${if (cfg.allCoins) "coin" else "memecoin"} · ${cfg.timeframe} mum · ${if (cfg.live) "GERÇEK" else "SANAL"} · bütçe ${cfg.budget} USDT")
    }

    fun start() {
        running = true
        threads.clear()
        threads += loop(scanner, scanEveryMs) { scanStep() }
        threads += loop(analyst, analyzeEveryMs) { analyzeStep() }
        threads += loop(executor, execEveryMs) { execStep() }
    }

    fun stop(closeAll: Boolean) {
        running = false
        threads.forEach { it.interrupt() }
        threads.forEach { try { it.join(15_000) } catch (_: InterruptedException) {} }
        cancelAllPending()
        if (closeAll) closeAll()
        listOf(scanner, analyst, executor).forEach { it.state = "durdu" }
    }

    private fun loop(w: WorkerState, everyMs: Long, step: () -> Unit) = Thread({
        while (running) {
            val t0 = now()
            try {
                step()
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                w.fail("${e.javaClass.simpleName}: ${e.message?.take(80)}", now())
                log("${w.name} hata: ${e.message?.take(100)}")
                if (cfg.notifyRisk && once("fail:${w.key}", 1_800_000)) notify("⚠️ ${w.name} hata verdi: ${e.message?.take(120)}")
                try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
            }
            val wait = everyMs - (now() - t0)
            if (wait > 0) try { Thread.sleep(wait) } catch (_: InterruptedException) { break }
        }
    }, "worker-${w.key}").apply { isDaemon = true; start() }

    private fun event(type: EvType, sym: String, text: String, pnl: Double? = null) = synchronized(events) {
        events.addFirst(Event(now(), type, sym, text, pnl))
        while (events.size > 200) events.removeLast()
    }

    private fun once(key: String, ms: Long = 300_000): Boolean {
        val t = now(); val last = reported[key] ?: 0L
        if (t - last < ms) return false
        reported[key] = t; return true
    }

    // =====================================================================
    //  1) TARAYICI
    // =====================================================================
    private var cursor = 0
    private var lastRefAt = 0L
    private var lastTickerSave = 0L
    private var lastRegimeAt = 0L

    private fun scanStep() {
        val all = gate.tickers().filterKeys { it in universe || it == "BTC" }
        tickers = all; tickersAt = now()
        if (now() - lastTickerSave > 30_000) { lastTickerSave = now(); store.saveTickers("gateio", all.values) }

        val watch = all.values.filter {
            it.symbol != "BTC" && it.quoteVolume >= cfg.minQuoteVolume && it.bid > 0 && it.ask > 0 &&
                (it.ask - it.bid) / it.ask * 100 <= cfg.maxSpreadPct
        }.sortedByDescending { it.quoteVolume }.take(cfg.deepScanCount).map { it.symbol }
        val wl = (watch + store.openPositions(cfg.live).map { it.symbol }).distinct()

        if (now() - lastRefAt > 20_000) {
            lastRefAt = now()
            val m = HashMap<String, MutableList<Ticker>>()
            for (ex in refs) {
                try {
                    val t = ex.tickers()
                    val mine = wl.mapNotNull { t[it] }
                    store.saveTickers(ex.name, mine)
                    mine.forEach { m.getOrPut(it.symbol) { mutableListOf() }.add(it) }
                } catch (e: Exception) { log("${ex.name}: ${e.message?.take(60)}") }
            }
            refTickers = m
        }

        if (now() - lastRegimeAt > 60_000) { lastRegimeAt = now(); measureRegime() }
        if (riskEngine != null && now() - lastRiskAt > 600_000) { lastRiskAt = now(); refreshRisk() }
        if (cfg.notifySummary && now() - lastSummaryAt > 6 * 3_600_000) { lastSummaryAt = now(); sendSummary() }

        if (wl.isEmpty()) { scanner.did("izlenecek likit coin yok (${all.size} coin tarandı)", now()); return }
        val batch = (0 until minOf(5, wl.size)).map { wl[(cursor + it) % wl.size] }
        cursor = (cursor + batch.size) % maxOf(wl.size, 1)
        for (sym in batch) {
            val candles = gate.candles(sym, cfg.timeframe, 300)
            val flow = gate.flow(sym).also { store.saveFlow("gateio", sym, it) }
            var rflow: Flow? = null
            if (refTickers[sym]?.isNotEmpty() == true) for (ex in refs) {
                try { ex.flow(sym)?.let { store.saveFlow(ex.name, sym, it); rflow = (rflow ?: Flow(0.0, 0.0)) + it } } catch (_: Exception) {}
            }
            snapshots[sym] = Snapshot(sym, candles, flow, rflow, now())
            val vol = candles.map { it.volume }
            if (vol.size > 25) {
                val ratio = vol.takeLast(3).average() / maxOf(vol.subList(vol.size - 23, vol.size - 3).average(), 1e-12)
                if (ratio > 3 && once("spike:$sym")) event(EvType.SCAN, sym, "hacim patlaması x${"%.1f".format(ratio)}")
            }
        }
        snapshots.keys.retainAll(wl.toSet())

        hot = snapshots.values.mapNotNull { s ->
            val f = s.refFlow?.let { s.flow + it } ?: s.flow
            if (f.total <= 0) return@mapNotNull null
            Triple(s.symbol, f.buy / f.total * 100, f.total)
        }.sortedByDescending { it.second * Math.log10(it.third + 10) }.take(4).map { (sym, share, _) -> sym to "alış %${share.toInt()}" }
        scanner.did("${batch.joinToString(", ")} güncellendi · ${wl.size} coin · piyasa ${if (regimeOk) "uygun" else "uygun değil"}", now())
    }

    /** Piyasa filtresi: BTC'nin son 1 saati ve memecoinlerdeki toplam alış/satış dengesi. */
    private fun measureRegime() {
        val parts = mutableListOf<String>()
        var ok = true
        try {
            val btc = gate.candles("BTC", cfg.timeframe, 60)
            if (btc.size > 22) {
                val n = minOf(candlesPerHour(cfg.timeframe), btc.size - 1)
                val ch = (btc.last().close / btc[btc.size - 1 - n].close - 1) * 100
                val e21 = Analysis.ema(btc.map { it.close }, 21).last()
                val below = btc.last().close < e21
                parts += "BTC 1s ${"%+.2f".format(ch)}%"
                lastBtcChange = ch
                if (ch < -1.0 || (below && ch < -0.4)) { ok = false; parts += "BTC düşüşte" }
            }
        } catch (e: Exception) { parts += "BTC verisi yok" }
        val flows = snapshots.values.map { s -> s.refFlow?.let { s.flow + it } ?: s.flow }
        val b = flows.sumOf { it.buy }; val s = flows.sumOf { it.sell }
        if (b + s > 0) {
            val share = b / (b + s) * 100
            parts += "meme alış %${share.toInt()}"
            if (share < 42) { ok = false; parts += "satıcılar baskın" }
        }
        val was = regimeOk
        regimeOk = !cfg.marketFilter || ok
        regime = (if (!cfg.marketFilter) "filtre kapalı · " else "") + parts.joinToString(" · ")
        if (was != regimeOk) {
            val msg = if (regimeOk) "piyasa uygun, alımlar açık · $regime" else "piyasa filtresi: yeni alım yok · $regime"
            event(if (regimeOk) EvType.PASS else EvType.FILTER, "PİYASA", msg)
            if (cfg.notifyRisk) notify((if (regimeOk) "✅ " else "⛔ ") + msg)
        }
    }

    /** Gündem riskini günceller (korku endeksi, makro takvim, haberler). */
    private fun refreshRisk() {
        val old = risk.level
        risk = riskEngine!!.refresh(universe.toSet(), lastBtcChange)
        log("Gündem riski: ${risk.level} (${risk.score}) · ${risk.reasons.firstOrNull() ?: ""}")
        if (risk.level != old) {
            event(if (risk.score >= 50) EvType.FILTER else EvType.SCAN, "RİSK", "risk ${risk.level} (${risk.score}) · ${risk.reasons.take(2).joinToString(" · ")}")
            if (cfg.notifyRisk && old != "ÖLÇÜLMEDİ" || cfg.notifyRisk && risk.score >= 50)
                notify("🧭 Gündem riski: ${risk.level} (${risk.score}/100)\n" + risk.reasons.joinToString("\n") { "• $it" } +
                    (if (cfg.riskFilter) "\nEtkisi: " + when {
                        risk.blockEntries -> "yeni alım yok"
                        risk.sizeMult < 1 -> "pozisyonlar %${(risk.sizeMult * 100).toInt()} büyüklükte" + (if (risk.scoreAdd > 0) ", min. puan +${risk.scoreAdd.toInt()}" else "")
                        else -> "normal"
                    } else ""))
        }
    }

    private fun sendSummary() {
        val st = status()
        val day = store.closedTrades(cfg.live, dayStart())
        notify("📊 Özet (${if (cfg.live) "GERÇEK" else "SANAL"})\n" +
            "Bakiye: ${"%.2f".format(cfg.budget + st.realized + st.openPnl)} USDT\n" +
            "Bugün: ${day.size} işlem, ${"%+.2f".format(day.sumOf { it.pnl })} USDT\n" +
            "Toplam: ${st.trades} işlem, başarı %${st.winRate.toInt()}, ${"%+.2f".format(st.realized)} USDT\n" +
            "Açık: ${st.open.size} · Piyasa: ${if (regimeOk) "uygun" else "uygun değil"} · Risk: ${risk.level}")
    }

    // =====================================================================
    //  2) ANALİST
    // =====================================================================
    private val lastSignalSave = ConcurrentHashMap<String, Long>()

    private fun analyzeStep() {
        val tk = tickers
        val refsNow = refTickers
        val out = mutableListOf<Candidate>()
        for (s in snapshots.values) {
            if (now() - s.ts > 120_000) continue
            val t = tk[s.symbol] ?: continue
            val flow = s.refFlow?.let { s.flow + it } ?: s.flow
            val sc = Analysis.score(s.candles, t, refsNow[s.symbol].orEmpty(), flow, cfg)
            val m = sc.m
            val news = if (cfg.riskFilter) risk.blocked[s.symbol] else null
            val filter = hardFilter(m, cfg) ?: news?.let { "olumsuz haber: ${it.take(70)}" } ?: when {
                (m["spread"] ?: 0.0) > cfg.maxSpreadPct -> "spread geniş %${"%.2f".format(m["spread"])}"
                (m["prem"] ?: 0.0) > 1.5 -> "Gate diğer borsalardan %${"%.1f".format(m["prem"])} pahalı"
                (m["imb"] ?: 0.0) < -0.5 -> "satıcılar baskın"
                t.quoteVolume < cfg.minQuoteVolume -> "hacim düşük"
                else -> null
            }
            val passed = filter == null && sc.value >= cfg.minScore
            out += Candidate(s.symbol, sc.value, sc.reasons, sc.plus, t.last, passed, filter, now(), m["atr"] ?: 0.0)

            if (passed && once("pass:${s.symbol}")) event(EvType.PASS, s.symbol, "puan ${sc.value.toInt()} · ${sc.plus.take(2).joinToString(" · ")}")
            if (filter != null && sc.value >= cfg.minScore - 5 && once("filter:${s.symbol}")) event(EvType.FILTER, s.symbol, filter)
            if (now() - (lastSignalSave[s.symbol] ?: 0L) > 30_000) {
                lastSignalSave[s.symbol] = now()
                store.saveSignal(s.symbol, sc.value, t.last, (if (filter != null) listOf("ELENDİ: $filter") else emptyList()) + sc.reasons)
            }
        }
        candidates = out.sortedByDescending { it.score }
        val p = candidates.count { it.passed }
        analyst.did("${out.size} coin puanlandı · $p geçti · ${out.count { it.filter != null }} elendi" +
            (candidates.firstOrNull()?.let { " · en iyi ${it.symbol} ${it.score.toInt()}" } ?: ""), now())
    }

    // =====================================================================
    //  3) İCRACI
    // =====================================================================
    private val lastExitCheck = ConcurrentHashMap<String, Long>()

    private fun execStep() {
        var tk = tickers
        val pos = store.openPositions(cfg.live)
        if ((pos.isNotEmpty() || pending.isNotEmpty()) && now() - tickersAt > 3000) {
            tk = gate.tickers(); tickers = tk.filterKeys { it in universe || it == "BTC" }; tickersAt = now()
        }
        var action = "${pos.size}/${cfg.maxPositions} pozisyon" + (if (pending.isNotEmpty()) " · ${pending.size} bekleyen emir" else "")

        for (p in pos) {
            val t = tk[p.symbol] ?: continue
            var why = checkExit(p, t)
            val heldMin = (now() - p.entryTs) / 60000.0
            if (why == null && cfg.earlyExits && heldMin >= cfg.minHoldMinutes && now() - (lastExitCheck[p.symbol] ?: 0L) > 30_000) {
                lastExitCheck[p.symbol] = now()
                val c = snapshots[p.symbol]?.takeIf { now() - it.ts < 90_000 }?.candles ?: gate.candles(p.symbol, cfg.timeframe, 60)
                why = Analysis.exitSignal(c)
            }
            if (why != null) { sell(p, t, why); action = "${p.symbol} satıldı: $why" }
        }

        for (pd in pending.values.toList()) {
            try { checkPending(pd, tk[pd.symbol])?.let { action = it } } catch (e: Exception) { log("emir kontrol ${pd.symbol}: ${e.message?.take(80)}") }
        }

        if (!regimeOk) {
            if (once("regime-block", 600_000)) log("Piyasa filtresi: yeni alım yok ($regime)")
            executor.did("$action · piyasa uygun değil, alım yok", now()); return
        }
        if (cfg.riskFilter && risk.blockEntries) {
            if (once("risk-block", 600_000)) log("Gündem riski ${risk.level}: yeni alım yok")
            executor.did("$action · gündem riski ${risk.level}, alım yok", now()); return
        }
        val extra = if (cfg.riskFilter) risk.scoreAdd else 0.0
        val picks = candidates.filter { it.passed && it.score >= cfg.minScore + extra && now() - it.ts < 30_000 }.take(cfg.maxPositions)
        for (c in picks) {
            val held = store.openPositions(cfg.live)
            if (held.size + pending.size >= cfg.maxPositions) break
            if (held.any { it.symbol == c.symbol } || pending.containsKey(c.symbol)) continue
            val t = tk[c.symbol] ?: continue
            val reason = "puan ${c.score.toInt()} · ${c.plus.take(2).joinToString(" · ")}"
            if (enter(c.symbol, t, reason, c.atr)) action = "${c.symbol} ${if (cfg.limitOrders) "limit emir verildi" else "alındı"}"
        }
        executor.did(action, now())
    }

    private fun dayStart(): Long = Calendar.getInstance().apply {
        timeInMillis = now(); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun dailyLossHit() = store.closedTrades(cfg.live, dayStart()).sumOf { it.pnl } <= -cfg.budget * cfg.dailyMaxLossPct / 100

    private fun freeUsdt(): Double =
        if (!cfg.live) cfg.budget + store.closedTrades(false, 0).sumOf { it.pnl } -
            store.openPositions(false).sumOf { it.cost } - pending.values.sumOf { it.cost }
        else gate.balance("USDT")

    fun checkExit(p: Position, t: Ticker): String? {
        val price = if (t.bid > 0) t.bid else t.last
        val change = (price / p.entryPrice - 1) * 100
        if (price > p.peak) { p.peak = price; store.updatePeak(p.id, price) }
        val fromPeak = (price / p.peak - 1) * 100
        val heldMin = (now() - p.entryTs) / 60000.0
        val sl = if (p.slPct > 0) p.slPct else cfg.stopLossPct
        val tp = if (p.tpPct > 0) p.tpPct else cfg.takeProfitPct
        val tr = if (p.trailPct > 0) p.trailPct else cfg.trailingStopPct
        val ta = if (p.trailActPct > 0) p.trailActPct else cfg.trailingActivatePct
        return when {
            change <= -sl -> "zarar kes ${"%.2f".format(change)}%"
            change >= tp -> "kâr al ${"%.2f".format(change)}%"
            (p.peak / p.entryPrice - 1) * 100 >= ta && fromPeak <= -tr -> "iz süren stop (zirveden ${"%.2f".format(fromPeak)}%)"
            heldMin >= cfg.maxHoldMinutes -> "süre doldu (${heldMin.toInt()} dk)"
            else -> null
        }
    }

    /** Giriş: limit emir açıksa bekleyen emir oluşturur, değilse piyasa emriyle alır. */
    fun enter(sym: String, t: Ticker, reason: String, atr: Double): Boolean {
        if (now() - store.lastExitTs(cfg.live, sym) < cfg.cooldownMinutes * 60000) return false
        if (dailyLossHit()) {
            if (once("dailyloss", 3_600_000)) { log("Günlük zarar limiti doldu, yeni alım yok"); event(EvType.ERROR, "-", "günlük zarar limiti doldu") }
            return false
        }
        val mult = if (cfg.riskFilter) risk.sizeMult else 1.0
        val cost = minOf(cfg.budget / cfg.maxPositions * mult, freeUsdt() * 0.98)
        val minCost = maxOf(gate.pairs[sym]?.minQuote ?: 1.0, 1.0)
        if (cost < minCost) return false

        if (!cfg.limitOrders) return buyMarket(sym, t, reason, atr, cost)

        val price = if (t.bid > 0) t.bid else t.last
        val amount = cost / price
        val id = if (cfg.live) gate.limitOrder(sym, "buy", price, amount) else null
        pending[sym] = Pending(sym, price, cost, amount, now(), reason, atr, id)
        log("⏳ LİMİT ALIŞ $sym @ ${fmt(price)} · ${"%.2f".format(cost)} USDT · ${cfg.limitWaitSec} sn beklenecek")
        return true
    }

    /** Bekleyen emrin dolup dolmadığını kontrol eder. */
    private fun checkPending(pd: Pending, t: Ticker?): String? {
        val timeout = now() - pd.created > cfg.limitWaitSec * 1000L
        if (!cfg.live) {
            // Sanal mod: fiyat emrin seviyesinin altına inerse (biri bize sattıysa) dolmuş sayılır
            val touched = t != null && (t.last < pd.price || (t.ask > 0 && t.ask <= pd.price))
            if (touched) {
                pending.remove(pd.symbol)
                openPosition(pd.symbol, pd.price, pd.cost * (1 - fee) / pd.price, pd.cost, pd.reason + " · limit doldu", pd.atr)
                return "${pd.symbol} limit emir doldu"
            }
            if (timeout) { pending.remove(pd.symbol); log("⌛ ${pd.symbol} limit emir ${cfg.limitWaitSec} sn'de dolmadı, iptal"); return "${pd.symbol} emri iptal (dolmadı)" }
            return null
        }
        val id = pd.orderId ?: run { pending.remove(pd.symbol); return null }
        val o = gate.getOrder(pd.symbol, id)
        if (o.status == "closed" || (o.status == "cancelled" && o.filledBase > 0)) {
            pending.remove(pd.symbol)
            if (o.filledBase > 0) openPosition(pd.symbol, o.avgPrice, o.filledBase, o.filledQuote, pd.reason + " · limit doldu", pd.atr)
            return "${pd.symbol} limit emir doldu"
        }
        if (o.status == "cancelled") { pending.remove(pd.symbol); log("${pd.symbol} limit emir borsa tarafından iptal edildi (post-only)"); return null }
        if (timeout) {
            val c = gate.cancelOrder(pd.symbol, id)
            pending.remove(pd.symbol)
            val filled = c?.filledBase ?: o.filledBase
            if (filled > 0) {
                openPosition(pd.symbol, c?.avgPrice ?: o.avgPrice, filled, c?.filledQuote ?: o.filledQuote, pd.reason + " · kısmi doldu", pd.atr)
                return "${pd.symbol} kısmi doldu"
            }
            log("⌛ ${pd.symbol} limit emir dolmadı, iptal edildi")
            return "${pd.symbol} emri iptal"
        }
        return null
    }

    private fun cancelAllPending() {
        for (pd in pending.values.toList()) {
            if (cfg.live && pd.orderId != null) try {
                val c = gate.cancelOrder(pd.symbol, pd.orderId)
                if (c != null && c.filledBase > 0) openPosition(pd.symbol, c.avgPrice, c.filledBase, c.filledQuote, pd.reason + " · kısmi doldu", pd.atr)
            } catch (_: Exception) {}
        }
        pending.clear()
    }

    private fun buyMarket(sym: String, t: Ticker, reason: String, atr: Double, budget: Double): Boolean {
        val price: Double; val amount: Double; var cost = budget
        if (!cfg.live) {
            price = if (t.ask > 0) t.ask else t.last
            amount = cost * (1 - fee) / price
        } else {
            val r = gate.marketBuy(sym, cost)
            if (r.filledBase <= 0) { log("$sym alış dolmadı"); return false }
            price = if (r.avgPrice > 0) r.avgPrice else t.last
            val bal = try { gate.balance(sym) } catch (_: Exception) { 0.0 }
            amount = if (bal > 0) minOf(r.filledBase, bal) else r.filledBase
            cost = r.filledQuote
        }
        openPosition(sym, price, amount, cost, reason, atr)
        return true
    }

    private fun openPosition(sym: String, price: Double, amount: Double, cost: Double, reason: String, atr: Double) {
        val st = stopsFor(cfg, atr)
        store.insertPosition(cfg.live, Position(0, sym, now(), price, amount, cost, price, st[0], st[1], st[2], st[3]))
        log("🟢 ALIŞ $sym @ ${fmt(price)}  ${"%.2f".format(cost)} USDT · zarar kes -%${"%.1f".format(st[0])} / kâr al +%${"%.1f".format(st[1])} · $reason")
        event(EvType.ENTER, sym, "$reason · ZK -%${"%.1f".format(st[0])} KA +%${"%.1f".format(st[1])}")
        if (cfg.notifyTrades) notify("🟢 ALIŞ $sym (${if (cfg.live) "gerçek" else "sanal"})\nFiyat: ${fmt(price)} · ${"%.2f".format(cost)} USDT\n" +
            "Zarar kes: -%${"%.1f".format(st[0])} · Kâr al: +%${"%.1f".format(st[1])}\nGerekçe: $reason")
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
        event(EvType.EXIT, p.symbol, reason, pnl)
        if (cfg.notifyTrades) notify("${if (pnl >= 0) "✅" else "🔴"} SATIŞ ${p.symbol} (${if (cfg.live) "gerçek" else "sanal"})\n" +
            "${fmt(p.entryPrice)} → ${fmt(price)} · ${"%+.2f".format(pnl)} USDT (${"%+.1f".format(pct)}%)\nGerekçe: $reason")
    }

    fun closeAll(reason: String = "bot durduruldu") {
        val ps = store.openPositions(cfg.live)
        if (ps.isEmpty()) return
        val t = try { gate.tickers() } catch (e: Exception) { log("kapatma için fiyat alınamadı: ${e.message}"); return }
        for (p in ps) {
            val tk = t[p.symbol] ?: continue
            try { sell(p, tk, reason) } catch (e: Exception) { log("kapatma hatası ${p.symbol}: ${e.message?.take(100)}") }
        }
    }

    fun status(): Status {
        val tk = tickers
        val ps = store.openPositions(cfg.live).map { it to (tk[it.symbol]?.last ?: it.entryPrice) }
        val closed = store.closedTrades(cfg.live, 0)
        val cands = candidates
        val wins = closed.count { it.pnl > 0 }
        return Status(
            running, cfg.live, ps, ps.sumOf { (p, px) -> p.amount * px - p.cost },
            closed.sumOf { it.pnl }, closed.size,
            if (closed.isEmpty()) 0.0 else wins * 100.0 / closed.size,
            cands.take(15).map { Triple(it.symbol, it.score, it.reasons) }, universe.size,
            closed.sortedByDescending { it.exitTs }.take(200), cfg,
            listOf(scanner.info(), analyst.info(), executor.info()),
            synchronized(events) { events.toList().take(60) },
            cands.take(20), hot, snapshots.size, cands.count { it.passed }, wins, closed.size - wins,
            regimeOk, regime, pending.values.toList(), risk,
        )
    }

    private fun fmt(x: Double) = if (x >= 1) "%.4f".format(x) else "%.8g".format(x)
}
