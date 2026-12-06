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
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Bot durumu", NotificationManager.IMPORTANCE_LOW))
        val n = notification("Başlatılıyor...")
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)

        wakeLock = getSystemService(PowerManager::class.java)!!
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "memebot:loop").apply { acquire() }
        BotState.running = true
        worker = Thread({ runLoop() }, "bot-loop").apply { start() }
    }

    private fun runLoop() {
        val prefs = Prefs(this)
        val cfg = prefs.config()
        val http = UrlHttp()
        val gate = GateClient(http, prefs.apiKey.ifEmpty { null }, prefs.apiSecret.ifEmpty { null })
        val engine = Engine(gate, defaultRefs(http), SqliteStore(this), cfg, BotState::log)
        try {
            while (BotState.running) {
                try { engine.init(); break } catch (e: Exception) {
                    BotState.log("Bağlantı hatası, 10 sn sonra tekrar: ${e.message?.take(100)}")
                    Thread.sleep(10_000)
                }
            }
            var lastNotif = 0L
            while (BotState.running) {
                val t0 = System.currentTimeMillis()
                try {
                    engine.tick()
                } catch (e: Exception) {
                    BotState.log("Döngü hatası: ${e.message?.take(120)}")
                    Thread.sleep(5_000)
                }
                val st = engine.status(true)
                BotState.status = st
                BotState.record(st)
                if (System.currentTimeMillis() - lastNotif > 15_000) {
                    lastNotif = System.currentTimeMillis()
                    updateNotification("Açık ${st.open.size} | K/Z %+.2f USDT".format(st.realized + st.openPnl))
                }
                val wait = cfg.loopSeconds * 1000L - (System.currentTimeMillis() - t0)
                if (wait > 0) Thread.sleep(wait)
            }
            if (prefs.closeOnStop) {
                BotState.log("Açık pozisyonlar kapatılıyor...")
                engine.closeAll()
            }
            BotState.status = engine.status(false)
        } catch (e: InterruptedException) {
            BotState.log("Bot kesildi")
        } catch (e: Exception) {
            BotState.log("Kritik hata: ${e.message}")
        } finally {
            BotState.running = false
            BotState.log("Bot durdu")
            wakeLock?.let { if (it.isHeld) it.release() }
            stopForeground(STOP_FOREGROUND_REMOVE)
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
        getSystemService(NotificationManager::class.java)!!.notify(NOTIF_ID, notification(text))
    }

    override fun onDestroy() {
        BotState.running = false
        super.onDestroy()
    }
}
