
package com.jacobo.smartglasses

import com.google.firebase.ai.type.content
import com.google.firebase.Firebase
import com.google.firebase.initialize
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import android.Manifest
import android.app.NotificationManager
import android.app.Notification
import android.text.format.DateFormat
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.material3.FilterChip
import android.bluetooth.BluetoothManager
import android.os.Build
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.firebase.appcheck.appCheck
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Firebase.initialize(context = this)
        tts = TextToSpeech(this) { code ->
            if (code == TextToSpeech.SUCCESS) tts?.language = Locale.forLanguageTag("es-CO")
        }

        Firebase.appCheck.installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance()
        )

        val model = Firebase.ai(
            backend = GenerativeBackend.googleAI()
        ).generativeModel(
            modelName = "gemini-3.5-flash-lite",
            systemInstruction = content {
                text("""
            Eres SmartGlasses AI.
            Responde de forma clara, natural y concisa.
            No uses Markdown.
            Responde en el idioma del usuario.
            Si pide detalles, explica con profundidad.
        """.trimIndent())
            }
        )


        setContent {
            MaterialTheme {
                SmartGlassesScreen(
                    readNotifications = { readRecentNotifications() },
                    openNotificationSettings = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                    pairedBluetooth = { pairedDevices() },
                    hasPermission = {
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    },
                    requestPermission = {
                        permissionLauncher.launch(
                            Manifest.permission.RECORD_AUDIO
                        )
                    },
                    listen = { onResult, onError, onStatus ->
                        startListening(onResult, onError, onStatus)
                    }, speak = { response ->
                        tts?.speak(response, TextToSpeech.QUEUE_FLUSH, null, "smartglasses_answer")
                    }, generateAnswer = { prompt ->
                        model.generateContent(
                            "Answer clearly and concisely in the same language as this question: $prompt"
                        ).text ?: "Gemini no devolvió una respuesta."
                    },
                )
            }
        }
    }

    private fun readRecentNotifications(): String {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.isNotificationListenerAccessGranted(ComponentName(this, GlassesNotificationListener::class.java))) {
            return "No tengo permiso para leer notificaciones. Pulsa Permitir acceso a notificaciones."
        }
        val listener = GlassesNotificationListener.instance
        if (listener == null) return "El servicio de notificaciones todavía no está conectado. Revisa el permiso y vuelve a abrir la aplicación."
        return listener.notificationSummary()
    }

    private fun pairedDevices(): String {
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            return "Concede el permiso Bluetooth en los ajustes de la aplicación para ver dispositivos vinculados."
        return try {
            val bluetooth = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val devices = bluetooth.adapter?.bondedDevices.orEmpty()
            if (devices.isEmpty()) "No hay dispositivos Bluetooth vinculados." else devices.joinToString("\n") { it.name ?: it.address }
        } catch (e: SecurityException) { "Falta el permiso Bluetooth." }
    }

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { }

    private fun startListening(
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onStatus: (String) -> Unit
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            onError("El reconocimiento de voz no está disponible.")
            return
        }

        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)

            recognizer?.setRecognitionListener(
                object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        onStatus("Escuchando...")
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        onStatus("Procesando voz...")
                    }

                    override fun onError(error: Int) {
                        onError("Error de reconocimiento: $error. Intenta otra vez.")
                    }

                    override fun onResults(results: Bundle?) {
                        val spokenText = results
                            ?.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION
                            )?.firstOrNull()

                        if (spokenText.isNullOrBlank()) {
                            onError("No se detectó ninguna frase.")
                        } else {
                            onResult(spokenText)
                        }
                    }

                    override fun onPartialResults(
                        partialResults: Bundle?
                    ) {}

                    override fun onEvent(
                        eventType: Int,
                        params: Bundle?
                    ) {}
                }
            )

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }

            recognizer?.startListening(intent)
        } catch (e: Exception) {
            onError("No se pudo iniciar el micrófono.")
        }
    }

    override fun onDestroy() {
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

data class GlassesNotice(val app: String, val title: String, val message: String, val timestamp: Long)

class GlassesNotificationListener : NotificationListenerService() {
    companion object {
        @Volatile var instance: GlassesNotificationListener? = null
            private set
    }

    private val history = LinkedHashMap<String, GlassesNotice>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        activeNotifications?.forEach { record(it) }
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) record(sbn)
    }

    private fun record(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val message = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && message.isBlank()) return
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) { sbn.packageName }
        synchronized(history) {
            history[sbn.key] = GlassesNotice(app, title.take(120), message.take(400), sbn.postTime)
            while (history.size > 50) history.remove(history.keys.first())
        }
    }

    fun notificationSummary(): String {
        val items = synchronized(history) { history.values.sortedByDescending { it.timestamp }.take(20) }
        if (items.isEmpty()) return "No hay notificaciones accesibles. Puede que aún no hayan llegado o que otras apps oculten su contenido."
        return items.joinToString("\n") {
            val time = DateFormat.format("dd/MM HH:mm", it.timestamp)
            "[$time] ${it.app}: ${it.title} — ${it.message}"
        }
    }
}

