package com.idxtascope.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.idxtascope.analysis.Signal

@Composable
fun SignalChip(signal: Signal, modifier: Modifier = Modifier) {
    val c = signal.color()
    Box(
        modifier.background(c.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp),
    ) { Text(signal.label, color = c, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

// ───────────────────────── Watchlist + chart overview ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchlistPane(
    stocks: List<StockUi>,
    selected: String?,
    highlightSelected: Boolean,
    onSelect: (String) -> Unit,
    onAdd: (String) -> Unit,
    onRefresh: () -> Unit,
    live: Boolean = false,
    marketOpen: Boolean = false,
    onToggleLive: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        TopAppBar(
            colors = glassBarColors(),
            title = { Text("Market overview") },
            actions = {
                TextButton(onClick = onToggleLive) {
                    Text(
                        when { !live -> "Live off"; marketOpen -> "● LIVE"; else -> "Market closed" },
                        color = if (live && marketOpen) UpColor else NeutralColor, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                    )
                }
                IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh") }
                IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, "Add ticker") }
            },
        )
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
            item { OverviewCard(stocks) }
            items(stocks, key = { it.symbol }) { s ->
                WatchRow(s, highlightSelected && s.symbol == selected) { onSelect(s.symbol) }
            }
        }
    }
    if (adding) AddDialog(onDismiss = { adding = false }, onAdd = { onAdd(it); adding = false })
}

