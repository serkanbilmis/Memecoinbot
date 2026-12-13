package com.memebot.gate

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.memebot.gate.core.ClosedTrade
import com.memebot.gate.core.Flow
import com.memebot.gate.core.Position
import com.memebot.gate.core.Store
import com.memebot.gate.core.Ticker

/** Telefon içinde SQLite veritabanı: memebot.db */
class SqliteStore(ctx: Context) : SQLiteOpenHelper(ctx, "memebot.db", null, 3), Store {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE positions (id INTEGER PRIMARY KEY AUTOINCREMENT, live INTEGER, symbol TEXT,
            status TEXT, entry_ts INTEGER, entry_price REAL, amount REAL, cost REAL, peak REAL,
            exit_ts INTEGER, exit_price REAL, pnl REAL, pnl_pct REAL, reason TEXT,
            sl_pct REAL DEFAULT 0, tp_pct REAL DEFAULT 0, trail_pct REAL DEFAULT 0, trail_act_pct REAL DEFAULT 0,
            strat TEXT DEFAULT 'scalp', stop_px REAL DEFAULT 0)""")
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT)")
        db.execSQL("""CREATE TABLE tickers (ts INTEGER, exchange TEXT, symbol TEXT, last REAL, bid REAL, ask REAL,
            change_pct REAL, quote_volume REAL)""")
        db.execSQL("CREATE INDEX ix_tickers ON tickers(symbol, ts)")
        db.execSQL("CREATE TABLE flow (ts INTEGER, exchange TEXT, symbol TEXT, buy REAL, sell REAL)")
        db.execSQL("CREATE INDEX ix_flow ON flow(symbol, ts)")
        db.execSQL("CREATE TABLE signals (ts INTEGER, symbol TEXT, score REAL, price REAL, reasons TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) for (c in listOf("sl_pct", "tp_pct", "trail_pct", "trail_act_pct"))
            try { db.execSQL("ALTER TABLE positions ADD COLUMN $c REAL DEFAULT 0") } catch (_: Exception) {}
        if (oldVersion < 3) {
            try { db.execSQL("ALTER TABLE positions ADD COLUMN strat TEXT DEFAULT 'scalp'") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE positions ADD COLUMN stop_px REAL DEFAULT 0") } catch (_: Exception) {}
            try { db.execSQL("CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT)") } catch (_: Exception) {}
        }
    }

    private fun now() = System.currentTimeMillis()
    private fun liveInt(live: Boolean) = if (live) "1" else "0"

    @Synchronized
    override fun openPositions(live: Boolean): List<Position> {
        val out = mutableListOf<Position>()
        readableDatabase.rawQuery(
            "SELECT id, symbol, entry_ts, entry_price, amount, cost, peak, sl_pct, tp_pct, trail_pct, trail_act_pct, strat, stop_px FROM positions WHERE status='open' AND live=?",
            arrayOf(liveInt(live))
        ).use { c ->
            while (c.moveToNext()) out += Position(c.getLong(0), c.getString(1), c.getLong(2), c.getDouble(3),
                c.getDouble(4), c.getDouble(5), c.getDouble(6), c.getDouble(7), c.getDouble(8), c.getDouble(9), c.getDouble(10),
                c.getString(11) ?: "scalp", c.getDouble(12))
        }
        return out
    }

    @Synchronized
    override fun insertPosition(live: Boolean, p: Position): Long = writableDatabase.insert("positions", null, ContentValues().apply {
        put("live", if (live) 1 else 0); put("symbol", p.symbol); put("status", "open"); put("entry_ts", p.entryTs)
        put("entry_price", p.entryPrice); put("amount", p.amount); put("cost", p.cost); put("peak", p.peak)
        put("sl_pct", p.slPct); put("tp_pct", p.tpPct); put("trail_pct", p.trailPct); put("trail_act_pct", p.trailActPct)
        put("strat", p.strat); put("stop_px", p.stopPx)
    })

    @Synchronized
    override fun updatePeak(id: Long, peak: Double) {
        writableDatabase.update("positions", ContentValues().apply { put("peak", peak) }, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    override fun closePosition(live: Boolean, id: Long, t: ClosedTrade) {
        writableDatabase.update("positions", ContentValues().apply {
            put("status", "closed"); put("exit_ts", t.exitTs); put("exit_price", t.exitPrice)
            put("pnl", t.pnl); put("pnl_pct", t.pnlPct); put("reason", t.reason)
        }, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    override fun closedTrades(live: Boolean, sinceMs: Long): List<ClosedTrade> {
        val out = mutableListOf<ClosedTrade>()
        readableDatabase.rawQuery(
            "SELECT symbol, entry_price, exit_price, cost, pnl, pnl_pct, reason, exit_ts, strat FROM positions" +
                " WHERE status='closed' AND live=? AND exit_ts>=? ORDER BY exit_ts DESC",
            arrayOf(liveInt(live), sinceMs.toString())
        ).use { c ->
            while (c.moveToNext()) out += ClosedTrade(c.getString(0), c.getDouble(1), c.getDouble(2), c.getDouble(3),
                c.getDouble(4), c.getDouble(5), c.getString(6) ?: "", c.getLong(7), c.getString(8) ?: "scalp")
        }
        return out
    }

    @Synchronized
    override fun lastExitTs(live: Boolean, symbol: String): Long =
        readableDatabase.rawQuery("SELECT MAX(exit_ts) FROM positions WHERE live=? AND symbol=?", arrayOf(liveInt(live), symbol))
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L }

    @Synchronized
    override fun saveTickers(exchange: String, tickers: Collection<Ticker>) {
        val db = writableDatabase; val ts = now()
        db.beginTransaction()
        try {
            for (t in tickers) db.insert("tickers", null, ContentValues().apply {
                put("ts", ts); put("exchange", exchange); put("symbol", t.symbol); put("last", t.last); put("bid", t.bid)
                put("ask", t.ask); put("change_pct", t.changePct); put("quote_volume", t.quoteVolume)
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    @Synchronized
    override fun saveFlow(exchange: String, symbol: String, flow: Flow) {
        writableDatabase.insert("flow", null, ContentValues().apply {
            put("ts", now()); put("exchange", exchange); put("symbol", symbol); put("buy", flow.buy); put("sell", flow.sell)
        })
    }

    @Synchronized
    override fun saveSignal(symbol: String, score: Double, price: Double, reasons: List<String>) {
        writableDatabase.insert("signals", null, ContentValues().apply {
            put("ts", now()); put("symbol", symbol); put("score", score); put("price", price); put("reasons", reasons.joinToString("; "))
        })
    }

    @Synchronized
    override fun updateStop(id: Long, stop: Double, peak: Double) {
        writableDatabase.update("positions", ContentValues().apply { put("stop_px", stop); put("peak", peak) }, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    override fun getState(key: String): String? =
        readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    @Synchronized
    override fun setState(key: String, value: String?) {
        if (value == null) writableDatabase.delete("kv", "k=?", arrayOf(key))
        else writableDatabase.execSQL("INSERT OR REPLACE INTO kv (k, v) VALUES (?, ?)", arrayOf<Any>(key, value))
    }

    @Synchronized
    override fun prune(keepDays: Int) {
        val cutoff = (now() - keepDays * 86_400_000L).toString()
        for (t in listOf("tickers", "flow", "signals")) writableDatabase.delete(t, "ts < ?", arrayOf(cutoff))
    }
}
