package com.jacobo.smartglasses

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner

/**
 * Estructura de la app: cuatro pestañas abajo.
 *  - Even: hablar con el asistente (chat).
 *  - Tareas: deberes y pendientes (Even también puede agregarlas y tacharlas).
 *  - Gafas: cámara con el texto de las gafas.
 *  - Ajustes: TODAS las opciones en un solo lugar.
 */
@Composable
fun SmartGlassesApp(
    settings: AppSettings,
    even: EvenEngine,
    lifecycleOwner: LifecycleOwner,
    openNotificationSettings: () -> Unit,
    openAccessibilitySettings: () -> Unit,
    pairedBluetooth: () -> String
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }

    fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    // Qué hacer cuando el usuario conceda el micrófono.
    var afterMicGranted by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) afterMicGranted?.invoke() else even.conv.status = "Sin permiso de micrófono."
        afterMicGranted = null
    }

    fun withMic(action: () -> Unit) {
        if (hasMic()) action() else {
            afterMicGranted = action
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // «Hola Even»: necesita micrófono y (en Android 13+) permiso de notificaciones.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Aunque lo nieguen, el servicio funciona (solo no se ve la notificación).
        settings.wakeWordEnabled = true
        EvenListenerService.start(context)
    }

    fun setWakeWord(on: Boolean) {
        if (!on) {
            settings.wakeWordEnabled = false
            even.disableWake()
            even.releaseServiceIfIdle() // si estás conversando, el servicio sigue hasta que termines
            return
        }
        withMic {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                settings.wakeWordEnabled = true
                EvenListenerService.start(context)
            }
        }
    }

    // Permiso de notificaciones (Android 13+): sin él no se ve el estado de Even arriba.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun setVoiceMode(on: Boolean) {
        settings.voiceMode = on
        even.onVoiceModeChanged(on)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Text("✦") },
                    label = { Text("Even") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Text("☑") },
                    label = { Text("Tareas") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Text("👓") },
                    label = { Text("Gafas") }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Text("⚙") },
                    label = { Text("Ajustes") }
                )
            }
        }
    ) { padding ->
        when (tab) {
            0 -> EvenScreen(
                modifier = Modifier.padding(padding),
                settings = settings,
                even = even,
                onAskOnce = { withMic { even.askOnce() } },
                onToggleConversation = { withMic { even.toggleConversation() } },
                onSetVoice = { setVoiceMode(it) }
            )

            1 -> TasksScreen(
                modifier = Modifier.padding(padding),
                even = even
            )

            2 -> GlassesViewScreen(
                // La cámara ocupa toda la pantalla; solo se respeta la barra de abajo.
                modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
                settings = settings,
                even = even,
                lifecycleOwner = lifecycleOwner,
                onAskOnce = { withMic { even.askOnce() } },
                onToggleConversation = { withMic { even.toggleConversation() } },
                onSetVoice = { setVoiceMode(it) }
            )

            else -> SettingsScreen(
                modifier = Modifier.padding(padding),
                settings = settings,
                even = even,
                onOpenLiveUpdateSettings = {
                    if (Build.VERSION.SDK_INT >= 36) {
                        try {
                            context.startActivity(
                                android.content.Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                            )
                        } catch (_: Exception) {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                            )
                        }
                    }
                },
                onSetVoice = { setVoiceMode(it) },
                onSetWakeWord = { setWakeWord(it) },
                onOpenNotificationSettings = openNotificationSettings,
                onOpenAccessibilitySettings = openAccessibilitySettings,
                pairedBluetooth = pairedBluetooth
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Piezas que comparten las pantallas
// ---------------------------------------------------------------------------

@Composable
fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = c.surface),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, c.outlineVariant)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, color = c.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.onSurface)
            Text(description, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** true si el color es oscuro (para elegir el tono correcto del punto de color). */
fun Color.luminanceIsDark(): Boolean =
    (0.299f * red + 0.587f * green + 0.114f * blue) < 0.5f
