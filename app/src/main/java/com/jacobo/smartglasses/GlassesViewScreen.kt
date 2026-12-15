package com.jacobo.smartglasses

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------
// APARTADO 2: Vista de gafas
// Abre la cámara trasera y dibuja encima el texto tal como se vería en
// unas gafas con pantalla (texto brillante y semitransparente sobre el mundo).
// ---------------------------------------------------------------------------

@Composable
fun GlassesViewScreen(
    modifier: Modifier,
    settings: AppSettings,
    even: EvenEngine,
    lifecycleOwner: LifecycleOwner,
    onAskOnce: () -> Unit,
    onToggleConversation: () -> Unit,
    onSetVoice: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val conv = even.conv
    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCamera = granted
    }
    LaunchedEffect(Unit) {
        if (!hasCamera) cameraPermission.launch(Manifest.permission.CAMERA)
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (hasCamera) {
            CameraPreview(lifecycleOwner = lifecycleOwner, modifier = Modifier.fillMaxSize())
        } else {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Para simular las gafas necesito usar la cámara.", color = Color.White)
                Button(onClick = { cameraPermission.launch(Manifest.permission.CAMERA) }) {
                    Text("Permitir cámara")
                }
            }
        }

        // Texto "proyectado" por las gafas
        val hudAlignment = when (settings.hudPosition) {
            HudPosition.ARRIBA -> Alignment.TopCenter
            HudPosition.CENTRO -> Alignment.Center
            HudPosition.ABAJO -> Alignment.BottomCenter
        }
        val hudPadding = when (settings.hudPosition) {
            HudPosition.ARRIBA -> Modifier
                .statusBarsPadding()
                .padding(top = 28.dp)
            HudPosition.CENTRO -> Modifier.padding(bottom = 80.dp)
            HudPosition.ABAJO -> Modifier.padding(bottom = 140.dp)
        }
        GlassesHud(
            settings = settings,
            even = even,
            modifier = Modifier
                .align(hudAlignment)
                .then(hudPadding)
        )

        // Controles
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // El estilo del texto (tamaño, posición, color) está en Ajustes.
            CameraChip(
                text = if (settings.voiceMode) "🔊 Voz + texto" else "💬 Solo texto",
                selected = settings.voiceMode,
                accent = settings.hudColor.color,
                onClick = { onSetVoice(!settings.voiceMode) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onAskOnce,
                    enabled = !even.conversationActive,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = settings.hudColor.color,
                        contentColor = Color.Black
                    )
                ) {
                    Text(
                        if (even.mode == EvenMode.ONE_SHOT && conv.listening) "⏹ Parar" else "🎙 Preguntar",
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = onToggleConversation,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (even.conversationActive) Color(0xFFFF6B6B) else Color.White,
                        contentColor = Color.Black
                    )
                ) {
                    Text(
                        if (even.conversationActive) "⏹ Terminar" else "🗣 Conversar",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/** El "cristal" de las gafas con el texto brillante. */
@Composable
fun GlassesHud(settings: AppSettings, even: EvenEngine, modifier: Modifier = Modifier) {
    val conv = even.conv
    val hud = settings.hudColor.color
    val glow = Shadow(color = hud.copy(alpha = 0.9f), blurRadius = 14f)
    val bodySize = settings.hudSize.body

    var clock by remember { mutableStateOf(currentTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = currentTime()
            delay(15_000)
        }
    }

    // Las gafas tienen poco espacio: si la respuesta es larga, se ve el final
    // (lo más reciente), igual que un subtítulo que avanza.
    val shownAnswer = conv.answer.let { text ->
        if (text.length <= 240) text
        else "…" + text.takeLast(240).substringAfter(' ')
    }

    Column(
        modifier
            .fillMaxWidth(0.88f)
            .background(Color.Black.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
            .border(1.dp, hud.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Mini círculo de Even: se mueve con su voz.
            EvenOrb(
                color = hud,
                speaking = even.speaking,
                listening = conv.listening,
                thinking = conv.working,
                level = even.voiceLevel,
                size = 28.dp
            )
            Spacer(Modifier.width(6.dp))
            Text(
                when {
                    even.conversationActive -> "EVEN · EN CONVERSACIÓN"
                    even.mode == EvenMode.WAKE -> "EVEN · DI «HOLA EVEN»"
                    else -> "EVEN"
                },
                style = TextStyle(color = hud, fontSize = 11.sp, fontWeight = FontWeight.Bold, shadow = glow)
            )
            Spacer(Modifier.weight(1f))
            Text(clock, style = TextStyle(color = hud, fontSize = 11.sp, shadow = glow))
        }
        if (conv.question.isNotBlank()) {
            Text(
                "› ${conv.question}",
                style = TextStyle(color = hud.copy(alpha = 0.7f), fontSize = (bodySize.value - 3).sp, shadow = glow),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            shownAnswer.ifBlank { "…" },
            style = TextStyle(
                color = hud,
                fontSize = bodySize,
                lineHeight = (bodySize.value * 1.3f).sp,
                fontWeight = FontWeight.Medium,
                shadow = glow
            )
        )
        Text(
            conv.status,
            style = TextStyle(color = hud.copy(alpha = 0.6f), fontSize = 11.sp, shadow = glow)
        )
    }
}

@Composable
private fun CameraChip(
    text: String,
    selected: Boolean,
    accent: Color,
    dot: Color? = null,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dot != null) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(dot, CircleShape)
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(text)
            }
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Black.copy(alpha = 0.45f),
            labelColor = Color.White,
            selectedContainerColor = accent.copy(alpha = 0.35f),
            selectedLabelColor = Color.White
        )
    )
}


/** Vista de la cámara trasera usando CameraX. */
@Composable
fun CameraPreview(lifecycleOwner: LifecycleOwner, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }

    DisposableEffect(lifecycleOwner) {
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            } catch (e: Exception) {
                Log.e("SmartGlassesAI", "No se pudo abrir la cámara", e)
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            disposed = true
            provider?.unbindAll()
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

private fun currentTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
