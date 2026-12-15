package com.jacobo.smartglasses

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Cómo se ve Even en la Now Bar (Samsung) / chip de la barra de estado.
 * Lo usan el servicio (la notificación real) y la vista previa en Ajustes.
 */
enum class EvenStage(
    val title: String,
    val chip: String,
    val emoji: String,
    @DrawableRes val icon: Int,
    /** Posición en la barra de etapas (0-100). */
    val stageProgress: Int
) {
    WAKE("En espera", "En espera", "💤", R.drawable.ic_even, 4),
    ACTIVE("Activo", "Activo", "✦", R.drawable.ic_even, 12),
    LISTENING("Escuchando", "Escucha", "🎙", R.drawable.ic_even_listen, 37),
    THINKING("Pensando", "Piensa", "💭", R.drawable.ic_even_think, 62),
    SPEAKING("Hablando", "Habla", "🔊", R.drawable.ic_even_speak, 100);

    companion object {
        fun of(even: EvenEngine): EvenStage = when {
            even.speaking -> SPEAKING
            even.conv.working -> THINKING
            even.conv.listening -> LISTENING
            even.mode == EvenMode.WAKE -> WAKE
            else -> ACTIVE
        }
    }
}

object NowBar {

    /** Texto del chip (arriba a la izquierda). */
    fun chipText(stage: EvenStage, settings: AppSettings): String = chipText(stage, settings.nowBarChip)

    fun chipText(stage: EvenStage, chip: NowBarChip): String = when (chip) {
        NowBarChip.ESTADO -> stage.chip
        NowBarChip.EMOJI -> "${stage.emoji} ${stage.chip}"
        NowBarChip.NOMBRE -> "Even"
    }

    /** Título de la Now Bar. */
    fun title(stage: EvenStage): String = "Even · ${stage.title}"

    /** Segunda línea: lo último que se dijo, o una ayuda corta. */
    fun text(stage: EvenStage, even: EvenEngine, settings: AppSettings): String {
        if (settings.nowBarShowMessage) {
            val last = when (stage) {
                EvenStage.LISTENING, EvenStage.THINKING -> even.conv.question
                else -> even.conv.answer
            }.trim().replace("\n", " ")
            if (last.isNotBlank()) return last.take(90)
        }
        return when (stage) {
            EvenStage.WAKE -> "Di «Hola Even» para hablarle"
            EvenStage.ACTIVE -> "Conversación abierta"
            EvenStage.LISTENING -> "Habla cuando quieras"
            EvenStage.THINKING -> "Preparando la respuesta…"
            EvenStage.SPEAKING -> "Toca para abrir Even"
        }
    }

    /** Progreso de la barra (0-100), o null si debe moverse sola (indeterminada). */
    fun progress(stage: EvenStage, settings: AppSettings, voiceLevel: Float): Int? = when (settings.nowBarStyle) {
        NowBarStyle.ETAPAS -> stage.stageProgress
        NowBarStyle.VOZ -> when (stage) {
            EvenStage.SPEAKING -> (15 + voiceLevel * 85).toInt().coerceIn(0, 100)
            EvenStage.THINKING -> null
            EvenStage.LISTENING -> 30
            EvenStage.ACTIVE -> 10
            EvenStage.WAKE -> 0
        }
        NowBarStyle.SIMPLE -> when (stage) {
            EvenStage.THINKING -> null
            EvenStage.WAKE -> 0
            else -> 100
        }
    }
}

/**
 * Vista previa de la Now Bar dentro de Ajustes (aproximada: Samsung dibuja la real).
 */
@Composable
fun NowBarPreview(settings: AppSettings, stage: EvenStage, sampleText: String, voiceLevel: Float = 0.6f) {
    val accent = settings.nowBarColor.color
    val progress = NowBar.progress(stage, settings, voiceLevel)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Chip de la barra de estado
        Row(
            Modifier
                .background(Color(0xFF1C1C1E), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(stage.icon), contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(NowBar.chipText(stage, settings), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }

        // Píldora de la Now Bar
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF1C1C1E), RoundedCornerShape(26.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .background(accent.copy(alpha = 0.18f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(stage.icon), contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(NowBar.title(stage), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        sampleText,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // Barra
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            ) {
                val radius = CornerRadius(size.height / 2, size.height / 2)
                drawRoundRect(color = accent.copy(alpha = 0.22f), cornerRadius = radius)
                val fraction = (progress ?: 45) / 100f
                drawRoundRect(color = accent, size = Size(size.width * fraction, size.height), cornerRadius = radius)
                if (settings.nowBarStyle == NowBarStyle.ETAPAS) {
                    listOf(0.25f, 0.5f, 0.75f).forEach { x ->
                        drawCircle(
                            color = if (fraction >= x) Color.White else Color.White.copy(alpha = 0.35f),
                            radius = size.height * 0.45f,
                            center = Offset(size.width * x, size.height / 2)
                        )
                    }
                }
            }
            if (settings.nowBarButtons) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Hablar", "Callar", "Terminar").forEach {
                        Text(
                            it,
                            color = accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .background(accent.copy(alpha = 0.14f), RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
        Text(
            "Vista previa aproximada: Samsung dibuja la Now Bar con su propio diseño.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
    }
}
