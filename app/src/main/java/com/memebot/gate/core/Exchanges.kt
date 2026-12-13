package com.memebot.gate.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

data class PairInfo(val base: String, val minQuote: Double, val amountPrecision: Int, val pricePrecision: Int = 8)

data class OrderResult(val id: String, val filledBase: Double, val filledQuote: Double, val avgPrice: Double, val raw: String)

/** Gate.io API v4 (spot). */
class GateClient(
    private val http: Http,
    private val apiKey: String? = null,
    private val apiSecret: String? = null,
    private val host: String = "https://api.gateio.ws",
) {
    private val prefix = "/api/v4"
    val pairs = mutableMapOf<String, PairInfo>()

    private fun get(path: String, query: String = ""): Any? =
        Json.parse(http.request("GET", host + prefix + path + (if (query.isNotEmpty()) "?$query" else ""), null, emptyMap()))

    fun signHeaders(method: String, path: String, query: String, body: String, ts: Long): Map<String, String> {
        val key = apiKey ?: error("API anahtarı yok")
        val secret = apiSecret ?: error("API secret yok")
        val bodyHash = hex(MessageDigest.getInstance("SHA-512").digest(body.toByteArray()))
        val payload = "$method\n$prefix$path\n$query\n$bodyHash\n$ts"
        val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA512")) }
        return mapOf("KEY" to key, "Timestamp" to ts.toString(), "SIGN" to hex(mac.doFinal(payload.toByteArray())))
    }

    private fun signed(method: String, path: String, query: String = "", body: String = ""): Any? {
        val h = signHeaders(method, path, query, body, System.currentTimeMillis() / 1000)
        val url = host + prefix + path + (if (query.isNotEmpty()) "?$query" else "")
        return Json.parse(http.request(method, url, body.ifEmpty { null }, h))
    }

    fun loadPairs() {
        pairs.clear()
        for (p in get("/spot/currency_pairs").arr()) {
            val o = p.obj()
            if (o["quote"] != "USDT" || o["trade_status"] != "tradable") continue
            val base = o["base"].str() ?: continue
            pairs[base] = PairInfo(base, o["min_quote_amount"].dbl() ?: 1.0, o["amount_precision"].dbl()?.toInt() ?: 6,
                o["precision"].dbl()?.toInt() ?: 8)
        }
    }

    fun tickers(): Map<String, Ticker> {
        val out = HashMap<String, Ticker>()
        for (t in get("/spot/tickers").arr()) {
            val o = t.obj()
            val pair = o["currency_pair"].str() ?: continue
            if (!pair.endsWith("_USDT")) continue
            val base = pair.removeSuffix("_USDT")
            val last = o["last"].dbl() ?: continue
            out[base] = Ticker(base, last, o["highest_bid"].dbl() ?: 0.0, o["lowest_ask"].dbl() ?: 0.0,
                o["change_percentage"].dbl() ?: 0.0, o["quote_volume"].dbl() ?: 0.0)
        }
        return out
    }

    /** Gate formatı: [ts(sn), quote_hacim, close, high, low, open, base_hacim, kapandı] */
    fun candles(base: String, interval: String = "1m", limit: Int = 120): List<Candle> =
        get("/spot/candlesticks", "currency_pair=${enc(base + "_USDT")}&interval=$interval&limit=$limit").arr().mapNotNull {
            val a = it.arr()
            if (a.size < 6) null else Candle(
                (a[0].dbl() ?: 0.0).toLong() * 1000, a[5].dbl()!!, a[3].dbl()!!, a[4].dbl()!!, a[2].dbl()!!, a[1].dbl() ?: 0.0)
        }.sortedBy { it.ts }

    /** Belirli zaman aralığındaki mumlar (en fazla 1000 nokta). */
    fun candlesRange(base: String, interval: String, fromSec: Long, toSec: Long): List<Candle> =
        get("/spot/candlesticks", "currency_pair=${enc(base + "_USDT")}&interval=$interval&from=$fromSec&to=$toSec").arr().mapNotNull {
            val a = it.arr()
            if (a.size < 6) null else Candle(
                (a[0].dbl() ?: 0.0).toLong() * 1000, a[5].dbl()!!, a[3].dbl()!!, a[4].dbl()!!, a[2].dbl()!!, a[1].dbl() ?: 0.0)
        }

    /** Son [days] günün mumlarını 1000'erli sayfalarla geriye doğru indirir. */
    fun candlesHistory(base: String, interval: String, days: Double): List<Candle> {
        val step = (minutesPerCandle(interval) * 60).toLong()
        val now = System.currentTimeMillis() / 1000
        val start = now - (days * 86400).toLong()
        val out = HashMap<Long, Candle>()
        var to = now
        while (to > start) {
            val from = maxOf(start, to - step * 999)
            val page = try { candlesRange(base, interval, from, to) } catch (e: Exception) { if (out.isEmpty()) throw e else break }
            if (page.isEmpty()) break
            page.forEach { out[it.ts] = it }
            to = from - step
        }
        return out.values.sortedBy { it.ts }
    }

    // ---------------- USDT vadeli (perpetual) – herkese açık veriler ----------------
    data class FutContract(
        val name: String, val base: String, val fundingRate: Double, val intervalSec: Long, val nextApply: Long,
        val mark: Double, val multiplier: Double, val delisting: Boolean, val takerFee: Double,
    )

    fun futuresContracts(): List<FutContract> = get("/futures/usdt/contracts").arr().mapNotNull {
        val o = it.obj(); val name = o["name"].str() ?: return@mapNotNull null
        if (!name.endsWith("_USDT")) return@mapNotNull null
        FutContract(name, name.removeSuffix("_USDT"), o["funding_rate"].dbl() ?: 0.0,
            (o["funding_interval"].dbl() ?: 28800.0).toLong(), ((o["funding_next_apply"].dbl() ?: 0.0) * 1000).toLong(),
            o["mark_price"].dbl() ?: 0.0, o["quanto_multiplier"].dbl() ?: 0.0, o["in_delisting"] == true,
            o["taker_fee_rate"].dbl() ?: 0.0005)
    }

    /** sözleşme -> 24s hacim (USDT) */
    fun futuresVolumes(): Map<String, Double> = get("/futures/usdt/tickers").arr().mapNotNull {
        val o = it.obj(); val n = o["contract"].str() ?: return@mapNotNull null
        n to (o["volume_24h_quote"].dbl() ?: o["volume_24h_settle"].dbl() ?: 0.0)
    }.toMap()

    /** Funding geçmişi: (zaman ms, oran). En yeni sonda. */
    fun fundingHistory(contract: String, limit: Int = 100): List<Pair<Long, Double>> =
        get("/futures/usdt/funding_rate", "contract=${enc(contract)}&limit=$limit").arr().mapNotNull {
            val o = it.obj(); val t = o["t"].dbl() ?: return@mapNotNull null
            (t.toLong() * 1000) to (o["r"].dbl() ?: return@mapNotNull null)
        }.sortedBy { it.first }

    /** Son [days] günün funding geçmişi (sayfalı). */
    fun fundingHistoryDays(contract: String, days: Double): List<Pair<Long, Double>> {
        val start = System.currentTimeMillis() / 1000 - (days * 86400).toLong()
        val out = HashMap<Long, Double>()
        var to = System.currentTimeMillis() / 1000
        repeat(10) {
            val page = try {
                get("/futures/usdt/funding_rate", "contract=${enc(contract)}&from=$start&to=$to&limit=1000").arr()
            } catch (e: Exception) { if (out.isEmpty()) throw e else return@repeat }
            val rows = page.mapNotNull { r -> val o = r.obj(); val t = o["t"].dbl()?.toLong() ?: return@mapNotNull null; t to (o["r"].dbl() ?: 0.0) }
            if (rows.isEmpty()) return out.entries.sortedBy { it.key }.map { (it.key * 1000) to it.value }
            rows.forEach { (t, r) -> out[t] = r }
            val oldest = rows.minOf { it.first }
            if (oldest <= start || rows.size < 1000) return out.entries.sortedBy { it.key }.map { (it.key * 1000) to it.value }
            to = oldest - 1
        }
        return out.entries.sortedBy { it.key }.map { (it.key * 1000) to it.value }
    }

    fun flow(base: String, windowMs: Long = 120_000): Flow {
        val cutoff = System.currentTimeMillis() - windowMs
        var b = 0.0; var s = 0.0
        for (t in get("/spot/trades", "currency_pair=${enc(base + "_USDT")}&limit=200").arr()) {
            val o = t.obj()
            val ts = o["create_time_ms"].dbl() ?: ((o["create_time"].dbl() ?: 0.0) * 1000)
            if (ts < cutoff) continue
            val v = (o["amount"].dbl() ?: 0.0) * (o["price"].dbl() ?: 0.0)
            if (o["side"] == "buy") b += v else s += v
        }
        return Flow(b, s)
    }

    fun balance(currency: String): Double =
        signed("GET", "/spot/accounts", "currency=${enc(currency)}").arr().firstOrNull()?.obj()?.get("available").dbl() ?: 0.0

    /** Piyasa alışı: quoteAmount USDT harcar. */
    fun marketBuy(base: String, quoteAmount: Double): OrderResult =
        order(base, "buy", BigDecimal(quoteAmount).setScale(2, RoundingMode.DOWN).toPlainString())

    /** Piyasa satışı: baseAmount coin satar (hassasiyete göre aşağı yuvarlanır). */
    fun marketSell(base: String, baseAmount: Double): OrderResult {
        val prec = pairs[base]?.amountPrecision ?: 6
        return order(base, "sell", BigDecimal(baseAmount).setScale(prec, RoundingMode.DOWN).toPlainString())
    }

    fun roundAmount(base: String, amount: Double): Double =
        BigDecimal(amount).setScale(pairs[base]?.amountPrecision ?: 6, RoundingMode.DOWN).toDouble()

    // ---------------- limit emirler ----------------
    data class OpenOrder(val id: String, val status: String, val filledBase: Double, val filledQuote: Double, val avgPrice: Double)

    /** Post-only limit emir: hemen eşleşecekse borsa iptal eder, böylece her zaman "maker" olunur. */
    fun limitOrder(base: String, side: String, price: Double, baseAmount: Double): String {
        val info = pairs[base]
        val px = BigDecimal(price).setScale(info?.pricePrecision ?: 8, if (side == "buy") RoundingMode.DOWN else RoundingMode.UP).toPlainString()
        val amt = BigDecimal(baseAmount).setScale(info?.amountPrecision ?: 6, RoundingMode.DOWN).toPlainString()
        val body = Json.write(mapOf(
            "currency_pair" to "${base}_USDT", "type" to "limit", "account" to "spot",
            "side" to side, "amount" to amt, "price" to px, "time_in_force" to "poc"))
        return signed("POST", "/spot/orders", "", body).obj()["id"].str() ?: error("limit emir yanıtı hatalı")
    }

    fun getOrder(base: String, id: String): OpenOrder = parseOrder(base, signed("GET", "/spot/orders/$id", "currency_pair=${enc(base + "_USDT")}").obj())

    fun cancelOrder(base: String, id: String): OpenOrder? = try {
        parseOrder(base, signed("DELETE", "/spot/orders/$id", "currency_pair=${enc(base + "_USDT")}").obj())
    } catch (e: Exception) { null }

    private fun parseOrder(base: String, o: Map<String, Any?>): OpenOrder {
        val total = o["filled_total"].dbl() ?: 0.0
        val avg = o["avg_deal_price"].dbl() ?: 0.0
        var filled = o["filled_amount"].dbl()
            ?: ((o["amount"].dbl() ?: 0.0) - (o["left"].dbl() ?: (o["amount"].dbl() ?: 0.0)))
        if (o["fee_currency"] == base) filled -= o["fee"].dbl() ?: 0.0
        return OpenOrder(o["id"].str() ?: "", o["status"].str() ?: "", maxOf(0.0, filled), total,
            if (avg > 0) avg else if (filled > 0) total / filled else 0.0)
    }

    private fun order(base: String, side: String, amount: String): OrderResult {
        val body = Json.write(mapOf(
            "currency_pair" to "${base}_USDT", "type" to "market", "account" to "spot",
            "side" to side, "amount" to amount, "time_in_force" to "ioc"))
        var o = signed("POST", "/spot/orders", "", body).obj()
        val id = o["id"].str() ?: error("Emir yanıtı hatalı: $o")
        repeat(10) {
            if (o["status"] == "closed" || o["status"] == "cancelled") return@repeat
            Thread.sleep(400)
            o = signed("GET", "/spot/orders/$id", "currency_pair=${enc(base + "_USDT")}").obj()
        }
        val total = o["filled_total"].dbl() ?: 0.0
        val avg = o["avg_deal_price"].dbl() ?: 0.0
        var filled = o["filled_amount"].dbl() ?: if (avg > 0) total / avg else 0.0
        val fee = o["fee"].dbl() ?: 0.0
        var quote = total
        if (o["fee_currency"] == base) filled -= fee
        if (o["fee_currency"] == "USDT") quote -= fee
        return OrderResult(id, filled, quote, avg, Json.write(o))
    }
}

