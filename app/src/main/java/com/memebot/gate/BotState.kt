package com.memebot.gate

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.memebot.gate.core.Config
import com.memebot.gate.core.Status
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Servis ile ekran arasında paylaşılan durum. */
object BotState {
    @Volatile var running = false
    @Volatile var status: Status? = null
    @Volatile var phase: String = "Durdu"
    @Volatile var strats: List<com.memebot.gate.core.StratStatus> = emptyList()
    private val logs = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val prices = HashMap<String, ArrayDeque<Double>>()
    private val equity = ArrayDeque<Double>()

    fun log(msg: String) = synchronized(logs) {
        logs.addFirst("${fmt.format(Date())}  $msg")
        while (logs.size > 300) logs.removeLast()
    }

    fun logText(): String = synchronized(logs) { logs.joinToString("\n") }

    /** Grafikler için her döngüde fiyat ve toplam varlık geçmişini tutar. */
    fun record(st: Status) = synchronized(prices) {
        val open = st.open.map { it.first.symbol }.toSet()
        prices.keys.retainAll(open)
        for ((p, px) in st.open) {
            val q = prices.getOrPut(p.symbol) { ArrayDeque() }
            if (q.isEmpty()) q.addLast(p.entryPrice)
            q.addLast(px)
            while (q.size > 240) q.removeFirst()
        }
        equity.addLast(st.cfg.budget + st.realized + st.openPnl)
        while (equity.size > 360) equity.removeFirst()
    }

    fun priceSeries(sym: String): List<Double> = synchronized(prices) { prices[sym]?.toList() ?: emptyList() }
    fun equitySeries(): List<Double> = synchronized(prices) { equity.toList() }
}

