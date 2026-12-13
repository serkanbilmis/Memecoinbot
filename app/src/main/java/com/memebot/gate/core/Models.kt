package com.memebot.gate.core

data class Ticker(
    val symbol: String,          // "PEPE" (sadece base, quote her zaman USDT)
    val last: Double,
    val bid: Double,
    val ask: Double,
    val changePct: Double,
    val quoteVolume: Double,
)

data class Candle(val ts: Long, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double)

data class Flow(val buy: Double, val sell: Double) {
    operator fun plus(o: Flow) = Flow(buy + o.buy, sell + o.sell)
    val total get() = buy + sell
}

data class Position(
    val id: Long,
    val symbol: String,
    val entryTs: Long,
    val entryPrice: Double,
    val amount: Double,
    val cost: Double,
    var peak: Double,
    val slPct: Double = 0.0,        // bu pozisyona özel zarar kes % (ATR'den)
    val tpPct: Double = 0.0,        // kâr al %
    val trailPct: Double = 0.0,     // iz süren stop mesafesi %
    val trailActPct: Double = 0.0,  // iz süren stopun devreye girdiği kâr %
    val strat: String = "scalp",    // scalp / trend / dca / funding
    var stopPx: Double = 0.0,       // mutlak stop fiyatı (trend)
)

data class ClosedTrade(
    val symbol: String, val entryPrice: Double, val exitPrice: Double,
    val cost: Double, val pnl: Double, val pnlPct: Double, val reason: String, val exitTs: Long,
    val strat: String = "scalp",
)

data class Config(
    var live: Boolean = false,
    var budget: Double = 100.0,
    var maxPositions: Int = 5,
    var loopSeconds: Int = 5,
    var rescanSeconds: Int = 60,
    var minQuoteVolume: Double = 300_000.0,
    var maxSpreadPct: Double = 0.6,
    var minScore: Double = 70.0,
    var feePct: Double = 0.2,
    var takeProfitPct: Double = 3.0,
    var stopLossPct: Double = 1.8,
    var trailingActivatePct: Double = 1.5,
    var trailingStopPct: Double = 1.2,
    var maxHoldMinutes: Double = 240.0,
    var cooldownMinutes: Double = 15.0,
    var dailyMaxLossPct: Double = 10.0,
    var deepScanCount: Int = 25,
    // --- strateji ---
    var timeframe: String = "5m",          // 1m / 5m / 15m / 1h
    var htfTrend: Boolean = true,          // sadece 1 saatlik trend yukarıyken al
    var allCoins: Boolean = false,         // false: sadece memecoinler, true: Gate.io'daki tüm USDT pariteleri
    var riskFilter: Boolean = true,        // gündem riskine göre alımı azalt/durdur
    var notifyTrades: Boolean = true,
    var notifyRisk: Boolean = true,
    var notifySummary: Boolean = true,
    var atrStops: Boolean = true,          // zarar kes / kâr al coinin oynaklığına göre
    var slAtr: Double = 1.5,
    var tpAtr: Double = 3.0,
    var trailAtr: Double = 1.0,
    var trailActAtr: Double = 1.5,
    var minHoldMinutes: Double = 10.0,     // bu süreden önce "trend bozuldu" ile satma
    var earlyExits: Boolean = false,       // "trend bozuldu" / "ters mum" çıkışları (varsayılan kapalı)
    var requirePullback: Boolean = true,   // pompanın tepesinden alma, geri çekilme bekle
    var marketFilter: Boolean = true,      // BTC düşerken / satıcılar baskınken alma
    var limitOrders: Boolean = true,       // alımda limit (post-only) emir
    var limitWaitSec: Int = 20,
    var memeSymbols: Set<String> = DEFAULT_MEMES,
    var memeKeywords: List<String> = listOf("DOGE", "PEPE", "INU", "SHIB", "CAT", "FLOKI", "ELON", "FROG", "BABY"),
) {
    companion object {
        val DEFAULT_MEMES = setOf(
            "DOGE", "SHIB", "PEPE", "FLOKI", "BONK", "WIF", "BOME", "MEME", "BRETT", "POPCAT", "MOG", "NEIRO",
            "TURBO", "PNUT", "ACT", "GOAT", "MEW", "BABYDOGE", "DOGS", "SPX", "FARTCOIN", "TRUMP", "PENGU", "MYRO",
            "WEN", "SLERF", "PEOPLE", "LADYS", "AIDOGE", "ELON", "KISHU", "SAMO", "COQ", "TOSHI", "DEGEN", "PONKE",
            "GIGA", "MOODENG", "CHILLGUY", "HIPPO", "SUNDOG", "BAN", "LUCE", "CAT", "SNEK", "MICHI", "BILLY", "NPC",
            "APU", "HMSTR", "CATI", "SIGMA", "RETARDIO",
        )
    }
}