/** Karşılaştırma için takip edilen diğer borsalar (sadece herkese açık veri). */
abstract class RefExchange(val name: String, protected val http: Http) {
    protected fun get(url: String): Any? = Json.parse(http.request("GET", url, null, emptyMap()))
    abstract fun tickers(): Map<String, Ticker>
    open fun flow(base: String): Flow? = null
    protected fun pct(last: Double, open: Double?) = if (open != null && open > 0) (last / open - 1) * 100 else 0.0
}

class Binance(http: Http) : RefExchange("binance", http) {
    override fun tickers() = get("https://api.binance.com/api/v3/ticker/24hr").arr().mapNotNull {
        val o = it.obj(); val s = o["symbol"].str() ?: return@mapNotNull null
        if (!s.endsWith("USDT")) return@mapNotNull null
        val last = o["lastPrice"].dbl() ?: return@mapNotNull null
        Ticker(s.removeSuffix("USDT"), last, o["bidPrice"].dbl() ?: 0.0, o["askPrice"].dbl() ?: 0.0,
            pct(last, o["openPrice"].dbl()), o["quoteVolume"].dbl() ?: 0.0)
    }.associateBy { it.symbol }

    override fun flow(base: String): Flow {
        val cutoff = System.currentTimeMillis() - 120_000
        var b = 0.0; var s = 0.0
        for (t in get("https://api.binance.com/api/v3/trades?symbol=${base}USDT&limit=500").arr()) {
            val o = t.obj()
            if ((o["time"].dbl() ?: 0.0) < cutoff) continue
            val v = o["quoteQty"].dbl() ?: 0.0
            if (o["isBuyerMaker"] == true) s += v else b += v
        }
        return Flow(b, s)
    }
}

