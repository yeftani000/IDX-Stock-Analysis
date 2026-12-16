package com.idxtascope.data

import com.idxtascope.analysis.Fundamentals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Key ratios from Yahoo Finance's quoteSummary (cookie + crumb flow). Unofficial and fragile, and IDX
 * coverage is patchy, so every failure simply yields "no fundamentals" and the technical read stands alone.
 * Stockbit and IDX publish financials but expose no public API (the original repo scraped their HTML),
 * so they are not used here.
 */
object FundamentalsClient {
    private val jar = object : CookieJar {
        private val store = HashMap<String, MutableList<Cookie>>()
        @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val l = store.getOrPut(url.host) { mutableListOf() }
            l.removeAll { c -> cookies.any { it.name == c.name } }
            l.addAll(cookies)
        }
        @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> = store.values.flatten().filter { it.matches(url) }
    }
    private val http = OkHttpClient.Builder().cookieJar(jar).connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36"

    @Volatile private var crumb: String? = null
    private data class Cached(val at: Long, val f: Fundamentals?)
    private val cache = HashMap<String, Cached>()
    private const val TTL_MS = 6 * 60 * 60 * 1000L

    private fun get(url: String) = http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute()

    private fun ensureCrumb(): String {
        crumb?.let { return it }
        get("https://fc.yahoo.com").close() // sets the session cookie (the response itself is a 404)
        val c = get("https://query1.finance.yahoo.com/v1/test/getcrumb").use { r ->
            if (!r.isSuccessful) error("crumb HTTP ${r.code}")
            r.body!!.string().trim()
        }
        if (c.isBlank() || c.contains("<")) error("bad crumb")
        crumb = c
        return c
    }

    suspend fun fetch(code: String): Fundamentals? = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[code] }?.let { if (System.currentTimeMillis() - it.at < TTL_MS) return@withContext it.f }
        val f = runCatching { query(code, retry = true) }.getOrNull()?.takeUnless { it.isEmpty }
        synchronized(cache) { cache[code] = Cached(System.currentTimeMillis(), f) }
        f
    }

    private fun query(code: String, retry: Boolean): Fundamentals {
        val url = "https://query2.finance.yahoo.com/v10/finance/quoteSummary/${code.uppercase()}.JK" +
            "?modules=financialData,defaultKeyStatistics,summaryDetail&crumb=${ensureCrumb()}"
        get(url).use { r ->
            if (r.code == 401 || r.code == 403) {
                crumb = null
                if (retry) return query(code, false)
            }
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val res = JSONObject(r.body!!.string()).getJSONObject("quoteSummary").getJSONArray("result").getJSONObject(0)
            fun raw(module: String, key: String): Double? {
                val o = res.optJSONObject(module)?.optJSONObject(key) ?: return null
                return if (o.has("raw")) o.getDouble("raw").takeIf { it.isFinite() } else null
            }
            return Fundamentals(
                pe = raw("summaryDetail", "trailingPE"),
                pbv = raw("defaultKeyStatistics", "priceToBook"),
                roe = raw("financialData", "returnOnEquity"),
                debtToEquity = raw("financialData", "debtToEquity"),
                earningsGrowth = raw("financialData", "earningsGrowth"),
                profitMargin = raw("financialData", "profitMargins"),
                dividendYield = raw("summaryDetail", "dividendYield"),
            )
        }
    }
}
