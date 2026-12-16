package com.idxtascope.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.idxtascope.analysis.Signal
import java.text.NumberFormat
import java.util.Locale

val UpColor = Color(0xFF00AB6B)
val DownColor = Color(0xFFE5484D)
val NeutralColor = Color(0xFF8A919E)

fun Signal.color(): Color = when (this) {
    Signal.STRONG_BUY, Signal.BUY -> UpColor
    Signal.STRONG_SELL, Signal.SELL -> DownColor
    Signal.HOLD -> NeutralColor
}

private val idr: Locale = Locale.forLanguageTag("id-ID")
fun rupiah(v: Double): String = NumberFormat.getNumberInstance(idr).apply { maximumFractionDigits = 0 }.format(v)
fun signedPct(v: Double): String = String.format(Locale.US, "%+.2f%%", v)

// Stockbit-style dark palette (approximate): near-black surfaces, Stockbit green as the accent.
val StockbitBg = Color(0xFF111318)
val StockbitCard = Color(0xFF1A1D24)
val StockbitBorder = Color(0xFF2A2F3A)
private val StockbitDark = darkColorScheme(
    primary = Color(0xFF00AB6B), onPrimary = Color.White,
    secondaryContainer = Color(0x3300AB6B), onSecondaryContainer = Color(0xFFE6E9EF),
    background = StockbitBg, onBackground = Color(0xFFE6E9EF),
    surface = StockbitCard, onSurface = Color(0xFFE6E9EF),
    surfaceVariant = Color(0xFF232730), onSurfaceVariant = Color(0xFF9AA1AF),
    outline = StockbitBorder,
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = StockbitDark, content = content)
}
