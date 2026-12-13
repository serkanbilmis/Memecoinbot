package com.memebot.gate.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------
//  Uzun vadeli stratejiler: Trend takibi, Funding arbitrajı (sanal), DCA.
//  Her biri kendi bütçesiyle ve kendi pozisyon etiketiyle (strat) çalışır.
// ---------------------------------------------------------------------------

val DEFAULT_MAJORS = listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE", "ADA", "TRX", "AVAX", "LINK", "SUI", "TON")

data class StratPos(
    val id: Long, val symbol: String, val qty: Double, val entry: Double, val price: Double,
    val cost: Double, val value: Double, val pnl: Double, val pnlPct: Double, val info: String, val since: Long,
)

data class StratStatus(
    val key: String, val name: String, val live: Boolean, val budget: Double,
    val invested: Double, val value: Double, val realized: Double, val trades: Int, val wins: Int,
    val positions: List<StratPos>, val action: String, val next: String, val events: List<Event>,
    val table: List<List<String>> = emptyList(), val tableHead: List<String> = emptyList(), val ok: Boolean = true,
)

private val hhmm = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
fun fmtTime(ms: Long): String = hhmm.format(Date(ms))
fun fmtPx(x: Double) = if (x >= 1) "%.4f".format(x) else "%.8g".format(x)

abstract class Strategy(
    val key: String, val name: String,
    protected val gate: GateClient, protected val store: Store, protected val live: Boolean,
    protected val feePct: Double, protected val log: (String) -> Unit, protected val notify: (String) -> Unit,
    protected val now: () -> Long,
) {
    abstract val everyMs: Long
    @Volatile var action = "başlatılıyor"; protected set
    @Volatile var ok = true; protected set
    @Volatile var lastMs = 0L; protected set
    protected val events = ArrayDeque<Event>()
    protected val fee get() = feePct / 100

    abstract fun step()
    abstract fun status(): StratStatus

    fun runStep() {
        try { step(); ok = true } catch (e: InterruptedException) { throw e } catch (e: Exception) {
            ok = false; action = "hata: ${e.javaClass.simpleName} ${e.message?.take(80) ?: ""}"
            log("$name hata: ${e.message?.take(100)}")
        }
        lastMs = now()
    }

    protected fun event(type: EvType, sym: String, text: String, pnl: Double? = null) = synchronized(events) {
        events.addFirst(Event(now(), type, sym, text, pnl))
        while (events.size > 100) events.removeLast()
    }
    protected fun evList() = synchronized(events) { events.toList() }

    protected fun myPos() = store.openPositions(live).filter { it.strat == key }
    protected fun myClosed() = store.closedTrades(live, 0).filter { it.strat == key }

    /** Spot alım: sanal modda satış fiyatından (+komisyon), gerçek modda piyasa emriyle. (fiyat, miktar, maliyet) */
    protected fun spotBuy(sym: String, usdt: Double, t: Ticker): Triple<Double, Double, Double>? {
        val minCost = maxOf(gate.pairs[sym]?.minQuote ?: 1.0, 1.0)
        if (usdt < minCost) return null
        if (!live) {
            val px = if (t.ask > 0) t.ask else t.last
            return Triple(px, usdt * (1 - fee) / px, usdt)
        }
        val r = gate.marketBuy(sym, usdt)
        if (r.filledBase <= 0) return null
        val bal = try { gate.balance(sym) } catch (_: Exception) { 0.0 }
        val qty = if (bal > 0) minOf(r.filledBase, bal) else r.filledBase
        return Triple(if (r.avgPrice > 0) r.avgPrice else t.last, qty, r.filledQuote)
    }

    /** Spot satış: (fiyat, gelir) */
    protected fun spotSell(p: Position, t: Ticker): Pair<Double, Double>? {
        if (!live) {
            val px = if (t.bid > 0) t.bid else t.last
            return px to p.amount * px * (1 - fee)
        }
        val bal = gate.balance(p.symbol)
        val amt = gate.roundAmount(p.symbol, minOf(p.amount, bal))
        if (amt <= 0) return null
        val r = gate.marketSell(p.symbol, amt)
        return (if (r.avgPrice > 0) r.avgPrice else t.last) to r.filledQuote
    }

    protected fun close(p: Position, price: Double, proceeds: Double, reason: String) {
        val pnl = proceeds - p.cost
        val pct = pnl / p.cost * 100
        store.closePosition(live, p.id, ClosedTrade(p.symbol, p.entryPrice, price, p.cost, pnl, pct, reason, now(), key))
        log("${if (pnl >= 0) "✅" else "🔴"} [$name] SATIŞ ${p.symbol} ${"%+.2f".format(pnl)} USDT (${"%+.1f".format(pct)}%) · $reason")
        event(EvType.EXIT, p.symbol, reason, pnl)
        notify("${if (pnl >= 0) "✅" else "🔴"} $name · SATIŞ ${p.symbol} (${if (live) "gerçek" else "sanal"})\n" +
            "${fmtPx(p.entryPrice)} → ${fmtPx(price)} · ${"%+.2f".format(pnl)} USDT (${"%+.1f".format(pct)}%)\nGerekçe: $reason")
    }

    protected fun summary(budget: Double, positions: List<StratPos>, next: String,
                          table: List<List<String>> = emptyList(), head: List<String> = emptyList()): StratStatus {
        val closed = myClosed()
        return StratStatus(key, name, live, budget, positions.sumOf { it.cost }, positions.sumOf { it.value },
            closed.sumOf { it.pnl }, closed.size, closed.count { it.pnl > 0 }, positions, action, next, evList(), table, head, ok)
    }
}

