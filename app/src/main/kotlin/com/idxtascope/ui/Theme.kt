package com.idxtascope.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.idxtascope.analysis.Signal
import java.text.NumberFormat
import java.util.Locale

val UpColor = Color(0xFF16A34A)
val DownColor = Color(0xFFDC2626)
val NeutralColor = Color(0xFF64748B)

fun Signal.color(): Color = when (this) {
    Signal.STRONG_BUY, Signal.BUY -> UpColor
    Signal.STRONG_SELL, Signal.SELL -> DownColor
    Signal.HOLD -> NeutralColor
}

private val idr: Locale = Locale.forLanguageTag("id-ID")
fun rupiah(v: Double): String = NumberFormat.getNumberInstance(idr).apply { maximumFractionDigits = 0 }.format(v)
fun signedPct(v: Double): String = String.format(Locale.US, "%+.2f%%", v)

private val GlassDark = darkColorScheme(
    primary = Color(0xFF8AB4FF), onPrimary = Color(0xFF0B1020),
    secondaryContainer = Color(0x338AB4FF), onSecondaryContainer = Color(0xFFE8ECF8),
    background = Color(0xFF0B1020), onBackground = Color(0xFFE8ECF8),
    surface = Color(0xFF131A33), onSurface = Color(0xFFE8ECF8), surfaceVariant = Color(0xFF1E2747), onSurfaceVariant = Color(0xFFB8C0DC),
)
private val GlassLight = lightColorScheme(
    primary = Color(0xFF2F5BFF), onPrimary = Color.White,
    secondaryContainer = Color(0x332F5BFF), onSecondaryContainer = Color(0xFF0F172A),
    background = Color(0xFFE8F0FF), onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF4F7FF), onSurface = Color(0xFF0F172A), surfaceVariant = Color(0xFFDCE5FA), onSurfaceVariant = Color(0xFF334155),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) GlassDark else GlassLight, content = content)
}