class Okx(http: Http) : RefExchange("okx", http) {
    override fun tickers() = get("https://www.okx.com/api/v5/market/tickers?instType=SPOT").obj()["data"].arr().mapNotNull {
        val o = it.obj(); val id = o["instId"].str() ?: return@mapNotNull null
        if (!id.endsWith("-USDT")) return@mapNotNull null
        val last = o["last"].dbl() ?: return@mapNotNull null
        Ticker(id.removeSuffix("-USDT"), last, o["bidPx"].dbl() ?: 0.0, o["askPx"].dbl() ?: 0.0,
            pct(last, o["open24h"].dbl()), o["volCcy24h"].dbl() ?: 0.0)
    }.associateBy { it.symbol }

    override fun flow(base: String): Flow {
        val cutoff = System.currentTimeMillis() - 120_000
        var b = 0.0; var s = 0.0
        for (t in get("https://www.okx.com/api/v5/market/trades?instId=$base-USDT&limit=500").obj()["data"].arr()) {
            val o = t.obj()
            if ((o["ts"].dbl() ?: 0.0) < cutoff) continue
            val v = (o["px"].dbl() ?: 0.0) * (o["sz"].dbl() ?: 0.0)
            if (o["side"] == "buy") b += v else s += v
        }
        return Flow(b, s)
    }
}