// =============================================================================
//  TREND TAKİBİ
// =============================================================================

data class TrendCfg(
    val budget: Double = 1000.0, val tf: String = "4h", val coins: List<String> = DEFAULT_MAJORS,
    val breakout: Int = 20, val atrMult: Double = 3.0, val maxPositions: Int = 4, val btcFilter: Boolean = true,
)

object TrendRules {
    fun atrSeries(c: List<Candle>, n: Int = 14): DoubleArray {
        val out = DoubleArray(c.size)
        var a = 0.0
        for (i in c.indices) {
            val tr = if (i == 0) c[i].high - c[i].low else maxOf(c[i].high - c[i].low, Math.abs(c[i].high - c[i - 1].close), Math.abs(c[i].low - c[i - 1].close))
            a = if (i < n) (a * i + tr) / (i + 1) else (a * (n - 1) + tr) / n
            out[i] = a
        }
        return out
    }

    class Ind(c: List<Candle>, breakout: Int) {
        val close = c.map { it.close }
        val e50 = Analysis.ema(close, 50)
        val e200 = Analysis.ema(close, 200)
        val atr = atrSeries(c)
        /** önceki [breakout] mumun en yükseği (i hariç) */
        val prevHigh = DoubleArray(c.size) { i ->
            if (i < breakout) Double.MAX_VALUE else (i - breakout until i).maxOf { c[it].high }
        }
        fun signal(i: Int) = i >= 200 && close[i] > prevHigh[i] && close[i] > e50[i] && e50[i] > e200[i]
        fun uptrend(i: Int) = i >= 200 && e50[i] > e200[i]
    }

    fun btcOk(btc: List<Candle>): Boolean {
        if (btc.size < 210) return true
        val e = Analysis.ema(btc.map { it.close }, 200)
        return btc.last().close > e.last()
    }
}

fun tfMs(tf: String): Long = when (tf) { "1d" -> 86_400_000L; "4h" -> 14_400_000L; "1h" -> 3_600_000L; "15m" -> 900_000L; "5m" -> 300_000L; else -> 60_000L }

