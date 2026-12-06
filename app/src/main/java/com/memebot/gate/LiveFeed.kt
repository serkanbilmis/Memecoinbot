package com.memebot.gate

import com.memebot.gate.core.Config
import com.memebot.gate.core.GateClient
import com.memebot.gate.core.LiveData
import com.memebot.gate.core.UrlHttp
import com.memebot.gate.core.inUniverse
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Gate.io WebSocket bağlantısı: memecoinlerdeki her alım/satımı anında alır.
 *  Ekran açıkken veya bot çalışırken bağlı kalır, koparsa kendini yeniden bağlar. */
object LiveFeed {
    val data = LiveData()
    @Volatile var status = "bağlanmadı"; private set
    @Volatile var connected = false; private set
    @Volatile var pairs: List<String> = emptyList(); private set

    private const val URL = "wss://api.gateio.ws/ws/v4/"
    private val client by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build() }
    private var ws: WebSocket? = null
    private var users = 0
    private var worker: Thread? = null
    @Volatile private var wanted = false
    @Volatile private var openedAt = 0L
    private val lock = Object()

    @Volatile var allCoins = false; private set

    /** Memecoin / tüm coinler arasında geçiş: liste yeniden alınır, bağlantı yenilenir. */
    fun setMode(all: Boolean) = synchronized(lock) {
        if (all == allCoins) return@synchronized
        allCoins = all
        pairs = emptyList()
        try { ws?.cancel() } catch (_: Throwable) {}
        ws = null; connected = false
    }

    fun acquire() = synchronized(lock) {
        users++
        if (!wanted) { wanted = true; startWorker() }
    }

    fun release() = synchronized(lock) {
        users = maxOf(0, users - 1)
        if (users == 0) {
            wanted = false
            try { ws?.close(1000, "bye") } catch (_: Throwable) {}
            ws = null; connected = false; status = "durdu"
            worker?.interrupt()
        }
    }

    private fun startWorker() {
        worker = Thread({
            var backoff = 2000L
            var nextConnectAt = 0L
            var lastPing = 0L
            while (wanted) {
                try {
                    if (pairs.isEmpty()) {
                        status = "coin listesi alınıyor..."
                        val g = GateClient(UrlHttp())
                        g.loadPairs()
                        val cfg = Config(allCoins = allCoins)
                        val elig = g.pairs.keys.filter { inUniverse(it, cfg) }.toSet()
                        // tüm coinlerde en hacimli 120 parite izlenir (telefonu yormamak için)
                        pairs = (if (allCoins) g.tickers().values.filter { it.symbol in elig }.sortedByDescending { it.quoteVolume }.take(120).map { it.symbol }
                            else elig.sorted()).map { "${it}_USDT" }
                    }
                    if (ws == null) {
                        if (System.currentTimeMillis() < nextConnectAt) { Thread.sleep(500); continue }
                        connect()
                        nextConnectAt = System.currentTimeMillis() + backoff
                        backoff = minOf(backoff * 2, 30_000)
                    }
                    Thread.sleep(1000)
                    if (connected) backoff = 2000L
                    // uygulama düzeyinde ping + bağlantı denetimi
                    if (connected && System.currentTimeMillis() - lastPing > 15_000) {
                        lastPing = System.currentTimeMillis(); ws?.send(data.pingMsg())
                    }
                    if (connected && System.currentTimeMillis() - maxOf(data.lastMsgAt, openedAt) > 60_000) {
                        status = "veri gelmiyor, yeniden bağlanılıyor"
                        ws?.cancel(); ws = null; connected = false
                    }
                    continue
                } catch (e: InterruptedException) {
                    break
                } catch (e: Throwable) {
                    status = "hata: ${e.javaClass.simpleName} ${e.message?.take(60) ?: ""}"
                    BotState.log("Canlı akış: $status")
                    try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
                    backoff = minOf(backoff * 2, 30_000)
                }
            }
        }, "live-feed").apply { isDaemon = true; start() }
    }

    private fun connect() {
        status = "bağlanıyor..."
        ws = client.newWebSocket(Request.Builder().url(URL).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connected = true
                openedAt = System.currentTimeMillis()
                status = "canlı · ${pairs.size} ${if (allCoins) "coin" else "memecoin"}"
                // Gate.io: bir abonelikte çok sayıda parite gönderilebilir
                pairs.chunked(40).forEach { chunk ->
                    webSocket.send(data.subscribeMsg("spot.tickers", chunk))
                    webSocket.send(data.subscribeMsg("spot.trades", chunk))
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) = data.handle(text)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected = false
                status = "bağlantı koptu: ${t.javaClass.simpleName}"
                if (ws === webSocket) ws = null
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                if (ws === webSocket) ws = null
            }
        })
    }
}
