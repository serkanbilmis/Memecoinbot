package com.memebot.gate.core

import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Locale

// ---------------------------------------------------------------------------
//  Gündem riski: Korku/Açgözlülük endeksi + ABD makro takvimi + kripto haber başlıkları.
//  Anahtar kelimeye dayalı basit bir değerlendirmedir; haberleri "anlamaz", işaretler.
// ---------------------------------------------------------------------------

data class Headline(val ts: Long, val source: String, val title: String, val negative: Boolean, val coins: List<String>)
data class MacroEvent(val ts: Long, val title: String, val country: String, val impact: String)

data class RiskState(
    val level: String,            // DÜŞÜK / ORTA / YÜKSEK / ÇOK YÜKSEK
    val score: Int,
    val reasons: List<String>,
    val sizeMult: Double,         // pozisyon büyüklüğü çarpanı
    val scoreAdd: Double,         // min. puana eklenecek
    val blockEntries: Boolean,    // yeni alım tamamen durur
    val blocked: Map<String, String>, // coin -> olumsuz haber başlığı
    val fng: Int?, val fngText: String?,
    val events: List<MacroEvent>, val headlines: List<Headline>,
    val updated: Long, val errors: List<String> = emptyList(),
) {
    companion object {
        fun empty() = RiskState("ÖLÇÜLMEDİ", 0, listOf("henüz ölçülmedi"), 1.0, 0.0, false, emptyMap(), null, null, emptyList(), emptyList(), 0)
    }
}

object RiskRules {
    val NEG = listOf(
        "hack", "exploit", "stolen", "drained", "breach", "rug pull", "rugpull", "scam", "ponzi",
        "lawsuit", "sues", "sued", "charged", "indict", "subpoena", "investigation", "probe", "fraud",
        "ban ", "bans ", "banned", "crackdown", "delist", "suspend", "halts", "halt withdrawals", "freeze",
        "insolvent", "bankrupt", "bankruptcy", "collapse", "default", "liquidation", "liquidated",
        "crash", "plunge", "plummet", "tumble", "sell-off", "selloff", "dump", "bloodbath",
        "war", "invasion", "missile", "attack", "sanction", "tariff", "recession", "rate hike", "hawkish",
        "outage", "depeg", "de-peg", "exit scam",
    )
    // Sembol gibi görünen ama sıradan kelime olanlar (yanlış eşleşmeyi önlemek için)
    val COMMON = setOf("THE", "FOR", "ONE", "ALL", "NEW", "CAN", "GAS", "SUN", "TOP", "WIN", "KEY", "HOT", "CAT", "DOG",
        "BIG", "AND", "ACT", "ANY", "APE", "ARE", "BAD", "BAN", "CEO", "ETF", "FED", "SEC", "USA", "USD", "NOT", "MAX", "OUT",
        "NOW", "OPEN", "REAL", "LINK", "JUST", "HIGH", "TRUE", "MEME", "GOOD", "BEST", "COIN", "ZERO", "MOVE", "SAFE", "PEOPLE",
        "GAME", "WAVE", "DATA", "FUN", "AI", "POL", "GPU", "API", "UST", "CPI", "GDP", "IPO", "NFT", "DAO", "DEX")
    val MACRO = listOf("CPI", "FOMC", "Federal Funds", "Fed Chair", "Non-Farm", "NFP", "PCE", "GDP", "Unemployment", "Interest Rate", "PPI", "Powell")

    // tam kelime + yalnızca yaygın ekler: "war/wars" eşleşir, "reward/warning/bank" eşleşmez
    private val NEG_RE = Regex("\\b(" + NEG.map { it.trim() }.distinct().joinToString("|") { Regex.escape(it) } +
        ")(s|es|ed|d|ing|ers|er)?\\b")

    fun isNegative(title: String): Boolean = NEG_RE.containsMatchIn(title.lowercase(Locale.ENGLISH))

    /** Başlıkta geçen coin sembolleri (büyük harf, tam kelime ya da $SYM). */
    fun coinsIn(title: String, universe: Set<String>): List<String> {
        val words = Regex("[\$A-Za-z0-9]+").findAll(title).map { it.value }.toList()
        val out = LinkedHashSet<String>()
        for (w in words) {
            val dollar = w.startsWith("$")
            val s = w.removePrefix("$")
            if (s.length < 2 || s !in universe) continue
            if (!dollar && (s != s.uppercase(Locale.ENGLISH) || s.length < 3 || s in COMMON)) continue
            out += s
        }
        val low = title.lowercase(Locale.ENGLISH)
        if ("bitcoin" in low && "BTC" in universe) out += "BTC"
        if (("ethereum" in low || "ether " in low) && "ETH" in universe) out += "ETH"
        if ("solana" in low && "SOL" in universe) out += "SOL"
        if ("dogecoin" in low && "DOGE" in universe) out += "DOGE"
        if ("ripple" in low && "XRP" in universe) out += "XRP"
        return out.toList()
    }