class TrendEngine(
    gate: GateClient, store: Store, live: Boolean, feePct: Double,
    log: (String) -> Unit, notify: (String) -> Unit, val cfg: TrendCfg, now: () -> Long = { System.currentTimeMillis() },
) : Strategy("trend", "Trend takibi", gate, store, live, feePct, log, notify, now) {
    override val everyMs = 60_000L
    private val candles = HashMap<String, List<Candle>>()
    private var lastFetch = 0L
    @Volatile private var tickers: Map<String, Ticker> = emptyMap()
    @Volatile private var table: List<List<String>> = emptyList()
    @Volatile private var btcUp = true

    private fun closedOnly(c: List<Candle>): List<Candle> =
        if (c.isNotEmpty() && c.last().ts + tfMs(cfg.tf) > now()) c.dropLast(1) else c

    private fun coins() = cfg.coins.filter { gate.pairs.containsKey(it) }

    override fun step() {
        tickers = gate.tickers()
        if (now() - lastFetch > 5 * 60_000) {
            lastFetch = now()
            for (s in (coins() + "BTC").distinct()) {
                try { candles[s] = closedOnly(gate.candles(s, cfg.tf, 300)) } catch (e: Exception) { log("trend mum $s: ${e.message?.take(60)}") }
            }
            btcUp = !cfg.btcFilter || TrendRules.btcOk(candles["BTC"].orEmpty())
            rebuildTable()
        }
        var act = "${myPos().size}/${cfg.maxPositions} pozisyon · BTC ${if (btcUp) "trendde" else "trend altında"}"

        // stop güncelle ve çıkış
        for (p in myPos()) {
            val c = candles[p.symbol] ?: continue
            val t = tickers[p.symbol] ?: continue
            if (c.size > 20) {
                val atr = TrendRules.atrSeries(c).last()
                val hiClose = maxOf(p.peak, c.filter { it.ts >= p.entryTs }.maxOfOrNull { it.close } ?: p.entryPrice)
                val newStop = maxOf(p.stopPx, hiClose - cfg.atrMult * atr)
                if (newStop > p.stopPx || hiClose > p.peak) { store.updateStop(p.id, newStop, hiClose); p.stopPx = newStop }
            }
            val px = if (t.bid > 0) t.bid else t.last
            if (p.stopPx > 0 && px <= p.stopPx) {
                val r = spotSell(p, t) ?: continue
                close(p, r.first, r.second, "iz süren stop (trend bitti) · stop ${fmtPx(p.stopPx)}")
                act = "${p.symbol} satıldı"
            }
        }

        // girişler (sadece yeni kapanan mumda)
        if (btcUp) for (s in coins()) {
            val pos = myPos()
            if (pos.size >= cfg.maxPositions) break
            if (pos.any { it.symbol == s }) continue
            val c = candles[s] ?: continue
            if (c.size < 210) continue
            val ind = TrendRules.Ind(c, cfg.breakout)
            val i = c.size - 1
            if (!ind.signal(i)) continue
            val barKey = "trend:bar:$s"
            if (store.getState(barKey) == c[i].ts.toString()) continue
            store.setState(barKey, c[i].ts.toString())
            val t = tickers[s] ?: continue
            val cash = cfg.budget + myClosed().sumOf { it.pnl } - pos.sumOf { it.cost }
            val usdt = minOf(cfg.budget / cfg.maxPositions, cash * 0.98)
            val b = spotBuy(s, usdt, t) ?: continue
            val stop = b.first - cfg.atrMult * ind.atr[i]
            store.insertPosition(live, Position(0, s, now(), b.first, b.second, b.third, b.first, strat = key, stopPx = stop))
            val why = "${cfg.breakout} mumluk zirve kırıldı · EMA50>EMA200"
            log("🟢 [Trend] ALIŞ $s @ ${fmtPx(b.first)} · ${"%.2f".format(b.third)} USDT · stop ${fmtPx(stop)}")
            event(EvType.ENTER, s, "$why · stop ${fmtPx(stop)}")
            notify("🟢 Trend · ALIŞ $s (${if (live) "gerçek" else "sanal"})\nFiyat: ${fmtPx(b.first)} · ${"%.2f".format(b.third)} USDT\n" +
                "İlk stop: ${fmtPx(stop)} (-%${"%.1f".format((1 - stop / b.first) * 100)})\nGerekçe: $why")
            act = "$s alındı"
        }
        action = act
    }

    private fun rebuildTable() {
        table = coins().mapNotNull { s ->
            val c = candles[s] ?: return@mapNotNull null
            if (c.size < 210) return@mapNotNull listOf(s, "veri az", "-", "-")
            val ind = TrendRules.Ind(c, cfg.breakout)
            val i = c.size - 1
            val dist = (ind.prevHigh[i] / c[i].close - 1) * 100
            listOf(s, if (ind.uptrend(i)) "↑ yükseliş" else "↓ düşüş",
                if (ind.signal(i)) "KIRILIM" else "%+.1f%%".format(dist), fmtPx(c[i].close))
        }
    }

    override fun status(): StratStatus {
        val tk = tickers
        val ps = myPos().map { p ->
            val px = tk[p.symbol]?.last ?: p.entryPrice
            val v = p.amount * px
            StratPos(p.id, p.symbol, p.amount, p.entryPrice, px, p.cost, v, v - p.cost, (v / p.cost - 1) * 100,
                "stop ${fmtPx(p.stopPx)} (${"%+.1f".format((p.stopPx / px - 1) * 100)}%)", p.entryTs)
        }
        val nextBar = (candles["BTC"]?.lastOrNull()?.ts ?: now()) + 2 * tfMs(cfg.tf)
        return summary(cfg.budget, ps, "sonraki ${cfg.tf} mum kapanışı ~${fmtTime(nextBar)}", table, listOf("COİN", "TREND", "KIRILIMA", "FİYAT"))
    }
}

