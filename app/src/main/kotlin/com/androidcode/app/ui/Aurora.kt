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
import androidx.compose.ui.graphics.Path

/** Slow drifting aurora glow that sits behind the whole app. */
@Composable
fun AuroraBackdrop(animate: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "aurora")
    val raw by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(16000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraShift",
    )
    val drift by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(23000, easing = LinearEasing), RepeatMode.Reverse),
        label = "auroraDrift",
    )
    val shift = if (animate) raw else 0.42f
    val second = if (animate) drift else 0.34f
    val c1 = scheme.primary
    val c2 = scheme.tertiary
    val c3 = scheme.secondary
    val dark = scheme.background.luminanceCompat() < 0.4f
    val a = if (dark) 0.62f else 0.50f
    Canvas(Modifier.fillMaxSize()) {
        drawRect(color = scheme.background)
        val w = size.width
        val h = size.height
        drawRect(
            Brush.radialGradient(
                colors = listOf(c1.copy(alpha = a), c1.copy(alpha = a * 0.35f), Color.Transparent),
                center = Offset(w * (0.04f + 0.26f * shift), h * (0.03f + 0.15f * shift)),
                radius = w * 1.18f,
            )
        )
        drawRect(
            Brush.radialGradient(
                colors = listOf(c2.copy(alpha = a * 0.95f), Color.Transparent),
                center = Offset(w * (1.03f - 0.36f * second), h * (0.28f + 0.28f * (1f - second))),
                radius = w * 1.08f,
            )
        )
        drawRect(
            Brush.radialGradient(
                colors = listOf(c3.copy(alpha = a * 0.9f), Color.Transparent),
                center = Offset(w * (0.18f + 0.38f * (1f - shift)), h * (1.02f - 0.20f * second)),
                radius = w * 1.25f,
            )
        )
        val band = Path().apply {
            moveTo(-w * 0.2f, h * (0.34f + 0.10f * shift))
            cubicTo(
                w * 0.22f, h * (0.12f + 0.08f * second),
                w * 0.62f, h * (0.46f + 0.10f * shift),
                w * 1.2f, h * (0.20f + 0.06f * second),
            )
            lineTo(w * 1.2f, h * (0.42f + 0.06f * second))
            cubicTo(
                w * 0.66f, h * (0.68f + 0.08f * shift),
                w * 0.28f, h * (0.34f + 0.06f * second),
                -w * 0.2f, h * (0.58f + 0.08f * shift),
            )
            close()
        }
        drawPath(
            band,
            Brush.linearGradient(
                colors = listOf(Color.Transparent, c1.copy(alpha = a * 0.36f), c2.copy(alpha = a * 0.44f), Color.Transparent),
                start = Offset(0f, h * 0.1f),
                end = Offset(w, h * 0.75f),
            )
        )
        drawRect(
            Brush.verticalGradient(
                listOf(Color.Transparent, scheme.background.copy(alpha = if (dark) 0.35f else 0.45f)),
                startY = h * 0.3f, endY = h,
            )
        )
    }
}

private fun Color.luminanceCompat(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
