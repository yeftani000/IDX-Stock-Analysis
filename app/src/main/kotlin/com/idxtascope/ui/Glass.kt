package com.idxtascope.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun glassFill(): Color = if (isSystemInDarkTheme()) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.55f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun glassBarColors(): TopAppBarColors =
    TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent)

/**
 * Colourful soft-edged blobs on a gradient. Translucent [GlassCard]s laid over it read as frosted glass.
 * (Compose can't blur "what is behind" an arbitrary view, so the frost is the translucency over a blurred backdrop.)
 */
@Composable
fun GlassBackground(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val base = if (dark) listOf(Color(0xFF0B1020), Color(0xFF151B38)) else listOf(Color(0xFFE8F0FF), Color(0xFFF7EEFF))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(base))) {
        val blurMod = if (Build.VERSION.SDK_INT >= 31) Modifier.blur(70.dp, BlurredEdgeTreatment.Unbounded) else Modifier
        Box(
            Modifier.fillMaxSize().then(blurMod).drawBehind {
                val a = if (dark) 0.55f else 0.45f
                fun blob(c: Color, fx: Float, fy: Float, r: Float) = drawCircle(
                    Brush.radialGradient(
                        listOf(c.copy(alpha = a), Color.Transparent),
                        center = Offset(size.width * fx, size.height * fy), radius = r,
                    ),
                    radius = r, center = Offset(size.width * fx, size.height * fy),
                )
                val m = size.minDimension
                blob(Color(0xFF3B82F6), 0.15f, 0.12f, m * 0.8f)
                blob(Color(0xFFA855F7), 0.90f, 0.40f, m * 0.7f)
                blob(Color(0xFF14B8A6), 0.25f, 0.90f, m * 0.75f)
            },
        )
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) { content() }
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val dark = isSystemInDarkTheme()
    val shape = RoundedCornerShape(24.dp)
    val rim = Brush.linearGradient(
        listOf(Color.White.copy(alpha = if (dark) 0.45f else 0.95f), Color.White.copy(alpha = if (dark) 0.06f else 0.25f)),
    )
    val sheen = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.10f else 0.35f), Color.Transparent), endY = 220f)
    Column(
        modifier.clip(shape)
            .background(glassFill())
            .then(if (tint != null) Modifier.background(tint.copy(alpha = 0.14f)) else Modifier)
            .background(sheen)
            .border(1.dp, rim, shape),
        content = content,
    )
}
