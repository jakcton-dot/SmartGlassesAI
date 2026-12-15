package com.jacobo.smartglasses

import android.app.NotificationManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.delay
import java.util.Locale

// ---------------------------------------------------------------------------
// APARTADO: Ajustes
//   Primero se ve un menú con categorías; cada una abre su propia pantalla.
// ---------------------------------------------------------------------------

private enum class SettingsSection(val icon: String, val title: String) {
    VOZ("🗣", "Voz de Even"),
    EVEN("✦", "Even y «Hola Even»"),
    NOW_BAR("🏝", "Now Bar"),
    CONTROL("📱", "Control del celular"),
    MENSAJES("💬", "Mensajes y notificaciones"),
    GAFAS("👓", "Vista de gafas"),
    APARIENCIA("🎨", "Apariencia"),
    DISPOSITIVOS("🔗", "Dispositivos")
}

@Composable
fun SettingsScreen(
    modifier: Modifier,
    settings: AppSettings,
    even: EvenEngine,
    onOpenLiveUpdateSettings: () -> Unit,
    onSetVoice: (Boolean) -> Unit,
    onSetWakeWord: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    pairedBluetooth: () -> String
) {
    val context = LocalContext.current
    var sectionName by rememberSaveable { mutableStateOf<String?>(null) }
    val section = sectionName?.let { name -> SettingsSection.entries.firstOrNull { it.name == name } }

    // Botón "atrás" del celular: vuelve al menú de Ajustes.
    BackHandler(enabled = section != null) { sectionName = null }

    // Estados del sistema que se revisan cada poco.
    var accessibilityOn by remember { mutableStateOf(PhoneActions.isAccessibilityEnabled(context)) }
    fun liveUpdatesAllowed(): Boolean? =
        if (Build.VERSION.SDK_INT >= 36) context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications() else null
    var liveAllowed by remember { mutableStateOf(liveUpdatesAllowed()) }
    LaunchedEffect(Unit) {
        while (true) {
            accessibilityOn = PhoneActions.isAccessibilityEnabled(context)
            liveAllowed = liveUpdatesAllowed()
            delay(1500)
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (section == null) {
            Text("Ajustes", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            SettingsMenu(
                settings = settings,
                even = even,
                accessibilityOn = accessibilityOn,
                onOpen = { sectionName = it.name }
            )
            Text(
                "SmartGlasses AI · Prototipo 1 · Even",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { sectionName = null }) { Text("‹ Ajustes") }
            }
            Text(
                "${section.icon}  ${section.title}",
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            when (section) {
                SettingsSection.VOZ -> VoiceSettings(settings, even, onSetVoice)
                SettingsSection.EVEN -> EvenSettings(settings, even, onSetWakeWord)
                SettingsSection.NOW_BAR -> NowBarSettings(settings, liveAllowed, onOpenLiveUpdateSettings)
                SettingsSection.CONTROL -> ControlSettings(accessibilityOn, onOpenAccessibilitySettings)
                SettingsSection.MENSAJES -> MessagesSettings(settings, even, onOpenNotificationSettings)
                SettingsSection.GAFAS -> GlassesSettings(settings)
                SettingsSection.APARIENCIA -> AppearanceSettings(settings)
                SettingsSection.DISPOSITIVOS -> DevicesSettings(pairedBluetooth)
            }
        }
    }
}

// ----- Menú principal -----

@Composable
private fun SettingsMenu(
    settings: AppSettings,
    even: EvenEngine,
    accessibilityOn: Boolean,
    onOpen: (SettingsSection) -> Unit
) {
    fun summary(section: SettingsSection): String = when (section) {
        SettingsSection.VOZ -> (if (settings.voiceEngine == VoiceEngine.GEMINI) "Gemini · ${settings.geminiVoice.label}" else "Voz del celular") +
            " · " + (if (settings.voiceMode) "Voz + texto" else "Solo texto") +
            (if (settings.naturalSpeech) " · natural" else "")
        SettingsSection.EVEN -> (if (settings.wakeWordEnabled) "«Hola Even» activado" else "«Hola Even» apagado") +
            (if (settings.fastMode) " · respuestas rápidas" else "")
        SettingsSection.NOW_BAR -> if (!settings.liveStatusChip) "Apagada"
        else "${settings.nowBarStyle.label} · ${settings.nowBarColor.label}"
        SettingsSection.CONTROL -> if (accessibilityOn) "Accesibilidad activada" else "Falta activar Accesibilidad"
        SettingsSection.MENSAJES -> if (settings.allowAiNotifications) "Even puede leer y responder mensajes" else "Even no lee tus mensajes"
        SettingsSection.GAFAS -> "Texto ${settings.hudColor.label.lowercase()} · ${settings.hudPosition.label.lowercase()}"
        SettingsSection.APARIENCIA -> "${settings.themeMode.label} · ${settings.accent.label}"
        SettingsSection.DISPOSITIVOS -> "Bluetooth"
    }

    val groups = listOf(
        "Even" to listOf(SettingsSection.VOZ, SettingsSection.EVEN, SettingsSection.NOW_BAR),
        "Celular" to listOf(SettingsSection.CONTROL, SettingsSection.MENSAJES, SettingsSection.DISPOSITIVOS),
        "Pantalla" to listOf(SettingsSection.GAFAS, SettingsSection.APARIENCIA)
    )
    val c = MaterialTheme.colorScheme
    groups.forEach { (groupTitle, sections) ->
        Text(groupTitle.uppercase(), color = c.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Card(
            colors = CardDefaults.cardColors(containerColor = c.surface),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, c.outlineVariant)
        ) {
            sections.forEachIndexed { i, section ->
                if (i > 0) HorizontalDivider(color = c.outlineVariant, modifier = Modifier.padding(start = 64.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(section) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(c.primary.copy(alpha = 0.14f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) { Text(section.icon) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(section.title, color = c.onSurface, style = MaterialTheme.typography.titleSmall)
                        Text(summary(section), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("›", color = c.onSurfaceVariant, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
    // Indicador rápido de estado
    if (even.wakeActive) {
        Text("● Even está esperando «Hola Even».", color = c.primary, style = MaterialTheme.typography.bodySmall)
    }
}

// ----- Voz -----

@Composable
private fun VoiceSettings(settings: AppSettings, even: EvenEngine, onSetVoice: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    var voices by remember { mutableStateOf(even.spanishVoices()) }
    LaunchedEffect(Unit) {
        while (voices.isEmpty()) {
            delay(1000)
            voices = even.spanishVoices()
        }
    }
    var showAllVoices by remember { mutableStateOf(false) }
    val usingGemini = settings.voiceEngine == VoiceEngine.GEMINI

    // Atajo: estilo de IA serena
    SectionCard("ESTILO RÁPIDO") {
        Hint("Una voz femenina de IA, serena, clara y pausada, con un toque digital. Inspirada en las asistentes de IA de las películas.")
        FilledTonalButton(
            onClick = {
                settings.voiceEngine = VoiceEngine.GEMINI
                settings.geminiVoice = GeminiVoiceOption.DESPINA
                settings.voiceStyle = VoiceStylePreset.IA_SERENA
                settings.aiVoiceEffect = true
                settings.naturalSpeech = true
                even.previewVoice()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("✨  Usar estilo E.D.I.T.H.") }
    }

    SectionCard("MOTOR DE VOZ") {
        VoiceEngine.entries.forEach { engine ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { settings.voiceEngine = engine },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = settings.voiceEngine == engine, onClick = { settings.voiceEngine = engine })
                Column {
                    Text(engine.label, color = c.onSurface)
                    Text(engine.description, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    SectionCard("RESPUESTAS") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = settings.voiceMode, onClick = { onSetVoice(true) }, label = { Text("🔊 Voz + texto") })
            FilterChip(selected = !settings.voiceMode, onClick = { onSetVoice(false) }, label = { Text("💬 Solo texto") })
        }
        SettingSwitch(
            title = "Hablar de forma más natural",
            description = "Lee la respuesta completa de una vez, con entonación más fluida. Empieza a hablar un poco después.",
            checked = settings.naturalSpeech,
            onChange = { settings.naturalSpeech = it }
        )
        if (!usingGemini) {
            Text("Velocidad: " + String.format(Locale.getDefault(), "%.2fx", settings.speechRate), color = c.onSurface)
            Slider(
                value = settings.speechRate,
                onValueChange = { settings.speechRate = (it * 20).toInt() / 20f },
                onValueChangeFinished = { even.applyVoiceSettings() },
                valueRange = 0.75f..1.25f,
                steps = 9
            )
        }
    }

    if (usingGemini) {
        SectionCard("VOZ DE GEMINI") {
            Text("Estilo", color = c.onSurface)
            VoiceStylePreset.entries.forEach { preset ->
                VoiceRow(label = preset.label, selected = settings.voiceStyle == preset, onClick = { settings.voiceStyle = preset })
            }
            HorizontalDivider(color = c.outlineVariant)
            Text("Voz", color = c.onSurface)
            GeminiVoiceOption.entries.forEach { v ->
                VoiceRow(
                    label = "${v.label} · ${v.description}",
                    selected = settings.geminiVoice == v,
                    onClick = { settings.geminiVoice = v }
                )
            }
            HorizontalDivider(color = c.outlineVariant)
            SettingSwitch(
                title = "Sonido de IA",
                description = "Voz un poco más nítida, tipo auricular, con un eco muy suave.",
                checked = settings.aiVoiceEffect,
                onChange = { settings.aiVoiceEffect = it }
            )
            FilledTonalButton(onClick = { even.previewVoice() }, modifier = Modifier.fillMaxWidth()) { Text("▶  Probar voz") }
            Hint("Si no hay internet o se acaba el límite gratuito, Even usa la voz del celular automáticamente.")
        }
    }

    if (!usingGemini) SectionCard("VOZ DEL CELULAR") {
        VoiceRow(
            label = "Automática (la mejor de tu celular)",
            selected = settings.ttsVoiceName.isBlank(),
            onClick = {
                settings.ttsVoiceName = ""
                even.applyVoiceSettings()
            }
        )
        (if (showAllVoices) voices else voices.take(6)).forEach { voice ->
            VoiceRow(
                label = voice.label,
                selected = settings.ttsVoiceName == voice.name,
                onClick = {
                    settings.ttsVoiceName = voice.name
                    even.applyVoiceSettings()
                }
            )
        }
        if (voices.size > 6) {
            TextButton(onClick = { showAllVoices = !showAllVoices }) {
                Text(if (showAllVoices) "Ver menos voces" else "Ver todas las voces (${voices.size})")
            }
        }
        if (voices.isEmpty()) Text("Cargando voces…", color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        FilledTonalButton(onClick = { even.previewVoice() }, modifier = Modifier.fillMaxWidth()) { Text("▶  Probar voz") }
        Hint("Las voces «con internet» suelen sonar más naturales. Para instalar más: Ajustes del celular → Sistema → Idiomas → Salida de texto a voz.")
    }
}

// ----- Even -----

@Composable
private fun EvenSettings(settings: AppSettings, even: EvenEngine, onSetWakeWord: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    SectionCard("«HOLA EVEN»") {
        SettingSwitch(
            title = "Activar con la voz",
            description = "Di «Hola Even» (o «Hola Even, abre YouTube») aunque la app esté cerrada. No pausa tu música.",
            checked = settings.wakeWordEnabled,
            onChange = onSetWakeWord
        )
        if (settings.wakeWordEnabled) {
            val wake = even.wake
            when (wake.modelState) {
                WakeWordDetector.ModelState.DOWNLOADING -> {
                    Hint("Descargando el detector de voz (solo la primera vez)… ${(wake.downloadProgress * 100).toInt()} %")
                    LinearProgressIndicator(progress = { wake.downloadProgress }, modifier = Modifier.fillMaxWidth())
                }
                WakeWordDetector.ModelState.ERROR -> Text(
                    "No se pudo descargar el detector de voz. Revisa tu internet y vuelve a activar el interruptor.",
                    color = c.error, style = MaterialTheme.typography.bodySmall
                )
                else -> Text(
                    if (wake.running) "● Esperando que digas su nombre." else "Even se pone a esperar cuando terminas de hablar con él.",
                    color = c.primary, style = MaterialTheme.typography.bodySmall
                )
            }
            if (wake.lastHeard.isNotBlank()) Hint("Lo último que oyó: «${wake.lastHeard}»")
        }
    }
    SectionCard("RESPUESTAS") {
        SettingSwitch(
            title = "⚡ Respuestas rápidas",
            description = "Cortas y directas. Desactívalo si quieres explicaciones largas.",
            checked = settings.fastMode,
            onChange = { settings.fastMode = it }
        )
        SettingSwitch(
            title = "Traducir en lugar de responder",
            description = "Lo que digas se traduce al idioma que elijas.",
            checked = settings.translateMode,
            onChange = { settings.translateMode = it }
        )
        if (settings.translateMode) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("inglés", "español", "francés").forEach { lang ->
                    FilterChip(
                        selected = settings.translateLanguage == lang,
                        onClick = { settings.translateLanguage = lang },
                        label = { Text(lang) }
                    )
                }
            }
        }
    }
}

// ----- Now Bar -----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowBarSettings(settings: AppSettings, liveAllowed: Boolean?, onOpenLiveUpdateSettings: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var previewStage by rememberSaveable { mutableStateOf(EvenStage.LISTENING.name) }
    val stage = EvenStage.valueOf(previewStage)

    SectionCard("VISTA PREVIA") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(EvenStage.WAKE, EvenStage.LISTENING, EvenStage.THINKING, EvenStage.SPEAKING).forEach { s ->
                FilterChip(selected = stage == s, onClick = { previewStage = s.name }, label = { Text(s.title) })
            }
        }
        val sample = when {
            !settings.nowBarShowMessage -> when (stage) {
                EvenStage.WAKE -> "Di «Hola Even» para hablarle"
                EvenStage.LISTENING -> "Habla cuando quieras"
                EvenStage.THINKING -> "Preparando la respuesta…"
                else -> "Toca para abrir Even"
            }
            stage == EvenStage.SPEAKING -> "Mañana va a estar soleado, con 26 grados."
            stage == EvenStage.WAKE -> "Di «Hola Even» para hablarle"
            else -> "¿Qué tiempo va a hacer mañana?"
        }
        NowBarPreview(settings = settings, stage = stage, sampleText = sample)
    }

    SectionCard("MOSTRAR") {
        SettingSwitch(
            title = "Mostrar a Even en la Now Bar",
            description = "Chip arriba a la izquierda y píldora en la Now Bar. Necesita Android 16 / One UI 8 o más nuevo.",
            checked = settings.liveStatusChip,
            onChange = { settings.liveStatusChip = it }
        )
        when (liveAllowed) {
            null -> Hint("Tu Android es anterior a la versión 16: Even se verá como notificación normal.")
            false -> {
                Hint("Android tiene desactivadas las actualizaciones en vivo para esta app.")
                OutlinedButton(onClick = onOpenLiveUpdateSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Permitir actualizaciones en vivo")
                }
            }
            true -> Text("● Android lo permite.", color = c.primary, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (settings.liveStatusChip) {
        SectionCard("DISEÑO") {
            Text("Estilo", color = c.onSurface)
            NowBarStyle.entries.forEach { style ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { settings.nowBarStyle = style },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = settings.nowBarStyle == style, onClick = { settings.nowBarStyle = style })
                    Column {
                        Text(style.label, color = c.onSurface)
                        Text(style.description, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            HorizontalDivider(color = c.outlineVariant)
            Text("Color", color = c.onSurface)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NowBarColor.entries.forEach { color ->
                    val selected = settings.nowBarColor == color
                    Box(
                        Modifier
                            .size(36.dp)
                            .border(if (selected) 3.dp else 0.dp, if (selected) c.onSurface else Color.Transparent, CircleShape)
                            .padding(4.dp)
                            .background(color.color, CircleShape)
                            .clickable { settings.nowBarColor = color }
                    )
                }
            }
            Hint(settings.nowBarColor.label)

            HorizontalDivider(color = c.outlineVariant)
            Text("Texto del chip (arriba a la izquierda)", color = c.onSurface)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NowBarChip.entries.forEach { chip ->
                    FilterChip(
                        selected = settings.nowBarChip == chip,
                        onClick = { settings.nowBarChip = chip },
                        label = { Text(NowBar.chipText(stage, chip)) }
                    )
                }
            }

            HorizontalDivider(color = c.outlineVariant)
            SettingSwitch(
                title = "Mostrar la conversación",
                description = "La Now Bar muestra lo último que dijiste o respondió Even. Apágalo si prefieres privacidad.",
                checked = settings.nowBarShowMessage,
                onChange = { settings.nowBarShowMessage = it }
            )
            SettingSwitch(
                title = "Botones",
                description = "«Hablar», «Callar» y «Terminar» directamente en la Now Bar.",
                checked = settings.nowBarButtons,
                onChange = { settings.nowBarButtons = it }
            )
        }
    }

    SectionCard("SAMSUNG") {
        Hint(
            "Si Even sale como notificación normal y no en la Now Bar: Ajustes → Opciones de desarrollador → activa " +
                "«Notificaciones en vivo para todas las apps». Para ver las Opciones de desarrollador: Ajustes → Acerca del teléfono → " +
                "Información de software → toca 7 veces «Número de compilación»."
        )
    }
}

// ----- Control del celular -----

@Composable
private fun ControlSettings(accessibilityOn: Boolean, onOpenAccessibilitySettings: () -> Unit) {
    val c = MaterialTheme.colorScheme
    SectionCard("ACCESIBILIDAD") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(10.dp)
                    .background(if (accessibilityOn) Color(0xFF3DDC84) else Color(0xFFFFB74D), CircleShape)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (accessibilityOn) "Activada: Even puede ir al inicio, atrás y abrir apps con la app cerrada."
                else "Desactivada: Even solo puede abrir apps mientras la app está abierta.",
                color = c.onSurface,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        if (!accessibilityOn) {
            OutlinedButton(onClick = onOpenAccessibilitySettings, modifier = Modifier.fillMaxWidth()) { Text("Abrir Accesibilidad") }
            Hint("Busca «Apps instaladas» (o «Servicios descargados») → Even (SmartGlasses AI) → actívalo.")
        }
    }
    SectionCard("QUÉ LE PUEDES PEDIR") {
        listOf(
            "«Abre WhatsApp», «atrás», «ve al inicio», «cierra esto»" to "Al instante, sin respuesta.",
            "«Busca recetas de arepas», «pon un video de gatos en YouTube»" to "Google y YouTube.",
            "«Llévame al estadio»" to "Google Maps.",
            "«Sube el volumen», «prende la linterna»" to "Al instante.",
            "«Pon una alarma a las 6», «temporizador de 10 minutos»" to "App de reloj."
        ).forEach { (example, note) ->
            Column {
                Text(example, color = c.onSurface, style = MaterialTheme.typography.bodyMedium)
                Text(note, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ----- Mensajes y notificaciones -----

@Composable
private fun MessagesSettings(settings: AppSettings, even: EvenEngine, onOpenNotificationSettings: () -> Unit) {
    SectionCard("PERMISOS") {
        SettingSwitch(
            title = "Permitir que Gemini lea mis mensajes",
            description = "Necesario para que Even lea y responda mensajes de Snapchat, WhatsApp, Instagram… " +
                "El texto de tus notificaciones se envía a Gemini cuando le preguntas por ellas.",
            checked = settings.allowAiNotifications,
            onChange = { settings.allowAiNotifications = it }
        )
        OutlinedButton(onClick = onOpenNotificationSettings, modifier = Modifier.fillMaxWidth()) {
            Text("Permitir acceso a notificaciones")
        }
    }
    SectionCard("USAR") {
        Hint("Pídele: «¿Quién me escribió por Snapchat?» o «Respóndele a Sofía que ya voy». Even te pregunta «¿Lo envío?» antes de mandarlo.")
        Hint("Solo puede responder chats que te llegaron como notificación; no puede iniciar chats nuevos.")
        OutlinedButton(onClick = { even.summarizeNotifications() }, modifier = Modifier.fillMaxWidth()) {
            Text("Resumir mis notificaciones ahora")
        }
    }
}

// ----- Vista de gafas -----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlassesSettings(settings: AppSettings) {
    val c = MaterialTheme.colorScheme
    SectionCard("TEXTO DE LAS GAFAS") {
        Text("Tamaño", color = c.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudSize.entries.forEach { size ->
                FilterChip(selected = settings.hudSize == size, onClick = { settings.hudSize = size }, label = { Text(size.label) })
            }
        }
        Text("Posición", color = c.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudPosition.entries.forEach { pos ->
                FilterChip(selected = settings.hudPosition == pos, onClick = { settings.hudPosition = pos }, label = { Text(pos.label) })
            }
        }
        Text("Color", color = c.onSurface)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudColor.entries.forEach { hud ->
                FilterChip(
                    selected = settings.hudColor == hud,
                    onClick = { settings.hudColor = hud },
                    label = { ColorLabel(hud.color, hud.label) }
                )
            }
        }
    }
}

// ----- Apariencia -----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettings(settings: AppSettings) {
    val c = MaterialTheme.colorScheme
    SectionCard("TEMA") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(selected = settings.themeMode == mode, onClick = { settings.themeMode = mode }, label = { Text(mode.label) })
            }
        }
    }
    SectionCard("COLOR DE LA APP") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccentColor.entries.forEach { accent ->
                FilterChip(
                    selected = settings.accent == accent,
                    onClick = { settings.accent = accent },
                    label = { ColorLabel(if (c.background.luminanceIsDark()) accent.onDark else accent.onLight, accent.label) }
                )
            }
        }
    }
}

// ----- Dispositivos -----

@Composable
private fun DevicesSettings(pairedBluetooth: () -> String) {
    var bluetoothInfo by remember { mutableStateOf("Pulsa Consultar para ver los dispositivos vinculados.") }
    SectionCard("BLUETOOTH") {
        Text(bluetoothInfo, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { bluetoothInfo = pairedBluetooth() }, modifier = Modifier.fillMaxWidth()) {
            Text("Consultar dispositivos vinculados")
        }
        Hint("P1 detecta dispositivos vinculados, pero todavía no transmite datos a gafas físicas.")
    }
}

// ----- Piezas -----

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun VoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ColorLabel(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(12.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}