// =============================================================================
//  DCA – DÜZENLİ ALIM
// =============================================================================

data class DcaCfg(
    val amount: Double = 20.0, val interval: String = "weekly",
    val weights: Map<String, Double> = linkedMapOf("BTC" to 60.0, "ETH" to 40.0),
    val maxTotal: Double = 1000.0, val dipBonus: Boolean = true,
)

fun dcaIntervalMs(i: String) = when (i) { "daily" -> 86_400_000L; "monthly" -> 30L * 86_400_000L; else -> 7L * 86_400_000L }

fun parseWeights(s: String): LinkedHashMap<String, Double> {
    val out = LinkedHashMap<String, Double>()
    s.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
        val kv = part.split(':', '=', ' ').filter { it.isNotBlank() }
        val sym = kv.getOrNull(0)?.uppercase(Locale.ENGLISH)?.removeSuffix("_USDT") ?: return@forEach
        val w = kv.getOrNull(1)?.replace("%", "")?.replace(',', '.')?.toDoubleOrNull() ?: 1.0
        if (w > 0) out[sym] = w
    }
    return out
}

class DcaEngine(
    gate: GateClient, store: Store, live: Boolean, feePct: Double,
    log: (String) -> Unit, notify: (String) -> Unit, val cfg: DcaCfg, now: () -> Long = { System.currentTimeMillis() },
) : Strategy("dca", "Düzenli alım (DCA)", gate, store, live, feePct, log, notify, now) {
    override val everyMs = 60_000L
    @Volatile private var tickers: Map<String, Ticker> = emptyMap()
    private val lastKey get() = "dca:last:${if (live) "live" else "paper"}"

    fun nextDue(): Long {
        val last = store.getState(lastKey)?.toLongOrNull() ?: 0L
        return if (last == 0L) now() else last + dcaIntervalMs(cfg.interval)
    }

    override fun step() {
        tickers = gate.tickers()
        val invested = myPos().sumOf { it.cost }
        if (now() < nextDue()) { action = "sonraki alım ${fmtTime(nextDue())} · yatırılan ${"%.2f".format(invested)} USDT"; return }
        if (invested + cfg.amount > cfg.maxTotal + 0.01) {
            action = "toplam limit (${cfg.maxTotal} USDT) doldu, alım yok"
            if (store.getState("dca:limitnote") == null) { store.setState("dca:limitnote", "1"); notify("ℹ️ DCA toplam limiti (${cfg.maxTotal} USDT) doldu; yeni alım yapılmayacak.") }
            return
        }
        val wsum = cfg.weights.values.sum().takeIf { it > 0 } ?: return
        val parts = mutableListOf<String>()
        for ((sym, w) in cfg.weights) {
            if (!gate.pairs.containsKey(sym)) { parts += "$sym bulunamadı"; continue }
            val t = tickers[sym] ?: continue
            var mult = 1.0
            if (cfg.dipBonus) try {
                val d = gate.candles(sym, "1d", 31)
                val sma = d.dropLast(1).map { it.close }.average()
                if (t.last < sma * 0.9) mult = 1.5
            } catch (_: Exception) {}
            val usdt = cfg.amount * w / wsum * mult
            val b = spotBuy(sym, usdt, t)
            if (b == null) { parts += "$sym: tutar çok küçük (${"%.2f".format(usdt)} USDT)"; continue }
            store.insertPosition(live, Position(0, sym, now(), b.first, b.second, b.third, b.first, strat = key))
            val note = if (mult > 1) " · düşüş bonusu x1.5 (30 günlük ortalamanın %10 altında)" else ""
            parts += "$sym ${"%.2f".format(b.third)} USDT @ ${fmtPx(b.first)}$note"
            event(EvType.ENTER, sym, "düzenli alım ${"%.2f".format(b.third)} USDT$note")
        }
        store.setState(lastKey, now().toString())
        log("🟦 [DCA] " + parts.joinToString(" · "))
        notify("🟦 DCA alımı (${if (live) "gerçek" else "sanal"})\n" + parts.joinToString("\n") +
            "\nSonraki: ${fmtTime(nextDue())}")
        action = "alım yapıldı · sonraki ${fmtTime(nextDue())}"
    }

    override fun status(): StratStatus {
        val tk = tickers
        val byCoin = myPos().groupBy { it.symbol }.map { (s, ps) ->
            val qty = ps.sumOf { it.amount }; val cost = ps.sumOf { it.cost }
            val px = tk[s]?.last ?: ps.last().entryPrice
            val v = qty * px
            StratPos(ps.first().id, s, qty, cost / qty, px, cost, v, v - cost, (v / cost - 1) * 100,
                "${ps.size} alım · ort. maliyet ${fmtPx(cost / qty)}", ps.minOf { it.entryTs })
        }
        return summary(cfg.maxTotal, byCoin, "sonraki alım ${fmtTime(nextDue())} · ${"%.2f".format(cfg.amount)} USDT")
    }
}

