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
    private val logs = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun log(msg: String) = synchronized(logs) {
        logs.addFirst("${fmt.format(Date())}  $msg")
        while (logs.size > 300) logs.removeLast()
    }

    fun logText(): String = synchronized(logs) { logs.joinToString("\n") }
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
    var closeOnStop: Boolean
        get() = p.getBoolean("close_on_stop", true)
        set(v) = p.edit().putBoolean("close_on_stop", v).apply()

    fun num(key: String, def: Double): Double = p.getString(key, null)?.toDoubleOrNull() ?: def
    fun setNum(key: String, v: String) = p.edit().putString(key, v).apply()

    fun config(): Config {
        val d = Config()
        return Config(
            live = live,
            budget = num("budget", d.budget),
            takeProfitPct = num("tp", d.takeProfitPct),
            stopLossPct = num("sl", d.stopLossPct),
            minScore = num("min_score", d.minScore),
            loopSeconds = num("loop", d.loopSeconds.toDouble()).toInt().coerceAtLeast(2),
        )
    }
}