@Composable
private fun OverviewCard(items: List<StockUi>) {
    val sig = items.mapNotNull { it.analysis?.signal }
    val buy = sig.count { it == Signal.BUY || it == Signal.STRONG_BUY }
    val sell = sig.count { it == Signal.SELL || it == Signal.STRONG_SELL }
    val hold = sig.size - buy - sell
    val up = items.count { it.candles.size > 1 && it.changePct > 0 }
    val down = items.count { it.candles.size > 1 && it.changePct < 0 }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Watchlist pulse", fontWeight = FontWeight.SemiBold)
            Text("$up advancing · $down declining today", style = MaterialTheme.typography.bodySmall)
            if (sig.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50))) {
                    if (buy > 0) Box(Modifier.weight(buy.toFloat()).fillMaxSize().background(UpColor))
                    if (hold > 0) Box(Modifier.weight(hold.toFloat()).fillMaxSize().background(NeutralColor))
                    if (sell > 0) Box(Modifier.weight(sell.toFloat()).fillMaxSize().background(DownColor))
                }
                Text("$buy buy · $hold hold · $sell sell (technical read)", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun WatchRow(s: StockUi, highlighted: Boolean, onClick: () -> Unit) {
    GlassCard(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        tint = if (highlighted) MaterialTheme.colorScheme.primary else null,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(92.dp)) {
                Text(s.symbol, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(s.last?.let { rupiah(it.close) } ?: "—", style = MaterialTheme.typography.bodySmall)
            }
            Box(Modifier.weight(1f).height(36.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                when {
                    s.loading && s.candles.isEmpty() -> CircularProgressIndicator(Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                    s.error != null && s.candles.isEmpty() -> Text(s.error, fontSize = 11.sp, color = DownColor, maxLines = 2)
                    else -> Sparkline(
                        s.candles.takeLast(60).map { it.close },
                        if (s.changePct >= 0) UpColor else DownColor,
                        Modifier.fillMaxSize(),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                if (s.candles.size > 1) Text(
                    signedPct(s.changePct), color = if (s.changePct >= 0) UpColor else DownColor,
                    fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                )
                s.analysis?.let { SignalChip(it.signal, Modifier.padding(top = 4.dp)) }
            }
        }
    }
}

@Composable
private fun AddDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add IDX ticker") },
        text = {
            OutlinedTextField(text, { text = it.uppercase() }, singleLine = true, label = { Text("Code, e.g. BBCA") })
        },
        confirmButton = { TextButton(onClick = { onAdd(text) }, enabled = text.isNotBlank()) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ───────────────────────── Detail ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailPane(
    stock: StockUi?,
    range: ChartRange,
    onRange: (ChartRange) -> Unit,
    onRemove: (String) -> Unit,
    onRetry: () -> Unit,
    onBack: (() -> Unit)?,
    liveStatus: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        TopAppBar(
            colors = glassBarColors(),
            title = { Text(stock?.symbol ?: "Select a stock") },
            navigationIcon = {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
            },
        )
        if (stock == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Pick a ticker from the list.") }
            return@Column
        }
        val a = stock.analysis
        if (a == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (stock.loading) CircularProgressIndicator() else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stock.error ?: "No data", color = DownColor, textAlign = TextAlign.Center)
                    Row {
                        TextButton(onClick = onRetry) { Text("Retry") }
                        TextButton(onClick = { onRemove(stock.symbol) }) { Text("Remove") }
                    }
                }
            }
            return@Column
        }
        var showPatterns by rememberSaveable { mutableStateOf(true) }
        var showLevels by rememberSaveable { mutableStateOf(true) }
        var showMa by rememberSaveable { mutableStateOf(false) }
        val last = stock.last!!

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(rupiah(last.close), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(signedPct(stock.changePct), color = if (stock.changePct >= 0) UpColor else DownColor, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    SignalChip(a.signal)
                }
                if (liveStatus != null) Text(liveStatus, style = MaterialTheme.typography.bodySmall, color = NeutralColor, modifier = Modifier.padding(top = 2.dp))
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChartRange.entries.forEach { r ->
                        FilterChip(selected = r == range, onClick = { onRange(r) }, label = { Text(r.label) })
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    CandleChart(
                        all = stock.candles, bars = range.bars, analysis = a,
                        showPatterns = showPatterns, showLevels = showLevels, showMa = showMa,
                        modifier = Modifier.fillMaxWidth().height(340.dp).padding(8.dp),
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(showPatterns, { showPatterns = !showPatterns }, { Text("Patterns & trendlines") })
                    FilterChip(showLevels, { showLevels = !showLevels }, { Text("S/R") })
                    FilterChip(showMa, { showMa = !showMa }, { Text("MA 50/200") })
                }
                Text(
                    "Drag on the chart to inspect a bar. Blue = trendlines, yellow dashed = pattern lines, " +
                        "green/red dashed = support/resistance, amber/purple = MA50/MA200.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
                )
            }
            item { SignalCard(a) }
            item { FundamentalsCard(a) }
            if (a.patterns.isNotEmpty()) {
                item { Text("Patterns (Edwards & Magee)", style = MaterialTheme.typography.titleMedium) }
                items(a.patterns) { p ->
                    val c = when (p.bias) {
                        com.idxtascope.analysis.Bias.BULLISH -> UpColor
                        com.idxtascope.analysis.Bias.BEARISH -> DownColor
                        else -> NeutralColor
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.name, fontWeight = FontWeight.SemiBold, color = c)
                                Spacer(Modifier.weight(1f))
                                Text(if (p.confirmed) "Confirmed" else "Developing", style = MaterialTheme.typography.labelMedium)
                            }
                            Text(p.description, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (a.levels.isNotEmpty()) item {
                Text("Support & resistance", style = MaterialTheme.typography.titleMedium)
                a.levels.sortedByDescending { it.price }.forEach {
                    Text(
                        "${if (it.isSupport) "Support" else "Resistance"}  ${rupiah(it.price)}  (${it.touches} touches)",
                        color = if (it.isSupport) UpColor else DownColor, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            item {
                OutlinedButton(onClick = { onRemove(stock.symbol) }) { Text("Remove ${stock.symbol} from watchlist") }
                Text(
                    "Educational technical analysis, not investment advice. Signals are rule-based readings of " +
                        "past prices and can be wrong; data comes from an unofficial source and may be delayed.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SignalCard(a: com.idxtascope.analysis.Analysis) {
    GlassCard(Modifier.fillMaxWidth(), tint = a.signal.color()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Technical suggestion: ${a.signal.label}", fontWeight = FontWeight.Bold, color = a.signal.color())
                Spacer(Modifier.weight(1f))
                Text("score ${a.score}", style = MaterialTheme.typography.labelMedium)
            }
            if (a.stopLoss != null || a.target != null) {
                Text(
                    listOfNotNull(
                        a.target?.let { "Target ≈ ${rupiah(it)}" },
                        a.stopLoss?.let { "Invalidation ≈ ${rupiah(it)}" },
                    ).joinToString("   ·   "),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            a.reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun FundamentalsCard(a: com.idxtascope.analysis.Analysis) {
    if (a.fundNotes.isEmpty()) {
        Text(
            "Fundamentals unavailable for this ticker, so the signal above is purely technical.",
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Fundamentals", fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("tilt ${if (a.fundScore > 0) "+" else ""}${a.fundScore}", style = MaterialTheme.typography.labelMedium)
            }
            a.fundNotes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            Text(
                "Sector-blind screen from Yahoo data; it shifts the technical score by at most ±2.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
