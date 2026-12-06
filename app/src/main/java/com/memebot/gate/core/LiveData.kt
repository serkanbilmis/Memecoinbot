package com.memebot.gate.core

import java.util.concurrent.ConcurrentHashMap

/** Borsada gerçekleşen tek bir işlem (başkalarının alım/satımı). */
data class LiveTrade(val ts: Long, val symbol: String, val buy: Boolean, val price: Double, val usdt: Double)

/** Bir coinin canlı durumu. */
class LiveTick(val symbol: String) {
    @Volatile var last = 0.0
    @Volatile var change24 = 0.0
    @Volatile var quoteVol = 0.0
    @Volatile var dir = 0            // +1 yükseldi, -1 düştü
    @Volatile var dirAt = 0L
    @Volatile var lastTradeAt = 0L
    internal val window = ArrayDeque<LiveTrade>()  // son 60 sn işlemler

    fun price(p: Double, now: Long) {
        if (last > 0 && p != last) { dir = if (p > last) 1 else -1; dirAt = now }
        last = p
    }
}

data class TickView(
    val symbol: String, val last: Double, val change24: Double, val quoteVol: Double,
    val dir: Int, val dirAt: Long, val buy60: Double, val sell60: Double, val trades60: Int,
)

/** Gate.io WebSocket mesajlarını işleyen, bağlantıdan bağımsız canlı veri deposu. */
class LiveData(private val now: () -> Long = { System.currentTimeMillis() }) {
    private val trades = ArrayDeque<LiveTrade>()
    private val ticks = ConcurrentHashMap<String, LiveTick>()
    @Volatile var messages = 0L; private set
    @Volatile var lastMsgAt = 0L; private set
    @Volatile var tradeCount = 0L; private set

    fun subscribeMsg(channel: String, pairs: List<String>): String = Json.write(mapOf(
        "time" to now() / 1000, "channel" to channel, "event" to "subscribe", "payload" to pairs))

    fun pingMsg(): String = Json.write(mapOf("time" to now() / 1000, "channel" to "spot.ping"))

    /** Gelen her WebSocket metnini işler. */
    fun handle(text: String) {
        val o = try { Json.parse(text).obj() } catch (_: Exception) { return }
        messages++; lastMsgAt = now()
        if (o["event"] != "update") return
        val results = when (val r = o["result"]) { is List<*> -> r; null -> return; else -> listOf(r) }
        when (o["channel"]) {
            "spot.trades" -> results.forEach { onTrade(it.obj()) }
            "spot.tickers" -> results.forEach { onTicker(it.obj()) }
        }
    }

    private fun base(pair: String?) = pair?.removeSuffix("_USDT")

    private fun onTrade(r: Map<String, Any?>) {
        val sym = base(r["currency_pair"].str()) ?: return
        val price = r["price"].dbl() ?: return
        val amount = r["amount"].dbl() ?: return
        val ts = r["create_time_ms"].dbl()?.toLong() ?: now()
        val t = LiveTrade(ts, sym, r["side"] == "buy", price, price * amount)
        tradeCount++
        synchronized(trades) {
            trades.addFirst(t)
            while (trades.size > 500) trades.removeLast()
        }
        val tick = ticks.getOrPut(sym) { LiveTick(sym) }
        tick.price(price, now())
        tick.lastTradeAt = now()
        synchronized(tick.window) {
            tick.window.addLast(t)
            trim(tick)
        }
    }

    private fun onTicker(r: Map<String, Any?>) {
        val sym = base(r["currency_pair"].str()) ?: return
        val tick = ticks.getOrPut(sym) { LiveTick(sym) }
        r["last"].dbl()?.let { tick.price(it, now()) }
        r["change_percentage"].dbl()?.let { tick.change24 = it }
        r["quote_volume"].dbl()?.let { tick.quoteVol = it }
    }

    private fun trim(t: LiveTick) {
        val cut = now() - 60_000
        while (t.window.isNotEmpty() && t.window.first().ts < cut) t.window.removeFirst()
    }

    fun recentTrades(n: Int, symbol: String? = null): List<LiveTrade> = synchronized(trades) {
        (if (symbol == null) trades.asSequence() else trades.asSequence().filter { it.symbol == symbol }).take(n).toList()
    }

    fun tickViews(): List<TickView> = ticks.values.map { t ->
        synchronized(t.window) {
            trim(t)
            val b = t.window.filter { it.buy }.sumOf { it.usdt }
            val s = t.window.filter { !it.buy }.sumOf { it.usdt }
            TickView(t.symbol, t.last, t.change24, t.quoteVol, t.dir, t.dirAt, b, s, t.window.size)
        }
    }.filter { it.last > 0 }

    /** Son 60 sn'de tüm memecoinlerde toplam alış/satış (USDT). */
    fun pressure(): Pair<Double, Double> {
        val v = tickViews()
        return v.sumOf { it.buy60 } to v.sumOf { it.sell60 }
    }

    fun tradesPerMinute(): Int = tickViews().sumOf { it.trades60 }
}
