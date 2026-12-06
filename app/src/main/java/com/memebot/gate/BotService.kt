package com.memebot.gate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.memebot.gate.core.Engine
import com.memebot.gate.core.GateClient
import com.memebot.gate.core.UrlHttp
import com.memebot.gate.core.defaultRefs

/** Uygulama kapalıyken de çalışan ön plan servisi. */
class BotService : Service() {
    companion object {
        const val ACTION_STOP = "com.memebot.gate.STOP"
        private const val CHANNEL = "bot"
        private const val NOTIF_ID = 1
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            BotState.running = false
            BotState.log("Durduruluyor...")
            return START_NOT_STICKY
        }
        if (worker?.isAlive != true) startBot()
        return START_STICKY
    }

    private fun startBot() {
        BotState.log("Servis başlıyor...")
        BotState.phase = "Başlatılıyor"
        try {
            val nm = getSystemService(NotificationManager::class.java)!!
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Bot durumu", NotificationManager.IMPORTANCE_LOW))
            val n = notification("Başlatılıyor...")
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Throwable) {
            // Bildirim gösterilemese bile bot çalışmaya devam etsin
            BotState.log("Bildirim/ön plan hatası (bot yine de çalışır): ${e.javaClass.simpleName}: ${e.message?.take(120)}")
        }
        try {
            wakeLock = getSystemService(PowerManager::class.java)!!
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "memebot:loop").apply { acquire() }
        } catch (e: Throwable) {
            BotState.log("WakeLock alınamadı: ${e.message}")
        }
        BotState.running = true
        worker = Thread({ runLoop() }, "bot-loop").apply { start() }
    }

    private fun runLoop() {
        var engine: Engine? = null
        var closeOnStop = true
        try {
            val prefs = Prefs(this)
            closeOnStop = prefs.closeOnStop
            val cfg = prefs.config()
            val http = UrlHttp()
            val gate = GateClient(http, prefs.apiKey.ifEmpty { null }, prefs.apiSecret.ifEmpty { null })
            val eng = Engine(gate, defaultRefs(http), SqliteStore(this), cfg, BotState::log)
            engine = eng
            BotState.log("Mod: ${if (cfg.live) "GERÇEK" else "SANAL"} · bütçe ${cfg.budget} USDT · Gate.io'ya bağlanılıyor...")
            BotState.phase = "Bağlanıyor"
            var tries = 0
            while (BotState.running) {
                try { eng.init(); break } catch (e: Exception) {
                    tries++
                    BotState.phase = "Bağlantı hatası"
                    BotState.log("Gate.io'ya bağlanılamadı (${e.javaClass.simpleName}): ${e.message?.take(120)}")
                    if (e is java.net.UnknownHostException || e is javax.net.ssl.SSLException)
                        BotState.log("İpucu: İnternet bağlantınızı kontrol edin. Operatörünüz api.gateio.ws adresini engelliyorsa Wi-Fi/mobil veri değiştirin, Özel DNS (dns.google) veya VPN deneyin.")
                    BotState.log("10 sn sonra tekrar denenecek (deneme $tries)")
                    Thread.sleep(10_000)
                }
            }
            if (BotState.running) { BotState.phase = "Çalışıyor"; BotState.log("Bağlandı, tarama başladı ✓") }
            var lastNotif = 0L
            while (BotState.running) {
                val t0 = System.currentTimeMillis()
                try {
                    eng.tick()
                    BotState.phase = "Çalışıyor"
                } catch (e: Exception) {
                    BotState.phase = "Bağlantı hatası"
                    BotState.log("Döngü hatası (${e.javaClass.simpleName}): ${e.message?.take(120)}")
                    Thread.sleep(5_000)
                }
                try {
                    val st = eng.status(true)
                    BotState.status = st
                    BotState.record(st)
                    if (System.currentTimeMillis() - lastNotif > 15_000) {
                        lastNotif = System.currentTimeMillis()
                        updateNotification("Açık ${st.open.size} | K/Z %+.2f USDT".format(st.realized + st.openPnl))
                    }
                } catch (e: Exception) {
                    BotState.log("Durum hatası: ${e.message?.take(100)}")
                }
                val wait = cfg.loopSeconds * 1000L - (System.currentTimeMillis() - t0)
                if (wait > 0) Thread.sleep(wait)
            }
        } catch (e: InterruptedException) {
            BotState.log("Bot kesildi")
        } catch (e: Throwable) {
            BotState.log("Kritik hata: ${e.javaClass.simpleName}: ${e.message}")
            CrashLog.save(this, e)
        } finally {
            try {
                if (closeOnStop && engine != null) {
                    BotState.log("Açık pozisyonlar kapatılıyor...")
                    engine.closeAll()
                }
                engine?.let { BotState.status = it.status(false) }
            } catch (e: Throwable) {
                BotState.log("Kapatma hatası: ${e.message}")
            }
            BotState.running = false
            BotState.phase = "Durdu"
            BotState.log("Bot durdu")
            try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            stopSelf()
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Memecoin Bot")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Durdur", stop).build())
            .build()
    }

    private fun updateNotification(text: String) {
        try { getSystemService(NotificationManager::class.java)!!.notify(NOTIF_ID, notification(text)) } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        BotState.running = false
        super.onDestroy()
    }
}
