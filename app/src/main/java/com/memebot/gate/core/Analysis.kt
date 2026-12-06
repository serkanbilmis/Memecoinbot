package com.memebot.gate.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class Score(val value: Double, val reasons: List<String>, val m: Map<String, Double> = emptyMap(), val plus: List<String> = emptyList())

object Analysis {
    fun ema(v: List<Double>, n: Int): List<Double> {
        val k = 2.0 / (n + 1); val out = ArrayList<Double>(v.size)
        v.forEachIndexed { i, x -> out.add(if (i == 0) x else x * k + out[i - 1] * (1 - k)) }
        return out
    }

    fun rsi(v: List<Double>, n: Int = 14): Double {
        if (v.size < n + 1) return 50.0
        var up = 0.0; var dn = 0.0; val a = 1.0 / n
        for (i in 1 until v.size) {
            val d = v[i] - v[i - 1]
            val u = max(d, 0.0); val l = max(-d, 0.0)
            if (i == 1) { up = u; dn = l } else { up = a * u + (1 - a) * up; dn = a * l + (1 - a) * dn }
        }
        if (dn == 0.0) return if (up == 0.0) 50.0 else 100.0
        return 100 - 100 / (1 + up / dn)
    }

    /** (isim, puan) */
    fun patterns(c: List<Candle>): List<Pair<String, Int>> {
        val out = mutableListOf<Pair<String, Int>>()
        if (c.size < 3) return out
        val a = c[c.size - 1]; val b = c[c.size - 2]; val z = c[c.size - 3]
        val body = abs(a.close - a.open)
        val rng = max(a.high - a.low, 1e-12)
        val upper = a.high - max(a.close, a.open)
        val lower = min(a.close, a.open) - a.low
        if (b.close < b.open && a.close > a.open && a.close >= b.open && a.open <= b.close) out += "yutan boğa" to 12
        if (lower > 2 * body && upper < body && a.close >= a.open) out += "çekiç" to 8
        if (listOf(a, b, z).all { it.close > it.open } && a.close > b.close && b.close > z.close) out += "üç yeşil mum" to 10
        if (upper > 0.6 * rng && rng / a.close > 0.004) out += "uzun üst fitil" to -15
        if (b.close > b.open && a.close < a.open && a.close <= b.open && a.open >= b.close) out += "yutan ayı" to -15
        if (upper > 2 * body && lower < body && a.close < a.open) out += "kayan yıldız" to -10
        return out
    }

    /** Ortalama gerçek aralık (ATR), fiyatın yüzdesi olarak. */
    fun atrPct(c: List<Candle>, n: Int = 14): Double {
        if (c.size < n + 1) return 0.0
        var sum = 0.0
        for (i in c.size - n until c.size) {
            val pc = c[i - 1].close
            sum += maxOf(c[i].high - c[i].low, abs(c[i].high - pc), abs(c[i].low - pc))
        }
        return sum / n / c.last().close * 100
    }

