package com.idxtascope.data

import com.idxtascope.analysis.Candle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Daily OHLCV for IDX tickers from Yahoo Finance (".JK" suffix), the same source the original
 * scraper's Yahoo/FlaskStock.py used via pandas_datareader. This is an unofficial endpoint:
 * it can change or rate-limit without notice, and data may be delayed.
 */
/** Today's session aggregated from intraday bars, plus the previous close when Yahoo provides it. */
data class LiveQuote(val candle: Candle, val prevClose: Double?)

object YahooClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private data class Cached(val at: Long, val data: List<Candle>)
    private val cache = HashMap<String, Cached>()
    private const val TTL_MS = 5 * 60 * 1000L

    /** Latest session from 1-minute bars (IDX quotes on Yahoo are delayed, typically ~10 min). Not cached. */
    suspend fun live(code: String): Result<LiveQuote> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://query1.finance.yahoo.com/v8/finance/chart/${code.uppercase()}.JK?range=1d&interval=1m"
            val req = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("Live data error (HTTP ${r.code})")
                val result = JSONObject(r.body?.string() ?: error("Empty response"))
                    .getJSONObject("chart").optJSONArray("result")?.optJSONObject(0) ?: error("No live data for $code")
                val ts = result.optJSONArray("timestamp") ?: error("No intraday bars yet")
                val q = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
                val o = q.getJSONArray("open"); val h = q.getJSONArray("high")
                val l = q.getJSONArray("low"); val c = q.getJSONArray("close"); val v = q.getJSONArray("volume")
                var open = Double.NaN; var high = Double.NEGATIVE_INFINITY; var low = Double.POSITIVE_INFINITY
                var close = Double.NaN; var vol = 0L; var t0 = 0L
                for (i in 0 until ts.length()) {
                    if (o.isNull(i) || h.isNull(i) || l.isNull(i) || c.isNull(i)) continue
                    if (open.isNaN()) { open = o.getDouble(i); t0 = ts.getLong(i) }
                    high = maxOf(high, h.getDouble(i)); low = minOf(low, l.getDouble(i))
                    close = c.getDouble(i); vol += v.optLong(i, 0L)
                }
                if (open.isNaN()) error("No intraday bars yet")
                val prev = result.optJSONObject("meta")?.optDouble("chartPreviousClose", Double.NaN)?.takeIf { !it.isNaN() }
                LiveQuote(Candle(t0, open, high, low, close, vol), prev)
            }
        }
    }

    suspend fun history(code: String, range: String = "2y"): Result<List<Candle>> = withContext(Dispatchers.IO) {
        runCatching {
            val key = "$code|$range"
            synchronized(cache) { cache[key] }?.let { if (System.currentTimeMillis() - it.at < TTL_MS) return@runCatching it.data }

            val url = "https://query1.finance.yahoo.com/v8/finance/chart/${code.uppercase()}.JK?range=$range&interval=1d"
            val req = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
                .build()
            http.newCall(req).execute().use { r ->
                if (r.code == 404) error("Ticker $code not found")
                if (!r.isSuccessful) error("Data source error (HTTP ${r.code})")
                val root = JSONObject(r.body?.string() ?: error("Empty response"))
                val chart = root.getJSONObject("chart")
                val result = chart.optJSONArray("result")?.optJSONObject(0)
                    ?: error(chart.optJSONObject("error")?.optString("description") ?: "No data for $code")
                val ts = result.optJSONArray("timestamp") ?: error("No price history for $code")
                val q = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
                val o = q.getJSONArray("open"); val h = q.getJSONArray("high")
                val l = q.getJSONArray("low"); val c = q.getJSONArray("close"); val v = q.getJSONArray("volume")
                val out = ArrayList<Candle>(ts.length())
                for (i in 0 until ts.length()) {
                    if (o.isNull(i) || h.isNull(i) || l.isNull(i) || c.isNull(i)) continue
                    out += Candle(ts.getLong(i), o.getDouble(i), h.getDouble(i), l.getDouble(i), c.getDouble(i), v.optLong(i, 0L))
                }
                if (out.isEmpty()) error("No price history for $code")
                synchronized(cache) { cache[key] = Cached(System.currentTimeMillis(), out) }
                out
            }
        }
    }
}