class Bybit(http: Http) : RefExchange("bybit", http) {
    override fun tickers() = get("https://api.bybit.com/v5/market/tickers?category=spot").obj()["result"].obj()["list"].arr().mapNotNull {
        val o = it.obj(); val s = o["symbol"].str() ?: return@mapNotNull null
        if (!s.endsWith("USDT")) return@mapNotNull null
        val last = o["lastPrice"].dbl() ?: return@mapNotNull null
        Ticker(s.removeSuffix("USDT"), last, o["bid1Price"].dbl() ?: 0.0, o["ask1Price"].dbl() ?: 0.0,
            pct(last, o["prevPrice24h"].dbl()), o["turnover24h"].dbl() ?: 0.0)
    }.associateBy { it.symbol }
}

class Mexc(http: Http) : RefExchange("mexc", http) {
    override fun tickers() = get("https://api.mexc.com/api/v3/ticker/24hr").arr().mapNotNull {
        val o = it.obj(); val s = o["symbol"].str() ?: return@mapNotNull null
        if (!s.endsWith("USDT")) return@mapNotNull null
        val last = o["lastPrice"].dbl() ?: return@mapNotNull null
        Ticker(s.removeSuffix("USDT"), last, o["bidPrice"].dbl() ?: 0.0, o["askPrice"].dbl() ?: 0.0,
            pct(last, o["openPrice"].dbl()), o["quoteVolume"].dbl() ?: 0.0)
    }.associateBy { it.symbol }
}

class Kucoin(http: Http) : RefExchange("kucoin", http) {
    override fun tickers() = get("https://api.kucoin.com/api/v1/market/allTickers").obj()["data"].obj()["ticker"].arr().mapNotNull {
        val o = it.obj(); val s = o["symbol"].str() ?: return@mapNotNull null
        if (!s.endsWith("-USDT")) return@mapNotNull null
        val last = o["last"].dbl() ?: return@mapNotNull null
        Ticker(s.removeSuffix("-USDT"), last, o["buy"].dbl() ?: 0.0, o["sell"].dbl() ?: 0.0,
            (o["changeRate"].dbl() ?: 0.0) * 100, o["volValue"].dbl() ?: 0.0)
    }.associateBy { it.symbol }
}

fun defaultRefs(http: Http): List<RefExchange> = listOf(Binance(http), Okx(http), Bybit(http), Mexc(http), Kucoin(http))