    fun score(c: List<Candle>, t: Ticker?, refs: List<Ticker>, flow: Flow?, cfg: Config): Score {
        if (c.size < 30) return Score(0.0, listOf("yetersiz mum"))
        val close = c.map { it.close }; val vol = c.map { it.volume }
        val e9 = ema(close, 9); val e21 = ema(close, 21); val e50 = ema(close, min(50, close.size - 1))
        val n = close.size - 1
        val r = rsi(close)
        val recentVol = vol.takeLast(3).average()
        val baseVol = max(vol.subList(max(0, vol.size - 23), vol.size - 3).average(), 1e-12)
        val volRatio = recentVol / baseVol
        val mom5 = (close[n] / close[n - 5] - 1) * 100
        val mom15 = (close[n] / close[n - 15] - 1) * 100
        val rising = close[n] > close[n - 3]

        var s = 50.0; val why = mutableListOf<String>()
        val m = hashMapOf("rsi" to r, "vol" to volRatio, "mom5" to mom5, "mom15" to mom15)
        val atr = atrPct(c)
        val recentHigh = c.takeLast(12).maxOf { it.high }
        m["atr"] = atr
        m["pull"] = if (atr > 0) (recentHigh - close[n]) / close[n] * 100 / atr else 0.0  // tepeden kaç ATR geride
        m["aboveEma21"] = if (close[n] > e21[n]) 1.0 else 0.0
        // 1 saatlik EMA21'in karşılığı: 21 × (saatteki mum sayısı)
        val span = 21 * candlesPerHour(cfg.timeframe)
        if (close.size >= span * 0.6) m["htf"] = if (close[n] > ema(close, span)[n]) 1.0 else 0.0
        val plus = mutableListOf<String>()
        fun add(p: Double, msg: String) { s += p; why += msg; if (p > 0) plus += msg }

        when {
            e9[n] > e21[n] && e21[n] > e50[n] -> add(12.0, "EMA9>21>50 yükseliş")
            e9[n] > e21[n] -> add(6.0, "EMA9>EMA21")
            else -> add(-10.0, "kısa trend aşağı")
        }
        if (e9[n - 1] <= e21[n - 1] && e9[n] > e21[n]) add(8.0, "taze EMA kesişimi")

        when {
            r in 50.0..68.0 -> add(8.0, "RSI sağlıklı (${r.toInt()})")
            r > 78 -> add(-15.0, "RSI aşırı alım (${r.toInt()})")
            r < 35 -> add(-6.0, "RSI zayıf (${r.toInt()})")
        }

        when {
            volRatio > 2.5 && rising -> add(12.0, "hacim patlaması x${"%.1f".format(volRatio)}")
            volRatio > 1.4 && rising -> add(6.0, "hacim artışı x${"%.1f".format(volRatio)}")
            volRatio < 0.5 -> add(-5.0, "hacim kuruyor")
        }

        if (mom5 > 0.3 && mom5 < 3) add(6.0, "5 mum +${"%.1f".format(mom5)}%")
        else if (mom5 > 6) add(-10.0, "5 mumda aşırı pump +${"%.1f".format(mom5)}%")
        if (mom15 < -4) add(-8.0, "15 mumda düşüş ${"%.1f".format(mom15)}%")

        patterns(c).forEach { add(it.second.toDouble(), it.first) }

        if (t != null && t.ask > 0 && t.bid > 0) {
            val spread = (t.ask - t.bid) / t.ask * 100
            m["spread"] = spread
            if (spread > cfg.maxSpreadPct) add(-20.0, "spread geniş %${"%.2f".format(spread)}")
        }

        if (flow != null && flow.total > 0) {
            val imb = (flow.buy - flow.sell) / flow.total
            m["imb"] = imb
            if (imb > 0.25) add(8.0, "alıcı baskın (${"%+.2f".format(imb)})")
            else if (imb < -0.25) add(-8.0, "satıcı baskın (${"%+.2f".format(imb)})")
        }

        if (refs.isNotEmpty()) {
            val avg = refs.map { it.changePct }.average()
            val pos = refs.count { it.changePct > 0 }
            if (pos == refs.size && avg > 2) add(6.0, "${refs.size} borsada yükselişte")
            else if (pos == 0) add(-6.0, "diğer borsalarda düşüşte")
            if (t != null) {
                val refPrice = refs.map { it.last }.average()
                val prem = (t.last / refPrice - 1) * 100
                m["prem"] = prem
                if (prem < -0.4) add(5.0, "Gate ucuz %${"%.2f".format(prem)}")
                else if (prem > 0.8) add(-8.0, "Gate pahalı %${"%+.2f".format(prem)}")
            }
        }
        return Score(s.coerceIn(0.0, 100.0), why, m, plus)
    }

    fun exitSignal(c: List<Candle>): String? {
        if (c.size < 25) return null
        val close = c.map { it.close }
        val e9 = ema(close, 9); val e21 = ema(close, 21); val n = close.size - 1
        if (e9[n] < e21[n] && close[n] < e21[n]) return "trend bozuldu"
        patterns(c).firstOrNull { it.second <= -15 }?.let { return "ters mum: ${it.first}" }
        return null
    }
}
