package com.idxtascope.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.idxtascope.analysis.Analysis
import com.idxtascope.analysis.Analyzer
import com.idxtascope.analysis.Candle
import com.idxtascope.analysis.Fundamentals
import com.idxtascope.data.FundamentalsClient
import com.idxtascope.data.ReleaseInfo
import com.idxtascope.data.Updater
import com.idxtascope.data.YahooClient
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class StockUi(
    val symbol: String,
    val candles: List<Candle> = emptyList(),
    val analysis: Analysis? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val fundamentals: Fundamentals? = null,
    val lastLive: Long? = null,
) {
    val last: Candle? get() = candles.lastOrNull()
    val changePct: Double
        get() = if (candles.size < 2) 0.0 else (candles.last().close / candles[candles.size - 2].close - 1) * 100
}

enum class ChartRange(val label: String, val bars: Int) { M3("3M", 63), M6("6M", 126), Y1("1Y", 250) }

sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val info: ReleaseInfo) : UpdateUi
    data class Downloading(val info: ReleaseInfo, val progress: Float) : UpdateUi
    data class Ready(val info: ReleaseInfo, val file: File) : UpdateUi
    data class Failed(val message: String) : UpdateUi
}

data class UiState(
    val update: UpdateUi = UpdateUi.Idle,
    val items: List<StockUi> = emptyList(),
    val selected: String? = null,
    val range: ChartRange = ChartRange.M6,
    val message: String? = null,
    val live: Boolean = true,
    val marketOpen: Boolean = false,
)

private val WIB = TimeZone.getTimeZone("Asia/Jakarta")
private fun dayOf(epochSec: Long) = (epochSec + 7 * 3600) / 86400

/** IDX sessions, roughly Mon-Fri 09:00-16:00 WIB (Friday has a midday break). Public holidays are not accounted for. */
fun isMarketOpen(nowMs: Long = System.currentTimeMillis()): Boolean {
    val c = Calendar.getInstance(WIB).apply { timeInMillis = nowMs }
    val dow = c.get(Calendar.DAY_OF_WEEK)
    if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) return false
    val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    if (m < 8 * 60 + 55 || m > 16 * 60 + 15) return false
    return !(dow == Calendar.FRIDAY && m in (11 * 60 + 35)..(13 * 60 + 55))
}

private fun mergeLive(candles: List<Candle>, q: Candle): List<Candle> {
    val last = candles.lastOrNull() ?: return candles
    return when {
        dayOf(q.time) == dayOf(last.time) -> candles.dropLast(1) + q.copy(time = last.time)
        dayOf(q.time) > dayOf(last.time) -> candles + q
        else -> candles
    }
}

class StocksViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("idxta", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UiState(items = readWatchlist().map { StockUi(it) }, live = prefs.getBoolean("live", true), marketOpen = isMarketOpen()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        _state.update { it.copy(selected = it.items.firstOrNull()?.symbol) }
        refresh()
        checkUpdate(manual = false)
        startLive()
    }

    // ---- live tracking: poll while the app is on screen and the market is open ----
    private var active = false
    private var tick = 0

    fun setActive(on: Boolean) { active = on }

    fun toggleLive() {
        val on = !_state.value.live
        prefs.edit().putBoolean("live", on).apply()
        _state.update { it.copy(live = on, marketOpen = isMarketOpen()) }
    }

    private fun startLive() = viewModelScope.launch {
        while (true) {
            delay(15_000)
            if (!active || !_state.value.live) continue
            val open = isMarketOpen()
            if (_state.value.marketOpen != open) _state.update { it.copy(marketOpen = open) }
            if (!open) continue
            tick++
            // selected stock every 15 s, the whole watchlist every 45 s (gentle on the unofficial endpoint)
            val syms = if (tick % 3 == 1) _state.value.items.map { it.symbol } else listOfNotNull(_state.value.selected)
            val gate = Semaphore(3)
            syms.map { s -> async { gate.withPermit { liveUpdate(s) } } }.awaitAll()
        }
    }

    private suspend fun liveUpdate(symbol: String) {
        val cur = _state.value.items.firstOrNull { it.symbol == symbol } ?: return
        if (cur.candles.isEmpty()) return
        YahooClient.live(symbol).onSuccess { q ->
            val merged = mergeLive(cur.candles, q.candle)
            if (merged == cur.candles) return@onSuccess
            val a = withContext(Dispatchers.Default) { Analyzer.analyze(merged) }
            update(symbol) {
                it.copy(candles = merged, analysis = cur.fundamentals?.let { f -> Analyzer.withFundamentals(a, f) } ?: a, lastLive = System.currentTimeMillis())
            }
        }
    }

    private fun readWatchlist(): List<String> =
        (prefs.getString("watchlist", null) ?: DEFAULT).split(",").map { it.trim() }.filter { it.isNotEmpty() }

    private fun saveWatchlist() =
        prefs.edit().putString("watchlist", _state.value.items.joinToString(",") { it.symbol }).apply()

    fun refresh() {
        viewModelScope.launch {
            val gate = Semaphore(4)
            _state.value.items.map { it.symbol }.map { s -> async { gate.withPermit { load(s) } } }.awaitAll()
        }
    }

    private suspend fun load(symbol: String) {
        update(symbol) { it.copy(loading = true, error = null) }
        YahooClient.history(symbol)
            .onSuccess { candles ->
                val analysis = withContext(Dispatchers.Default) { Analyzer.analyze(candles) }
                update(symbol) { it.copy(candles = candles, analysis = analysis, loading = false) }
                // Fundamentals are best-effort: failure leaves the pure technical read in place.
                val f = FundamentalsClient.fetch(symbol)
                if (f != null) update(symbol) { cur ->
                    cur.copy(fundamentals = f, analysis = cur.analysis?.let { Analyzer.withFundamentals(it, f) })
                }
            }
            .onFailure { e -> update(symbol) { it.copy(loading = false, error = e.message ?: "Failed to load") } }
    }

    private fun update(symbol: String, f: (StockUi) -> StockUi) =
        _state.update { s -> s.copy(items = s.items.map { if (it.symbol == symbol) f(it) else it }) }

    // ---- self-update from GitHub Releases ----
    fun checkUpdate(manual: Boolean) {
        if (_state.value.update is UpdateUi.Downloading) return
        viewModelScope.launch {
            if (manual) _state.update { it.copy(update = UpdateUi.Checking) }
            Updater.check()
                .onSuccess { info ->
                    _state.update {
                        it.copy(
                            update = if (info == null) (if (manual) UpdateUi.UpToDate else UpdateUi.Idle) else UpdateUi.Available(info),
                            message = if (info != null && !manual) "Update ${info.tag} available (see About)" else it.message,
                        )
                    }
                }
                .onFailure { e -> if (manual) _state.update { it.copy(update = UpdateUi.Failed(e.message ?: "Update check failed")) } }
        }
    }

    fun downloadAndInstall() {
        val info = (_state.value.update as? UpdateUi.Available)?.info ?: (_state.value.update as? UpdateUi.Ready)?.info ?: return
        val ready = _state.value.update as? UpdateUi.Ready
        if (ready != null) { Updater.install(getApplication(), ready.file); return }
        viewModelScope.launch {
            _state.update { it.copy(update = UpdateUi.Downloading(info, 0f)) }
            Updater.download(getApplication(), info) { p -> _state.update { s -> s.copy(update = UpdateUi.Downloading(info, p)) } }
                .onSuccess { file ->
                    _state.update { it.copy(update = UpdateUi.Ready(info, file)) }
                    if (!Updater.install(getApplication(), file)) {
                        _state.update { it.copy(message = "Allow installs from this app, then tap Install again") }
                    }
                }
                .onFailure { e -> _state.update { it.copy(update = UpdateUi.Failed(e.message ?: "Download failed")) } }
        }
    }

    fun select(symbol: String) = _state.update { it.copy(selected = symbol) }
    fun setRange(r: ChartRange) = _state.update { it.copy(range = r) }
    fun clearMessage() = _state.update { it.copy(message = null) }

    fun add(raw: String) {
        val code = raw.trim().uppercase().removeSuffix(".JK")
        if (!Regex("[A-Z0-9]{2,6}").matches(code)) {
            _state.update { it.copy(message = "Enter an IDX code such as BBCA") }
            return
        }
        if (_state.value.items.any { it.symbol == code }) { select(code); return }
        _state.update { it.copy(items = it.items + StockUi(code), selected = code) }
        saveWatchlist()
        viewModelScope.launch { load(code) }
    }

    fun remove(symbol: String) {
        _state.update { s ->
            val items = s.items.filter { it.symbol != symbol }
            s.copy(items = items, selected = if (s.selected == symbol) items.firstOrNull()?.symbol else s.selected)
        }
        saveWatchlist()
    }

    companion object {
        const val DEFAULT = "BBCA,BBRI,BMRI,BBNI,TLKM,ASII,UNVR,ICBP,ANTM,ADRO,AMRT,GOTO"
    }
}
