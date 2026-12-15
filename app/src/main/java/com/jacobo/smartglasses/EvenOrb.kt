package com.jacobo.smartglasses

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * El círculo de Even.
 *  - Hablando: crece y se mueve con el volumen de su voz.
 *  - Escuchando: "respira" despacio.
 *  - Pensando: un arco gira alrededor.
 *  - En reposo: pequeño y tenue.
 */
@Composable
fun EvenOrb(
    color: Color,
    speaking: Boolean,
    listening: Boolean,
    thinking: Boolean,
    level: Float,
    modifier: Modifier = Modifier,
    size: Dp = 160.dp
) {
    val animatedLevel by animateFloatAsState(
        targetValue = if (speaking) level else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "nivel"
    )
    val transition = rememberInfiniteTransition(label = "orbe")
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "respirar"
    )
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "girar"
    )

    Canvas(modifier.size(size)) {
        val maxRadius = this.size.minDimension / 2f
        val base = maxRadius * 0.48f
        val radius = when {
            speaking -> base * (1f + 0.55f * animatedLevel)
            listening -> base * (0.9f + 0.1f * breath)
            thinking -> base * 0.88f
            else -> base * 0.75f
        }.coerceAtMost(maxRadius * 0.92f)
        val alpha = when {
            speaking || listening || thinking -> 1f
            else -> 0.55f
        }

        // Halo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.45f * alpha), Color.Transparent),
                center = center,
                radius = (radius * 1.9f).coerceAtMost(maxRadius)
            ),
            radius = (radius * 1.9f).coerceAtMost(maxRadius)
        )
        // Núcleo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.85f * alpha), color.copy(alpha = alpha), color.copy(alpha = 0.7f * alpha)),
                center = Offset(center.x - radius * 0.25f, center.y - radius * 0.25f),
                radius = radius * 1.3f
            ),
            radius = radius
        )
        // Arco "pensando"
        if (thinking && !speaking) {
            val ring = radius + 10.dp.toPx()
            drawArc(
                color = color,
                startAngle = rotation,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(center.x - ring, center.y - ring),
                size = Size(ring * 2, ring * 2),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}
