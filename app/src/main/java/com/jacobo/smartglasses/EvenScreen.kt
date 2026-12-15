package com.jacobo.smartglasses

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// APARTADO 1: Even
//   Arriba:  nombre, cambio rápido voz/texto y el círculo.
//   Centro:  el chat (tus preguntas a la derecha, Even a la izquierda).
//   Abajo:   los botones para hablar.
// ---------------------------------------------------------------------------

@Composable
fun EvenScreen(
    modifier: Modifier,
    settings: AppSettings,
    even: EvenEngine,
    onAskOnce: () -> Unit,
    onToggleConversation: () -> Unit,
    onSetVoice: (Boolean) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val conv = even.conv
    val listState = rememberLazyListState()

    // Lo que vas diciendo mientras hablas (aún no es un mensaje del chat).
    val liveTranscript = conv.partial.takeIf { conv.listening && it.isNotBlank() }

    // Baja el chat automáticamente cuando llega texto nuevo.
    val lastText = conv.messages.lastOrNull()?.text.orEmpty()
    LaunchedEffect(conv.messages.size, lastText.length, liveTranscript) {
        val count = conv.messages.size + if (liveTranscript != null) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1, scrollOffset = 100_000)
    }

    Column(modifier.fillMaxSize()) {

        // ----- Encabezado -----
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Even", color = c.onBackground, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    when (even.mode) {
                        EvenMode.WAKE -> "Esperando «Hola Even»"
                        EvenMode.CONVERSATION -> "En conversación"
                        EvenMode.ONE_SHOT -> "Una pregunta"
                        EvenMode.IDLE -> "En reposo"
                    },
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            // Cambio rápido voz / texto
            FilterChip(
                selected = settings.voiceMode,
                onClick = { onSetVoice(!settings.voiceMode) },
                label = { Text(if (settings.voiceMode) "🔊 Voz" else "💬 Texto") }
            )
            if (conv.messages.isNotEmpty()) {
                TextButton(onClick = { even.clear() }) { Text("Limpiar") }
            }
        }

        // ----- Círculo + estado -----
        Column(
            Modifier
                .fillMaxWidth()
                .clickable { even.interrupt() } // tocar el círculo lo calla
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            EvenOrb(
                color = c.primary,
                speaking = even.speaking,
                listening = conv.listening,
                thinking = conv.working,
                level = even.voiceLevel,
                size = if (conv.messages.isEmpty()) 200.dp else 120.dp
            )
            Text(
                conv.status,
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
        }

        // ----- Chat -----
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (conv.messages.isEmpty() && liveTranscript == null) {
                Text(
                    "Toca «Conversar» o di «Hola Even».\n\nPrueba: «¿Qué tiempo hace hoy?», «abre YouTube» o «pon una alarma a las 6».",
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp)
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(conv.messages, key = { it.id }) { message ->
                        ChatBubble(
                            text = message.text.ifBlank { "…" },
                            fromUser = message.fromUser
                        )
                    }
                    if (liveTranscript != null) {
                        item(key = "en-vivo") {
                            ChatBubble(text = "$liveTranscript…", fromUser = true, live = true)
                        }
                    }
                }
            }
        }

        // ----- Botones -----
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onToggleConversation,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = if (even.conversationActive)
                    ButtonDefaults.buttonColors(containerColor = c.error, contentColor = c.onError)
                else ButtonDefaults.buttonColors()
            ) {
                Text(
                    if (even.conversationActive) "⏹  Terminar conversación" else "🗣  Conversar",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onAskOnce, modifier = Modifier.weight(1f)) {
                    Text(if (even.mode == EvenMode.ONE_SHOT && conv.listening) "⏹ Parar" else "🎙 Una pregunta")
                }
                FilledTonalButton(onClick = { even.interrupt() }, modifier = Modifier.weight(1f)) {
                    Text("🔇 Callar")
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(text: String, fromUser: Boolean, live: Boolean = false) {
    val c = MaterialTheme.colorScheme
    val shape = if (fromUser)
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    else
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!fromUser) {
            // Mini círculo como "foto" de Even
            Surface(shape = RoundedCornerShape(50), color = c.primary, modifier = Modifier.size(10.dp)) {}
            Spacer(Modifier.width(6.dp))
        }
        Surface(
            shape = shape,
            color = if (fromUser) c.primary.copy(alpha = if (live) 0.10f else 0.18f) else c.surface,
            tonalElevation = if (fromUser) 0.dp else 1.dp,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Text(
                text,
                color = if (live) c.onSurfaceVariant else c.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = if (live) FontStyle.Italic else FontStyle.Normal,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}