/** Kalıcı kayıt (Android'de SQLite). */
interface Store {
    fun openPositions(live: Boolean): List<Position>
    fun insertPosition(live: Boolean, p: Position): Long
    fun updatePeak(id: Long, peak: Double)
    fun closePosition(live: Boolean, id: Long, t: ClosedTrade)
    fun closedTrades(live: Boolean, sinceMs: Long): List<ClosedTrade>
    fun lastExitTs(live: Boolean, symbol: String): Long
    fun saveTickers(exchange: String, tickers: Collection<Ticker>)
    fun saveFlow(exchange: String, symbol: String, flow: Flow)
    fun saveSignal(symbol: String, score: Double, price: Double, reasons: List<String>)
    fun prune(keepDays: Int)
    fun updateStop(id: Long, stop: Double, peak: Double)
    fun getState(key: String): String?
    fun setState(key: String, value: String?)
}

/** In-memory kayıt (test ve yedek). */
class MemoryStore : Store {
    private val open = mutableMapOf<Long, Pair<Boolean, Position>>()
    private val closed = mutableListOf<Pair<Boolean, ClosedTrade>>()
    private var nextId = 1L
    var signals = 0; var tickerRows = 0; var flowRows = 0
    @Synchronized override fun openPositions(live: Boolean) = open.values.filter { it.first == live }.map { it.second }
    @Synchronized override fun insertPosition(live: Boolean, p: Position): Long { val id = nextId++; open[id] = live to p.copy(id = id); return id }
    @Synchronized override fun updatePeak(id: Long, peak: Double) { open[id]?.second?.peak = peak }
    @Synchronized override fun closePosition(live: Boolean, id: Long, t: ClosedTrade) { open.remove(id); closed.add(live to t) }
    @Synchronized override fun closedTrades(live: Boolean, sinceMs: Long) = closed.filter { it.first == live && it.second.exitTs >= sinceMs }.map { it.second }
    @Synchronized override fun lastExitTs(live: Boolean, symbol: String) = closed.filter { it.first == live && it.second.symbol == symbol }.maxOfOrNull { it.second.exitTs } ?: 0L
    @Synchronized override fun saveTickers(exchange: String, tickers: Collection<Ticker>) { tickerRows += tickers.size }
    @Synchronized override fun saveFlow(exchange: String, symbol: String, flow: Flow) { flowRows++ }
    @Synchronized override fun saveSignal(symbol: String, score: Double, price: Double, reasons: List<String>) { signals++ }
    @Synchronized override fun prune(keepDays: Int) {}
    private val kv = HashMap<String, String>()
    @Synchronized override fun updateStop(id: Long, stop: Double, peak: Double) { open[id]?.second?.let { it.stopPx = stop; it.peak = peak } }
    @Synchronized override fun getState(key: String) = kv[key]
    @Synchronized override fun setState(key: String, value: String?) { if (value == null) kv.remove(key) else kv[key] = value }
}