@Composable
fun SmartGlassesScreen(
    readNotifications: () -> String,
    openNotificationSettings: () -> Unit,
    pairedBluetooth: () -> String,
    hasPermission: () -> Boolean,
    requestPermission: () -> Unit,
    listen: (onResult: (String) -> Unit, onError: (String) -> Unit, onStatus: (String) -> Unit) -> Unit,
    speak: (String) -> Unit,
    generateAnswer: suspend (String) -> String
) {
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("Tu asistente está listo. Pulsa el micrófono para comenzar.") }
    var status by remember { mutableStateOf("En espera") }
    var voiceMode by remember { mutableStateOf(true) }
    var translateMode by remember { mutableStateOf(false) }
    var allowAiNotifications by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf("inglés") }
    var showPreview by remember { mutableStateOf(true) }
    var bluetoothInfo by remember { mutableStateOf("Pulsa Consultar para ver los dispositivos vinculados.") }
    val scope = rememberCoroutineScope()
    val navy = Color(0xFF091525)
    val panel = Color(0xFF14253A)
    val accent = Color(0xFF66E3D1)
    val muted = Color(0xFFB4C7D7)
    val white = Color(0xFFF1F7FF)

    Column(Modifier.fillMaxSize().background(navy).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("SMARTGLASSES / P1", color = accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text("Tu asistente, a tu manera.", color = white, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("PROTOTIPO 1  •  Android + Gemini", color = muted)

        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("ESTADO DEL ASISTENTE", color = accent, style = MaterialTheme.typography.labelMedium)
                Text(status, color = white, style = MaterialTheme.typography.titleMedium)
                Text("¿Cómo quieres recibir las respuestas?", color = muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = voiceMode, onClick = { voiceMode = true }, label = { Text("Voz + texto") })
                    FilterChip(selected = !voiceMode, onClick = { voiceMode = false }, label = { Text("Solo texto") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Traducir en lugar de responder", modifier = Modifier.weight(1f), color = white)
                    Switch(checked = translateMode, onCheckedChange = { translateMode = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Permitir que Gemini analice notificaciones", modifier = Modifier.weight(1f), color = white)
                    Switch(checked = allowAiNotifications, onCheckedChange = { allowAiNotifications = it })
                }
                Text("Si activas esta opción, se enviarán a Gemini los textos de notificaciones accesibles cuando preguntes por ellas.", color = muted, style = MaterialTheme.typography.bodySmall)
                if (translateMode) {
                    Text("Idioma de destino", color = muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("inglés", "español", "francés").forEach { lang ->
                            FilterChip(selected = language == lang, onClick = { language = lang }, label = { Text(lang) })
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("CONVERSACIÓN", color = accent, style = MaterialTheme.typography.labelMedium)
                Text("Tú", color = muted)
                Text(question.ifBlank { "Aún no hay una pregunta." }, color = white)
                HorizontalDivider(color = Color(0xFF30445A))
                Text("Asistente", color = muted)
                Text(answer, color = white, style = MaterialTheme.typography.bodyLarge)
                Button(onClick = {
                    if (!hasPermission()) {
                        requestPermission()
                        status = "Autoriza el micrófono y vuelve a pulsar."
                    } else {
                        listen({ recognized ->
                            question = recognized
                            status = "Procesando..."
                            val normalized = recognized.lowercase(Locale.ROOT)
                            val asksNotifications = listOf(
                                "mensaje", "notificaci", "whatsapp", "snapchat", "correo", "gmail",
                                "me escrib", "me lleg", "quién me", "quien me", "bandeja"
                            ).any { normalized.contains(it) }
                            if (asksNotifications) {
                                val notifications = readNotifications()
                                if (allowAiNotifications && notifications.startsWith("[")) {
                                    scope.launch {
                                        try {
                                            answer = generateAnswer(
                                                "Responde esta pregunta usando SOLO las notificaciones proporcionadas. " +
                                                        "Si no hay información suficiente, dilo; no inventes mensajes. " +
                                                        "Pregunta: $recognized\nNotificaciones:\n$notifications"
                                            )
                                            status = "Notificaciones analizadas"
                                            if (voiceMode) speak(answer)
                                        } catch (e: Exception) {
                                            Log.e("SmartGlassesAI", "Error al analizar notificaciones", e)
                                            answer = "No pude analizarlas con Gemini. Notificaciones disponibles:\n$notifications"
                                            status = "Error de análisis"
                                        }
                                    }
                                } else {
                                    answer = notifications + if (notifications.startsWith("[") && !allowAiNotifications)
                                        "\n\nPara hacer preguntas específicas sobre estos mensajes, activa 'Permitir que Gemini analice notificaciones'." else ""
                                    status = "Notificaciones consultadas"
                                    if (voiceMode) speak(answer)
                                }
                            } else {
                                scope.launch {
                                    try {
                                        answer = generateAnswer(if (translateMode)
                                            "Traduce exclusivamente al $language el siguiente texto, sin explicaciones: $recognized"
                                        else recognized)
                                        status = "Respuesta recibida"
                                        if (voiceMode) speak(answer)
                                    } catch (e: Exception) {
                                        Log.e("SmartGlassesAI", "Fallo de Gemini", e)
                                        answer = "No se pudo conectar con Gemini: ${e.message ?: "Error desconocido"}"
                                        status = "Error de conexión"
                                    }
                                }
                            }
                        }, { error -> status = error }, { newStatus -> status = newStatus })
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("🎙  Hablar con el asistente") }
                OutlinedButton(onClick = { question = ""; answer = "Tu asistente está listo."; status = "En espera" }, modifier = Modifier.fillMaxWidth()) { Text("Limpiar conversación") }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("VISTA PREVIA DE LAS GAFAS", color = accent, modifier = Modifier.weight(1f))
                    Switch(checked = showPreview, onCheckedChange = { showPreview = it })
                }
                if (showPreview) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 130.dp).background(Color(0xFF020B10), RoundedCornerShape(14.dp)).padding(18.dp)) {
                        Column {
                            Text("●  SMARTGLASSES P1", color = accent, style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.height(12.dp))
                            Text(answer.take(260), color = accent, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text("Simulación en el celular. Para proyectar en gafas físicas se necesita su protocolo o SDK.", color = muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("CELULAR Y CONECTIVIDAD", color = accent)
                Text("Puedes decir: «Revisa mis mensajes nuevos» o «Lee mis notificaciones».", color = white)
                OutlinedButton(onClick = {

                    scope.launch {
                        try {
                            val notifications = readNotifications()

                            answer = generateAnswer("""
            El usuario preguntó: "${'$'}question"

            Estas son las notificaciones disponibles:
            $notifications

            Responde de manera breve y natural.
            Ignora las notificaciones de System UI
            y otros servicios del sistema.

            No inventes mensajes.
            Si no hay notificaciones relevantes,
            indícalo claramente.
        """.trimIndent())

                            status = "Notificaciones analizadas"

                            if (voiceMode) speak(answer)

                        } catch (e: Exception) {
                            Log.e("SmartGlassesAI", "Error de notificaciones", e)
                            answer = "No pude analizar las notificaciones."
                            status = "Error"
                        }
                    }

                }, modifier = Modifier.fillMaxWidth()) { Text("Consultar notificaciones") }
                OutlinedButton(onClick = openNotificationSettings, modifier = Modifier.fillMaxWidth()) { Text("Permitir acceso a notificaciones") }
                Text("Bluetooth: dispositivos vinculados", color = white)
                Text(bluetoothInfo, color = muted, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { bluetoothInfo = pairedBluetooth() }, modifier = Modifier.fillMaxWidth()) { Text("Consultar Bluetooth") }
                Text("P1 detecta dispositivos vinculados, pero todavía no transmite datos a gafas físicas.", color = muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text("SmartGlasses AI · Prototipo 1 · La escucha se inicia al pulsar Hablar.", color = muted, style = MaterialTheme.typography.bodySmall)
    }
}