/** Ayarlar ve API anahtarları — Android Keystore ile şifreli saklanır. */
class Prefs(ctx: Context) {
    private val p: SharedPreferences = EncryptedSharedPreferences.create(
        "memebot_secure",
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        ctx,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var apiKey: String
        get() = p.getString("api_key", "") ?: ""
        set(v) = p.edit().putString("api_key", v.trim()).apply()
    var apiSecret: String
        get() = p.getString("api_secret", "") ?: ""
        set(v) = p.edit().putString("api_secret", v.trim()).apply()
    var live: Boolean
        get() = p.getBoolean("live", false)
        set(v) = p.edit().putBoolean("live", v).apply()
    var keepScreen: Boolean
        get() = p.getBoolean("keep_screen", true)
        set(v) = p.edit().putBoolean("keep_screen", v).apply()
    var closeOnStop: Boolean
        get() = p.getBoolean("close_on_stop", false)
        set(v) = p.edit().putBoolean("close_on_stop", v).apply()

    fun flag(key: String, def: Boolean) = p.getBoolean(key, def)
    fun setFlag(key: String, v: Boolean) = p.edit().putBoolean(key, v).apply()
    var tgToken: String
        get() = p.getString("tg_token", "") ?: ""
        set(v) = p.edit().putString("tg_token", v.trim()).apply()
    var tgChat: String
        get() = p.getString("tg_chat", "") ?: ""
        set(v) = p.edit().putString("tg_chat", v.trim()).apply()
    var btDays: Int
        get() = p.getInt("bt_days", 90)
        set(v) = p.edit().putInt("bt_days", v).apply()
    var timeframe: String
        get() = p.getString("timeframe", "5m") ?: "5m"
        set(v) = p.edit().putString("timeframe", v).apply()

    fun num(key: String, def: Double): Double = p.getString(key, null)?.let { parseAmount(it) } ?: def
    fun setNum(key: String, v: String) = p.edit().putString(key, v).apply()

    fun str(key: String, def: String) = p.getString(key, null) ?: def
    fun setStr(key: String, v: String) = p.edit().putString(key, v).apply()

    // ---------- uzun vadeli stratejiler ----------
    val scalpOn get() = flag("scalp_on", false)
    val trendOn get() = flag("trend_on", true)
    val dcaOn get() = flag("dca_on", true)
    val fundOn get() = flag("fund_on", true)

    fun trendCfg() = com.memebot.gate.core.TrendCfg(
        budget = num("trend_budget", 1000.0),
        tf = str("trend_tf", "4h"),
        coins = str("trend_coins", com.memebot.gate.core.DEFAULT_MAJORS.joinToString(", "))
            .split(',', ' ', ';').map { it.trim().uppercase(Locale.ENGLISH) }.filter { it.isNotEmpty() }.distinct(),
        breakout = num("trend_breakout", 20.0).toInt().coerceIn(5, 200),
        atrMult = num("trend_atr", 3.0).coerceIn(1.0, 10.0),
        maxPositions = num("trend_max", 4.0).toInt().coerceIn(1, 12),
        btcFilter = flag("trend_btc", true),
    )

    fun dcaCfg() = com.memebot.gate.core.DcaCfg(
        amount = num("dca_amount", 20.0),
        interval = str("dca_interval", "weekly"),
        weights = com.memebot.gate.core.parseWeights(str("dca_weights", "BTC:60, ETH:40")),
        maxTotal = num("dca_max", 1000.0),
        dipBonus = flag("dca_dip", true),
    )

    fun fundCfg() = com.memebot.gate.core.FundingCfg(
        budget = num("fund_budget", 1000.0),
        maxPairs = num("fund_pairs", 3.0).toInt().coerceIn(1, 10),
        minApr = num("fund_min_apr", 15.0),
        exitApr = num("fund_exit_apr", 5.0),
    )

    fun config(): Config {
        val d = Config()
        return Config(
            live = live,
            budget = num("budget", d.budget),
            maxPositions = num("max_pos", d.maxPositions.toDouble()).toInt().coerceIn(1, 10),
            takeProfitPct = num("tp", d.takeProfitPct),
            stopLossPct = num("sl", d.stopLossPct),
            trailingStopPct = num("trail", d.trailingStopPct),
            maxHoldMinutes = num("hold", d.maxHoldMinutes),
            minScore = num("min_score", d.minScore),
            earlyExits = flag("early_exits", d.earlyExits),
            dailyMaxLossPct = num("daily_loss", d.dailyMaxLossPct),
            loopSeconds = num("loop", d.loopSeconds.toDouble()).toInt().coerceAtLeast(2),
            timeframe = timeframe,
            feePct = num("fee", d.feePct),
            htfTrend = flag("htf", d.htfTrend),
            allCoins = flag("all_coins", d.allCoins),
            deepScanCount = if (flag("all_coins", d.allCoins)) 40 else d.deepScanCount,
            riskFilter = flag("risk_filter", d.riskFilter),
            notifyTrades = flag("n_trades", d.notifyTrades),
            notifyRisk = flag("n_risk", d.notifyRisk),
            notifySummary = flag("n_summary", d.notifySummary),
            atrStops = flag("atr_stops", d.atrStops),
            slAtr = num("sl_atr", d.slAtr),
            tpAtr = num("tp_atr", d.tpAtr),
            minHoldMinutes = num("min_hold", d.minHoldMinutes),
            requirePullback = flag("pullback", d.requirePullback),
            marketFilter = flag("market_filter", d.marketFilter),
            limitOrders = flag("limit_orders", d.limitOrders),
        )
    }
}

/** Uygulama çökerse hatayı dosyaya yazar; bir sonraki açılışta ekranda gösterilir. */
object CrashLog {
    private const val FILE = "crash.txt"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            save(app, e, t.name)
            prev?.uncaughtException(t, e)
        }
    }

    fun save(ctx: Context, e: Throwable, thread: String = Thread.currentThread().name) {
        try {
            val sw = java.io.StringWriter()
            e.printStackTrace(java.io.PrintWriter(sw))
            java.io.File(ctx.filesDir, FILE).writeText(
                "Zaman: ${java.util.Date()}\nThread: $thread\nAndroid: ${android.os.Build.VERSION.SDK_INT} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n\n" +
                    sw.toString().take(6000))
        } catch (_: Throwable) {}
    }

    /** Kayıtlı hata varsa döndürür ve siler. */
    fun take(ctx: Context): String? = try {
        val f = java.io.File(ctx.filesDir, FILE)
        if (f.exists()) f.readText().also { f.delete() } else null
    } catch (_: Throwable) { null }
}

/** Türkçe ve İngilizce sayı yazımlarını anlar: "10.000" = 10000, "10.000,50" = 10000.5, "1,5" = 1.5, "1.5" = 1.5 */
fun parseAmount(raw: String): Double? {
    val t = raw.trim().replace(" ", "").replace("\u00A0", "")
    if (t.isEmpty()) return null
    val s = when {
        t.contains('.') && t.contains(',') ->
            if (t.lastIndexOf(',') > t.lastIndexOf('.')) t.replace(".", "").replace(',', '.') else t.replace(",", "")
        t.contains(',') -> if (Regex("^[1-9]\\d{0,2}(,\\d{3})+$").matches(t)) t.replace(",", "") else t.replace(',', '.')
        Regex("^[1-9]\\d{0,2}(\\.\\d{3})+$").matches(t) -> t.replace(".", "")
        else -> t
    }
    return s.toDoubleOrNull()
}