    // ---------- ayrıştırıcılar ----------
    fun parseFng(json: String): Pair<Int, String>? {
        val d = Json.parse(json).obj()["data"].arr().firstOrNull()?.obj() ?: return null
        val v = d["value"].dbl()?.toInt() ?: return null
        return v to (d["value_classification"].str() ?: "")
    }

    fun parseCalendar(json: String): List<MacroEvent> = Json.parse(json).arr().mapNotNull {
        val o = it.obj()
        val ts = try { OffsetDateTime.parse(o["date"].str()).toInstant().toEpochMilli() } catch (_: Exception) { return@mapNotNull null }
        MacroEvent(ts, o["title"].str() ?: "", o["country"].str() ?: "", o["impact"].str() ?: "")
    }

    private val rfc = listOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm:ss Z")

    private fun parseDate(s: String): Long? {
        for (f in rfc) try { return SimpleDateFormat(f, Locale.ENGLISH).parse(s.trim())?.time } catch (_: Exception) {}
        return try { OffsetDateTime.parse(s.trim()).toInstant().toEpochMilli() } catch (_: Exception) { null }
    }

    private fun clean(s: String) = s.replace("<![CDATA[", "").replace("]]>", "")
        .replace("&amp;", "&").replace("&#039;", "'").replace("&#39;", "'").replace("&quot;", "\"")
        .replace("&lt;", "<").replace("&gt;", ">").replace(Regex("<[^>]+>"), "").trim()

