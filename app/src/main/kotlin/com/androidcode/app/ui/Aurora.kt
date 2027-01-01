package com.androidcode.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Slow drifting aurora glow that sits behind the whole app. */
@Composable
fun AuroraBackdrop(animate: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "aurora")
    val raw by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(24000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraShift",
    )
    val shift = if (animate) raw else 0.42f
    val c1 = scheme.primary
    val c2 = scheme.tertiary
    val c3 = scheme.secondary
    val a = if (scheme.background.luminanceCompat() < 0.4f) 0.34f else 0.26f
    Canvas(Modifier.fillMaxSize()) {
        drawRect(color = scheme.background)
        val w = size.width
        val h = size.height
        drawRect(
            Brush.radialGradient(
                colors = listOf(c1.copy(alpha = a), Color.Transparent),
                center = Offset(w * (0.08f + 0.24f * shift), h * (0.08f + 0.10f * shift)),
                radius = w * 0.95f,
            )
        )
        drawRect(
            Brush.radialGradient(
                colors = listOf(c2.copy(alpha = a * 0.9f), Color.Transparent),
                center = Offset(w * (0.95f - 0.30f * shift), h * (0.34f + 0.20f * (1f - shift))),
                radius = w * 0.90f,
            )
        )
        drawRect(
            Brush.radialGradient(
                colors = listOf(c3.copy(alpha = a * 0.8f), Color.Transparent),
                center = Offset(w * (0.28f + 0.30f * (1f - shift)), h * (0.94f - 0.16f * shift)),
                radius = w * 1.05f,
            )
        )
        drawRect(
            Brush.verticalGradient(
                listOf(Color.Transparent, scheme.background.copy(alpha = 0.55f)),
                startY = 0f, endY = h,
            )
        )
    }
}

private fun Color.luminanceCompat(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