// =============================================================================
//  FUNDING ARBİTRAJI (sanal): spotta al + vadelide aynı miktar kısa → funding topla
// =============================================================================

data class FundingCfg(
    val budget: Double = 1000.0, val maxPairs: Int = 3, val minApr: Double = 15.0, val exitApr: Double = 5.0,
    val minVolume: Double = 5_000_000.0,
)

data class FundOpp(
    val symbol: String, val contract: String, val rate: Double, val apr: Double, val avgApr: Double,
    val nextApply: Long, val intervalSec: Long, val mark: Double, val volume: Double, val takerFee: Double,
)

fun aprOf(rate: Double, intervalSec: Long) = rate * (365.0 * 86400 / maxOf(intervalSec, 3600)) * 100

class FundingEngine(
    gate: GateClient, store: Store, feePct: Double,
    log: (String) -> Unit, notify: (String) -> Unit, val cfg: FundingCfg, now: () -> Long = { System.currentTimeMillis() },
) : Strategy("funding", "Funding arbitrajı", gate, store, false, feePct, log, notify, now) {
    override val everyMs = 120_000L
    @Volatile private var opps: List<FundOpp> = emptyList()
    @Volatile private var contracts: Map<String, GateClient.FutContract> = emptyMap()
    @Volatile private var tickers: Map<String, Ticker> = emptyMap()
    private val avgCache = HashMap<String, Pair<Long, Double>>()
    private var lastScan = 0L

    private data class Leg(val perpEntry: Double, val acc: Double, val next: Long, val rate: Double, val fees: Double)
    private fun legKey(id: Long) = "fund:$id"
    private fun readLeg(id: Long): Leg? = store.getState(legKey(id))?.let {
        val o = Json.parse(it).obj()
        Leg(o["p"].dbl() ?: 0.0, o["a"].dbl() ?: 0.0, (o["n"].dbl() ?: 0.0).toLong(), o["r"].dbl() ?: 0.0, o["f"].dbl() ?: 0.0)
    }
    private fun writeLeg(id: Long, l: Leg) = store.setState(legKey(id), Json.write(mapOf("p" to l.perpEntry, "a" to l.acc, "n" to l.next, "r" to l.rate, "f" to l.fees)))

    private fun avgApr(c: GateClient.FutContract): Double {
        avgCache[c.name]?.let { (t, v) -> if (now() - t < 30 * 60_000) return v }
        val n = (7 * 86400 / maxOf(c.intervalSec, 3600)).toInt().coerceIn(3, 200)
        val h = gate.fundingHistory(c.name, n)
        val v = if (h.isEmpty()) 0.0 else aprOf(h.map { it.second }.average(), c.intervalSec)
        avgCache[c.name] = now() to v
        return v
    }

    override fun step() {
        tickers = gate.tickers()
        val cs = gate.futuresContracts().associateBy { it.base }
        contracts = cs
        if (now() - lastScan > 10 * 60_000 || opps.isEmpty()) {
            lastScan = now()
            val vols = try { gate.futuresVolumes() } catch (_: Exception) { emptyMap() }
            val cands = cs.values.filter {
                !it.delisting && it.fundingRate > 0 && gate.pairs.containsKey(it.base) && (vols[it.name] ?: 0.0) >= cfg.minVolume
            }.sortedByDescending { aprOf(it.fundingRate, it.intervalSec) }.take(10)
            opps = cands.map { c ->
                FundOpp(c.base, c.name, c.fundingRate, aprOf(c.fundingRate, c.intervalSec), try { avgApr(c) } catch (_: Exception) { 0.0 },
                    c.nextApply, c.intervalSec, c.mark, vols[c.name] ?: 0.0, c.takerFee)
            }.sortedByDescending { it.avgApr }
        }

        var act = "${myPos().size}/${cfg.maxPairs} hedge"
        // funding tahakkuku ve çıkış kontrolü
        for (p in myPos()) {
            val c = cs[p.symbol]
            var leg = readLeg(p.id) ?: continue
            if (c != null) {
                if (leg.next in 1..now()) {
                    val pay = p.amount * c.mark * leg.rate        // pozitif oran: kısa pozisyon alır
                    leg = leg.copy(acc = leg.acc + pay)
                    event(EvType.SCAN, p.symbol, "funding ${"%+.4f".format(leg.rate * 100)}% → ${"%+.3f".format(pay)} USDT")
                }
                leg = leg.copy(next = c.nextApply, rate = c.fundingRate)
                writeLeg(p.id, leg)
            }
            val avg = c?.let { try { avgApr(it) } catch (_: Exception) { null } }
            val reason = when {
                c == null -> "vadeli sözleşme bulunamadı"
                c.delisting -> "sözleşme listeden çıkıyor"
                avg != null && avg < cfg.exitApr -> "7 günlük ort. getiri %${"%.1f".format(avg)} < çıkış eşiği"
                aprOf(c.fundingRate, c.intervalSec) < -cfg.exitApr -> "funding eksiye döndü"
                else -> null
            }
            if (reason != null) { exit(p, leg, c, reason); act = "${p.symbol} hedge kapatıldı" }
        }
        // giriş
        for (o in opps) {
            val pos = myPos()
            if (pos.size >= cfg.maxPairs) break
            if (pos.any { it.symbol == o.symbol }) continue
            if (o.avgApr < cfg.minApr || o.apr < cfg.exitApr) continue
            val t = tickers[o.symbol] ?: continue
            val cash = cfg.budget + myClosed().sumOf { it.pnl } - pos.sumOf { it.cost }
            val notional = minOf(cfg.budget / cfg.maxPairs, cash * 0.98) / 2     // yarısı spot, yarısı vadeli teminat (1x)
            if (notional < 5) break
            val spotPx = if (t.ask > 0) t.ask else t.last
            val qty = notional / spotPx
            val perpPx = o.mark * (1 - 0.0005)
            val fees = notional * fee + qty * perpPx * o.takerFee
            val id = store.insertPosition(false, Position(0, o.symbol, now(), spotPx, qty, notional * 2, spotPx, strat = key))
            writeLeg(id, Leg(perpPx, 0.0, o.nextApply, o.rate, fees))
            val why = "7g ort. %${"%.1f".format(o.avgApr)}/yıl · anlık %${"%.1f".format(o.apr)}/yıl"
            event(EvType.ENTER, o.symbol, "hedge açıldı · $why")
            log("🟣 [Funding] HEDGE ${o.symbol}: spot al ${fmtPx(spotPx)} + vadeli kısa ${fmtPx(perpPx)} · ${"%.2f".format(notional)} USDT × 2 · $why")
            notify("🟣 Funding · HEDGE AÇILDI ${o.symbol} (sanal)\nSpot alım + aynı miktar vadeli kısa · ${"%.2f".format(notional)} USDT her bacak\n" +
                "Beklenen getiri: $why\nSonraki ödeme: ${fmtTime(o.nextApply)}")
            act = "${o.symbol} hedge açıldı"
        }
        action = act
    }

    private fun legPnl(p: Position, leg: Leg, spotBid: Double, mark: Double) =
        p.amount * (spotBid - p.entryPrice) + p.amount * (leg.perpEntry - mark) + leg.acc - leg.fees

    private fun exit(p: Position, leg: Leg, c: GateClient.FutContract?, reason: String) {
        val t = tickers[p.symbol]
        val bid = t?.bid?.takeIf { it > 0 } ?: t?.last ?: p.entryPrice
        val mark = c?.mark ?: bid
        val exitFees = p.amount * bid * fee + p.amount * mark * (c?.takerFee ?: 0.0005)
        val pnl = legPnl(p, leg, bid, mark * (1 + 0.0005)) - exitFees
        store.setState(legKey(p.id), null)
        close(p, bid, p.cost + pnl, "$reason · toplanan funding ${"%+.2f".format(leg.acc)} USDT")
    }

    override fun status(): StratStatus {
        val tk = tickers; val cs = contracts
        val ps = myPos().map { p ->
            val leg = readLeg(p.id) ?: Leg(p.entryPrice, 0.0, 0, 0.0, 0.0)
            val bid = tk[p.symbol]?.bid?.takeIf { it > 0 } ?: p.entryPrice
            val mark = cs[p.symbol]?.mark ?: bid
            val pnl = legPnl(p, leg, bid, mark)
            StratPos(p.id, p.symbol, p.amount, p.entryPrice, bid, p.cost, p.cost + pnl, pnl, pnl / p.cost * 100,
                "toplanan funding ${"%+.3f".format(leg.acc)} USDT · sonraki ${if (leg.next > 0) fmtTime(leg.next) else "-"} (%${"%.4f".format(leg.rate * 100)})", p.entryTs)
        }
        val table = opps.take(6).map { listOf(it.symbol, "%${"%.1f".format(it.apr)}", "%${"%.1f".format(it.avgApr)}", fmtTime(it.nextApply)) }
        return summary(cfg.budget, ps, "fırsat taraması 10 dk'da bir · giriş eşiği %${cfg.minApr.toInt()}/yıl", table,
            listOf("COİN", "ANLIK/YIL", "7G ORT/YIL", "SONRAKİ"))
    }
}

/** Stratejileri kendi iş parçacıklarında çalıştırır. */
class StrategyRunner(private val list: List<Strategy>) {
    @Volatile var running = false; private set
    private val threads = mutableListOf<Thread>()

    fun start() {
        running = true
        for (s in list) threads += Thread({
            while (running) {
                val t0 = System.currentTimeMillis()
                try { s.runStep() } catch (_: InterruptedException) { break }
                val wait = s.everyMs - (System.currentTimeMillis() - t0)
                if (wait > 0) try { Thread.sleep(wait) } catch (_: InterruptedException) { break }
            }
        }, "strat-${s.key}").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        threads.forEach { it.interrupt() }
        threads.forEach { try { it.join(10_000) } catch (_: InterruptedException) {} }
    }

    fun statuses(): List<StratStatus> = list.map { try { it.status() } catch (e: Exception) {
        StratStatus(it.key, it.name, false, 0.0, 0.0, 0.0, 0.0, 0, 0, emptyList(), "durum hatası: ${e.message}", "", emptyList(), ok = false)
    } }
}