    fun parseRss(xml: String, source: String, universe: Set<String>): List<Headline> {
        val items = Regex("<item[\\s>](.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
        return items.mapNotNull { m ->
            val body = m.groupValues[1]
            val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let { clean(it) } ?: return@mapNotNull null
            val date = Regex("<pubDate>(.*?)</pubDate>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let { parseDate(clean(it)) }
                ?: return@mapNotNull null
            Headline(date, source, title, isNegative(title), coinsIn(title, universe))
        }.toList()
    }

    /** Toplanan verilerden risk seviyesini hesaplar. */
    fun evaluate(
        now: Long, fng: Pair<Int, String>?, events: List<MacroEvent>, headlines: List<Headline>,
        btcChange1h: Double?, errors: List<String> = emptyList(),
    ): RiskState {
        var score = 0
        val why = mutableListOf<String>()
        fng?.let { (v, txt) ->
            when {
                v <= 20 -> { score += 20; why += "Korku/Açgözlülük $v: aşırı korku (sert hareket riski)" }
                v <= 35 -> { score += 10; why += "Korku/Açgözlülük $v: korku" }
                v >= 80 -> { score += 15; why += "Korku/Açgözlülük $v: aşırı açgözlülük (düzeltme riski)" }
                v >= 65 -> { score += 5; why += "Korku/Açgözlülük $v: açgözlülük" }
                else -> why += "Korku/Açgözlülük $v: nötr ($txt)"
            }
        }
        val usHigh = events.filter { it.country == "USD" && it.impact == "High" }
        val soon = usHigh.filter { it.ts in (now - 3_600_000)..(now + 2 * 3_600_000) }
        val today = usHigh.filter { it.ts in (now + 2 * 3_600_000)..(now + 24 * 3_600_000) }
        if (soon.isNotEmpty()) { score += 35; why += "Yüksek etkili ABD verisi ±2 saat içinde: ${soon.joinToString { it.title }}" }
        else if (today.isNotEmpty()) { score += 10; why += "24 saat içinde ABD verisi: ${today.joinToString { it.title }}" }

        val recent = headlines.filter { now - it.ts < 6 * 3_600_000 }
        val neg = recent.filter { it.negative }
        if (neg.isNotEmpty()) {
            score += minOf(30, neg.size * 5)
            why += "Son 6 saatte ${neg.size} olumsuz haber başlığı"
        }
        val majorNeg = neg.count { h -> h.coins.any { it == "BTC" || it == "ETH" } }
        if (majorNeg > 0) { score += minOf(15, majorNeg * 5); why += "BTC/ETH ile ilgili $majorNeg olumsuz haber" }
        btcChange1h?.let { if (Math.abs(it) > 2) { score += 15; why += "BTC 1 saatte ${"%+.1f".format(it)}% oynadı" } }

        val blocked = LinkedHashMap<String, String>()
        headlines.filter { it.negative && now - it.ts < 12 * 3_600_000 }.forEach { h ->
            h.coins.filter { it != "BTC" && it != "ETH" }.forEach { c -> blocked.putIfAbsent(c, h.title) }
        }
        score = score.coerceIn(0, 100)
        val (level, mult, add, block) = when {
            score >= 70 -> Quad("ÇOK YÜKSEK", 0.0, 10.0, true)
            score >= 50 -> Quad("YÜKSEK", 0.5, 5.0, false)
            score >= 25 -> Quad("ORTA", 0.75, 0.0, false)
            else -> Quad("DÜŞÜK", 1.0, 0.0, false)
        }
        if (why.isEmpty()) why += "belirgin risk işareti yok"
        return RiskState(level, score, why, mult, add, block, blocked, fng?.first, fng?.second,
            usHigh.filter { it.ts > now - 3_600_000 }.sortedBy { it.ts }.take(6),
            recent.sortedByDescending { it.ts }.take(12), now, errors)
    }

    private data class Quad(val a: String, val b: Double, val c: Double, val d: Boolean)
}

/** Kaynakları indirip risk durumunu üretir. */
class RiskEngine(private val http: Http, private val now: () -> Long = { System.currentTimeMillis() }) {
    private val feeds = listOf(
        "CoinDesk" to "https://www.coindesk.com/arc/outboundfeeds/rss/",
        "Cointelegraph" to "https://cointelegraph.com/rss",
        "Decrypt" to "https://decrypt.co/feed",
    )

    fun refresh(universe: Set<String>, btcChange1h: Double?): RiskState {
        val errors = mutableListOf<String>()
        val fng = try { RiskRules.parseFng(http.request("GET", "https://api.alternative.me/fng/?limit=1", null, emptyMap())) }
            catch (e: Exception) { errors += "korku endeksi alınamadı"; null }
        val events = try { RiskRules.parseCalendar(http.request("GET", "https://nfs.faireconomy.media/ff_calendar_thisweek.json", null, emptyMap())) }
            catch (e: Exception) { errors += "makro takvim alınamadı"; emptyList() }
        val heads = mutableListOf<Headline>()
        for ((name, url) in feeds) {
            try { heads += RiskRules.parseRss(http.request("GET", url, null, emptyMap()), name, universe) }
            catch (e: Exception) { errors += "$name haberleri alınamadı" }
        }
        return RiskRules.evaluate(now(), fng, events, heads.distinctBy { it.title }, btcChange1h, errors)
    }
}

/** Telegram bot bildirimleri (kendi botunuz ve sohbet kimliğinizle). */
class Telegram(private val http: Http, private val token: String, private val chatId: String) {
    fun send(text: String): Boolean = try {
        val body = Json.write(mapOf("chat_id" to chatId, "text" to text.take(4000), "disable_web_page_preview" to true))
        Json.parse(http.request("POST", "https://api.telegram.org/bot$token/sendMessage", body, emptyMap())).obj()["ok"] == true
    } catch (e: Exception) { false }

    companion object {
        /** Bota son mesaj atan sohbetin kimliğini bulur (önce bota Telegram'dan bir mesaj atılmalı). */
        fun findChatId(http: Http, token: String): String? = try {
            Json.parse(http.request("GET", "https://api.telegram.org/bot$token/getUpdates", null, emptyMap())).obj()["result"].arr()
                .mapNotNull { u -> (u.obj()["message"] ?: u.obj()["channel_post"]).obj()["chat"].obj()["id"].str() }.lastOrNull()
        } catch (e: Exception) { null }
    }
}

/** Bildirimleri sırayla, ana işleri bekletmeden gönderen kuyruk. */
class NotifyQueue(private val sender: (String) -> Boolean) {
    private val q = java.util.concurrent.LinkedBlockingQueue<String>(200)
    private val t = Thread({
        while (true) {
            val m = try { q.take() } catch (_: InterruptedException) { break }
            sender(m)
            try { Thread.sleep(1100) } catch (_: InterruptedException) { break }
        }
    }, "notify").apply { isDaemon = true; start() }

    fun push(text: String) { q.offer(text) }
    fun close() = t.interrupt()
}
