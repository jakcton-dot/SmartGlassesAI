package com.jacobo.smartglasses

import android.content.Context
import android.content.Intent
import android.media.audiofx.Visualizer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

/** Un mensaje del chat (tuyo o de Even). El texto puede ir creciendo mientras llega. */
class ChatMessage(val id: Long, val fromUser: Boolean, text: String) {
    var text by mutableStateOf(text)
}

/** Una voz del celular que se puede elegir en Ajustes. */
data class VoiceOption(val name: String, val label: String)

/** Lo que se muestra en pantalla. */
class ConversationState {
    /** Lo último que dijiste (también lo que se va entendiendo mientras hablas). */
    var question by mutableStateOf("")

    /** Lo que el micrófono va entendiendo mientras hablas (antes de terminar). */
    var partial by mutableStateOf("")

    /** La última respuesta de Even (la usa la vista de gafas). */
    var answer by mutableStateOf("Hola, soy Even. Toca Conversar o di «Hola Even».")
    var status by mutableStateOf("En espera")
    var listening by mutableStateOf(false)
    var working by mutableStateOf(false)

    /** Historial del chat. */
    val messages = mutableStateListOf<ChatMessage>()
    private var nextId = 0L

    fun addUser(text: String): ChatMessage = add(ChatMessage(nextId++, true, text))
    fun addEven(text: String): ChatMessage = add(ChatMessage(nextId++, false, text))

    private fun add(message: ChatMessage): ChatMessage {
        messages.add(message)
        while (messages.size > 60) messages.removeAt(0)
        return message
    }
}

enum class EvenMode {
    /** No está escuchando. */
    IDLE,

    /** Escuchando en silencio a que digas «Hola Even». */
    WAKE,

    /** Una sola pregunta (botón «Hacer una pregunta»). */
    ONE_SHOT,

    /** Conversación: después de cada respuesta vuelve a escucharte. */
    CONVERSATION
}

/**
 * EVEN: el asistente de voz.
 *
 * Hay una sola copia para toda la app, así funciona igual desde la pantalla
 * que desde el servicio de «Hola Even» con la app cerrada.
 *
 * Cómo es "calmado":
 *  - Nunca habla si no le hablaste (no pregunta "¿qué necesitas?").
 *  - Ignora ruidos, muletillas sueltas ("eh", "mmm") y frases con poca confianza.
 *  - No se escucha a sí mismo: deja de escuchar mientras habla.
 *  - Si te quedas callado un rato, la conversación se pausa sola, en silencio.
 *
 * Todas las funciones públicas se llaman desde el hilo principal.
 */
class EvenEngine private constructor(private val app: Context) {

    companion object {
        @Volatile
        private var instance: EvenEngine? = null

        fun get(context: Context): EvenEngine =
            instance ?: synchronized(this) {
                instance ?: EvenEngine(context.applicationContext).also { instance = it }
            }

        /** Cómo suele escribir el reconocimiento de voz la palabra "Even". */
        private val WAKE_WORDS = setOf("even", "iven", "eben", "iben", "evan", "heaven", "ivenn")

        private val END_PHRASES = listOf(
            "gracias even", "eso es todo", "adios", "chao", "hasta luego", "nada mas",
            "ya no necesito", "termina", "terminar", "deja de escuchar", "listo gracias"
        )

        private val FILLERS = setOf(
            "eh", "em", "emm", "mm", "mmm", "ah", "aja", "este", "o", "y", "a", "pues",
            "bueno", "si", "no", "ok", "okay", "hmm", "uh", "oh", "ay"
        )

        /** Frases con menos confianza que esto se consideran ruido. */
        private const val MIN_CONFIDENCE = 0.35f

        /** Silencios seguidos (de ~6 s cada uno) antes de pausar la conversación. */
        private const val MAX_SILENCES = 3
    }

    val settings = AppSettings.get(app)
    val conv = ConversationState()
    val phone = PhoneActions(app)
    private val gemini = GeminiAssistant(phone).also { it.warmUp() }

    /** Voz de Gemini (más natural). Se usa si en Ajustes eligen «Voz de Gemini». */
    private val geminiVoice by lazy {
        GeminiVoice(scope).apply {
            onStart = { updateSpeaking(true) }
            onDone = { utteranceFinished() }
            onError = { text, _ ->
                // Si la voz de Gemini falla (sin internet, límite de uso…), habla con la del celular.
                conv.status = "La voz de Gemini no respondió; usé la del celular."
                pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                speakWithPhone(text)
            }
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())

    /** Detector de «Hola Even» que no pausa la música (Vosk). */
    val wake = WakeWordDetector(app, scope)

    // ----- Estado que la pantalla puede leer -----
    var mode by mutableStateOf(EvenMode.IDLE)
        private set
    var speaking by mutableStateOf(false)
        private set

    /** 0..1: qué tan fuerte está hablando Even (para el círculo). */
    var voiceLevel by mutableFloatStateOf(0f)
        private set

    /** true mientras Even espera «Hola Even». */
    var wakeActive by mutableStateOf(false)
        private set

    /**
     * true mientras el servicio "Even activo" está corriendo. Ese servicio es
     * lo que deja a Even seguir escuchando cuando abres otra app.
     */
    var serviceRunning by mutableStateOf(false)

    val conversationActive: Boolean get() = mode == EvenMode.CONVERSATION

    // ----- Voz (TextToSpeech del celular) -----
    private var tts: TextToSpeech? = null
    private var pendingUtterances = 0
    private var answerFinished = true
    private var wordPulse = 0f

    // ----- Micrófono -----
    private var recognizer: SpeechRecognizer? = null
    private var silences = 0

    // ----- Respuesta en curso -----
    private var answerJob: Job? = null

    // ----- Círculo animado -----
    private var levelJob: Job? = null
    private var visualizer: Visualizer? = null

    init {
        tts = TextToSpeech(app) { code ->
            if (code == TextToSpeech.SUCCESS) {
                tts?.language = Locale.forLanguageTag("es-CO")
                main.post { applyVoiceSettings() }
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post { updateSpeaking(true) }
            }

            override fun onDone(utteranceId: String?) {
                main.post { utteranceFinished() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { utteranceFinished() }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                main.post { utteranceFinished() }
            }

            // Se llama cuando empieza cada palabra: hace "saltar" el círculo.
            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                wordPulse = 1f
            }
        })
    }

    // =====================================================================
    // Acciones que usa la pantalla
    // =====================================================================

    /** Botón «Hacer una pregunta»: escucha una vez y responde. */
    fun askOnce() {
        when (mode) {
            EvenMode.CONVERSATION -> endConversation(sayGoodbye = false)
            EvenMode.ONE_SHOT -> {
                stopRecognizer()
                conv.listening = false
                goToRest()
            }
            else -> {
                interruptAnswer()
                mode = EvenMode.ONE_SHOT
                ensureService()
                listen(EvenMode.ONE_SHOT)
            }
        }
    }

    /** Botón de conversación: la inicia o la termina. */
    fun toggleConversation() {
        if (mode == EvenMode.CONVERSATION) endConversation(sayGoodbye = false) else startConversation(greeting = null)
    }

    /** «Callar»: corta la voz al instante. En conversación, vuelve a escucharte. */
    fun interrupt() {
        val wasAnswering = speaking || conv.working
        interruptAnswer()
        if (!wasAnswering) return
        if (mode == EvenMode.CONVERSATION) listen(EvenMode.CONVERSATION) else goToRest()
    }

    /** «Solo texto»: corta la voz sin detener nada más. */
    fun onVoiceModeChanged(voiceOn: Boolean) {
        if (!voiceOn) {
            tts?.stop()
            geminiVoice.stop()
            pendingUtterances = 0
            updateSpeaking(false)
            maybeContinueAfterAnswer()
        }
    }

    fun clear() {
        interruptAnswer()
        conv.question = ""
        conv.answer = ""
        conv.messages.clear()
        gemini.resetChat()
        if (mode == EvenMode.ONE_SHOT || mode == EvenMode.CONVERSATION) goToRest()
        else conv.status = if (wakeActive) "Di «Hola Even» cuando me necesites" else "En espera"
    }

    /** Muestra (y lee) un texto que no viene de Gemini. */
    fun showDirect(text: String, status: String) {
        interruptAnswer()
        conv.answer = text
        conv.addEven(text)
        conv.status = status
        answerFinished = true
        if (settings.voiceMode) speak(cleanForSpeech(text)) else maybeContinueAfterAnswer()
    }

    /** Pide a Gemini que resuma las notificaciones. */
    fun summarizeNotifications() {
        val notifications = phone.readNotifications()
        if (!notifications.startsWith("[")) {
            showDirect(notifications, "Notificaciones")
            return
        }
        if (!settings.allowAiNotifications) {
            showDirect(
                notifications + "\n\nPara que Even te las resuma, activa «Permitir que Gemini analice notificaciones».",
                "Notificaciones"
            )
            return
        }
        conv.question = "Resúmeme mis notificaciones"
        answer(
            "Resume de forma breve y natural estas notificaciones. Ignora las de System UI y del sistema. " +
                "No inventes mensajes.\nNotificaciones:\n$notifications",
            EvenMode.ONE_SHOT,
            shownText = "Resúmeme mis notificaciones"
        )
    }

    // ----- Tareas -----

    val tasks = TaskStore.get(app)

    /** Id de la tarea para la que Even está preparando recomendaciones. */
    var suggestingFor by mutableStateOf<Long?>(null)
        private set

    /** Botón «Recomendaciones de Even» en una tarea. */
    fun suggestForTask(task: TaskItem) {
        if (suggestingFor != null) return
        suggestingFor = task.id
        scope.launch {
            try {
                val tips = gemini.quick(
                    "Tengo esta tarea pendiente: «${task.title}»" +
                        (task.due?.let { " (para $it)" } ?: "") +
                        (if (task.description.isNotBlank()) ". Notas: ${task.description}" else "") +
                        ". Dame entre 3 y 5 recomendaciones cortas y prácticas para hacerla bien y a tiempo. " +
                        "Una por línea, empezando cada una con «• ». Sin introducción."
                )
                if (tips.isNotBlank()) tasks.appendToDescription(task, "Recomendaciones de Even:\n$tips")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SmartGlassesAI", "Recomendaciones", e)
                tasks.appendToDescription(task, "(No pude conectar con Gemini para las recomendaciones.)")
            } finally {
                suggestingFor = null
            }
        }
    }

    /** La app pasó a segundo plano: sin el servicio, Android no deja usar el micrófono. */
    fun onAppHidden() {
        if (serviceRunning) return // el servicio mantiene el micrófono: Even sigue escuchando
        if (!wakeActive && (mode == EvenMode.CONVERSATION || mode == EvenMode.ONE_SHOT)) {
            stopRecognizer()
            conv.listening = false
            mode = EvenMode.IDLE
            conv.status = "En espera"
        }
    }

    // ----- Servicio «Hola Even» -----

    fun enableWake() {
        wakeActive = true
        if (mode == EvenMode.IDLE) goToRest()
    }

    fun disableWake() {
        wakeActive = false
        wake.stop()
        if (mode == EvenMode.WAKE) {
            stopRecognizer()
            mode = EvenMode.IDLE
            conv.status = "En espera"
        }
    }

    // =====================================================================
    // Conversación
    // =====================================================================

    private fun startConversation(greeting: String?) {
        interruptAnswer()
        gemini.resetChat()
        silences = 0
        mode = EvenMode.CONVERSATION
        ensureService()
        conv.question = ""
        if (greeting != null && settings.voiceMode) {
            conv.answer = greeting
            conv.addEven(greeting)
            conv.status = "Even te escucha…"
            answerFinished = true
            speak(greeting) // al terminar de hablar, empieza a escuchar
        } else {
            conv.answer = ""
            listen(EvenMode.CONVERSATION)
        }
    }

    private fun endConversation(sayGoodbye: Boolean) {
        interruptAnswer()
        stopRecognizer()
        conv.listening = false
        mode = EvenMode.IDLE
        if (sayGoodbye && settings.voiceMode) {
            conv.answer = "Hasta luego."
            conv.addEven("Hasta luego.")
            answerFinished = true
            speak("Hasta luego.") // al terminar, vuelve a descansar
        } else {
            goToRest()
        }
    }

    /** Volver a "descansar": escuchar «Hola Even» si está activo, o nada. */
    private fun goToRest() {
        conv.listening = false
        if (wakeActive) {
            mode = EvenMode.WAKE
            conv.status = "Di «Hola Even» cuando me necesites"
            startWakeListening()
        } else {
            mode = EvenMode.IDLE
            if (!conv.working) conv.status = "En espera"
            releaseServiceIfIdle()
        }
    }

    /** Enciende el servicio "Even activo" (para que siga escuchando fuera de la app). */
    private fun ensureService() {
        if (!serviceRunning) EvenListenerService.start(app)
    }

    /** Apaga el servicio si ya no hace falta (sin «Hola Even» y sin conversación). */
    fun releaseServiceIfIdle() {
        if (serviceRunning && !settings.wakeWordEnabled && mode == EvenMode.IDLE && !speaking && !conv.working) {
            EvenListenerService.stop(app)
        }
    }

    /** Botón «Terminar» de la notificación. */
    fun endFromNotification() {
        if (mode == EvenMode.CONVERSATION || mode == EvenMode.ONE_SHOT) {
            endConversation(sayGoodbye = false)
        } else {
            interruptAnswer()
            goToRest()
        }
    }

    // =====================================================================
    // Micrófono
    // =====================================================================

    /**
     * Espera «Hola Even» con Vosk (no pausa la música).
     * La primera vez descarga el modelo de español.
     */
    private fun startWakeListening() {
        stopRecognizer()
        if (!PhoneActions.hasMic(app)) {
            conv.status = "Falta el permiso de micrófono."
            return
        }
        if (wake.modelState != WakeWordDetector.ModelState.READY) {
            conv.status = "Preparando «Hola Even»… (la primera vez descarga unos 40 MB)"
        }
        wake.start { afterName -> main.post { onWakeDetected(afterName) } }
    }

    private fun onWakeDetected(afterName: String) {
        if (mode != EvenMode.WAKE) return
        if (isMeaningful(afterName, -1f)) {
            // "Hola Even, abre YouTube" → responde de una vez.
            mode = EvenMode.CONVERSATION
            gemini.resetChat()
            silences = 0
            conv.question = afterName
            answer(afterName, EvenMode.CONVERSATION)
        } else {
            startConversation(greeting = "¿Sí?")
        }
    }

    private fun listen(purpose: EvenMode) {
        wake.stop() // el micrófono no se puede usar en dos lugares a la vez
        stopRecognizer()
        if (!PhoneActions.hasMic(app)) {
            conv.status = "Falta el permiso de micrófono."
            mode = EvenMode.IDLE
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            conv.status = "El reconocimiento de voz no está disponible en este celular."
            mode = EvenMode.IDLE
            return
        }

        val r = try {
            SpeechRecognizer.createSpeechRecognizer(app)
        } catch (e: Exception) {
            conv.status = "No se pudo iniciar el micrófono."
            return
        }
        recognizer = r

        r.setRecognitionListener(object : RecognitionListener {
            private fun stale() = recognizer !== r

            override fun onReadyForSpeech(params: Bundle?) {
                if (stale() || purpose == EvenMode.WAKE) return
                conv.listening = true
                conv.status = if (purpose == EvenMode.CONVERSATION) "Te escucho…" else "Escuchando…"
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (stale() || purpose == EvenMode.WAKE) return
                conv.status = "Procesando…"
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (stale()) return
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) return
                if (purpose == EvenMode.WAKE) {
                    // En cuanto oye "Even", corta para reaccionar más rápido.
                    if (textAfterWakeWord(text) != null) r.stopListening()
                } else {
                    conv.partial = text
                    conv.question = text
                }
            }

            override fun onResults(results: Bundle?) {
                if (stale()) return
                conv.partial = ""
                recognizer = null
                r.destroy()
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                val confidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull() ?: -1f
                onHeard(purpose, text, confidence)
            }

            override fun onError(error: Int) {
                if (stale()) return
                conv.partial = ""
                recognizer = null
                r.destroy()
                onListenError(purpose, error)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            Log.e("SmartGlassesAI", "startListening", e)
            conv.status = "No se pudo iniciar el micrófono."
        }
    }

    private fun stopRecognizer() {
        conv.partial = ""
        val r = recognizer ?: return
        recognizer = null
        try {
            r.cancel()
            r.destroy()
        } catch (_: Exception) {
        }
    }

    private fun onHeard(purpose: EvenMode, text: String, confidence: Float) {
        when (purpose) {
            EvenMode.WAKE -> {
                if (mode != EvenMode.WAKE) return
                val afterName = textAfterWakeWord(text)
                if (afterName == null) {
                    startWakeListening() // no dijo "Even": sigue esperando
                    return
                }
                if (isMeaningful(afterName, confidence)) {
                    // "Hola Even, abre YouTube" → responde de una vez.
                    mode = EvenMode.CONVERSATION
                    gemini.resetChat()
                    silences = 0
                    conv.question = afterName
                    answer(afterName, EvenMode.CONVERSATION)
                } else {
                    startConversation(greeting = "¿Sí?")
                }
            }

            EvenMode.ONE_SHOT, EvenMode.CONVERSATION -> {
                if (mode != purpose) return
                conv.listening = false
                val waitingConfirmation = phone.pendingMessage != null && text.isNotBlank()
                if (!waitingConfirmation && !isMeaningful(text, confidence)) {
                    // Ruido o muletilla: no responde.
                    if (purpose == EvenMode.CONVERSATION) {
                        listen(EvenMode.CONVERSATION)
                    } else {
                        conv.status = "No entendí. Intenta otra vez."
                        goToRest()
                    }
                    return
                }
                silences = 0
                if (purpose == EvenMode.CONVERSATION && isEndPhrase(text)) {
                    conv.question = text
                    conv.addUser(text)
                    endConversation(sayGoodbye = true)
                    return
                }
                conv.question = text
                answer(text, purpose)
            }

            EvenMode.IDLE -> Unit
        }
    }

    private fun onListenError(purpose: EvenMode, error: Int) {
        val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        when (purpose) {
            EvenMode.WAKE -> {
                if (mode != EvenMode.WAKE) return
                when {
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        conv.status = "Falta el permiso de micrófono."
                        mode = EvenMode.IDLE
                    }
                    quiet -> startWakeListening()
                    else -> {
                        val wait = if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) 4000L else 1200L
                        main.postDelayed({ if (mode == EvenMode.WAKE && recognizer == null) startWakeListening() }, wait)
                    }
                }
            }

            EvenMode.CONVERSATION -> {
                if (mode != EvenMode.CONVERSATION) return
                conv.listening = false
                if (quiet) {
                    silences++
                    if (silences >= MAX_SILENCES) {
                        // Silencio: se pausa sin decir nada (nada de "¿qué necesitas?").
                        endConversation(sayGoodbye = false)
                        conv.status = if (wakeActive) "Conversación en pausa. Di «Hola Even» para volver." else "Conversación en pausa."
                    } else {
                        listen(EvenMode.CONVERSATION)
                    }
                } else {
                    conv.status = recognitionErrorMessage(error)
                    main.postDelayed({ if (mode == EvenMode.CONVERSATION && recognizer == null && !speaking) listen(EvenMode.CONVERSATION) }, 1200L)
                }
            }

            EvenMode.ONE_SHOT -> {
                if (mode != EvenMode.ONE_SHOT) return
                conv.listening = false
                conv.status = recognitionErrorMessage(error)
                goToRest()
            }

            EvenMode.IDLE -> Unit
        }
    }

    // =====================================================================
    // Respuestas
    // =====================================================================

    private fun answer(text: String, purpose: EvenMode, shownText: String = text) {
        interruptAnswer()
        stopRecognizer()
        mode = purpose
        val userMessage = conv.addUser(shownText)
        conv.answer = ""
        conv.working = true
        conv.status = "Pensando…"
        answerFinished = false

        val normalized = PhoneActions.normalize(text)
        val asksNotifications = listOf("notificaci", "mensajes nuevos", "me escribio", "me escribieron", "me llego", "quien me")
            .any { normalized.contains(it) }

        if (asksNotifications && !settings.allowAiNotifications) {
            conv.working = false
            val notifications = phone.readNotifications()
            val hint = if (notifications.startsWith("["))
                "\n\nPara que Even te las resuma, activa «Permitir que Gemini analice notificaciones» en Ajustes." else ""
            showDirect(notifications + hint, "Notificaciones")
            return
        }

        // ¿Hay un mensaje esperando confirmación? "sí" lo envía, "no" lo cancela.
        if (phone.pendingMessage != null) {
            val reply = PhoneActions.normalize(text)
            val yes = reply in setOf("si", "si envialo", "envialo", "dale", "mandalo", "si mandalo", "claro", "listo",
                "enviar", "envia", "ok", "si por favor", "si dale", "hagale", "de una")
            val no = reply in setOf("no", "cancela", "cancelalo", "no lo envies", "mejor no", "no gracias", "no lo mandes")
            if (yes || no) {
                conv.working = false
                val line = if (yes) {
                    val sent = phone.sendPending()
                    (if (sent.success) "✓ " else "✗ ") + sent.message
                } else "✓ " + phone.cancelPending()
                conv.answer = line
                conv.addEven(line)
                conv.status = "Hecho"
                answerFinished = true
                if (settings.voiceMode) speak(if (yes && line.startsWith("✓")) "Enviado." else if (no) "Cancelado." else cleanForSpeech(line.drop(2)))
                else maybeContinueAfterAnswer()
                return
            }
        }

        // Comandos directos ("abre WhatsApp", "atrás", "sube el volumen"…): se hacen al
        // instante, sin preguntarle a Gemini y sin hablar.
        if (!settings.translateMode) {
            val quick = phone.tryQuickCommand(text)
            if (quick != null) {
                conv.working = false
                val line = (if (quick.success) "✓ " else "✗ ") + quick.message
                conv.answer = line
                conv.addEven(line)
                conv.status = "Hecho"
                answerFinished = true
                maybeContinueAfterAnswer()
                return
            }
        }

        val prompt = if (settings.translateMode)
            "Traduce exclusivamente al ${settings.translateLanguage} el siguiente texto, sin explicaciones: $text"
        else text

        val evenMessage = conv.addEven("")

        answerJob = scope.launch {
            val pending = StringBuilder()
            val actions = mutableListOf<ActionOutcome>()
            val start = System.currentTimeMillis()
            var firstPiece = true
            var cancelled = false
            try {
                gemini.ask(
                    prompt,
                    settings.fastMode,
                    keepContext = purpose == EvenMode.CONVERSATION,
                    onAction = { actions += it }
                ).collect { piece ->
                    if (firstPiece) {
                        firstPiece = false
                        conv.status = "Respondiendo…"
                    }
                    conv.answer += piece
                    evenMessage.text += piece
                    if (settings.voiceMode && !settings.naturalSpeech) {
                        // Modo rápido: lee frase por frase mientras llega.
                        pending.append(piece)
                        speakCompleteSentences(pending)
                    } else {
                        pending.clear()
                    }
                }

                if (isSilentAnswer(conv.answer)) {
                    // Gemini decidió que era ruido: no dice nada y sigue escuchando.
                    conv.answer = ""
                    conv.messages.remove(evenMessage)
                    conv.messages.remove(userMessage)
                    conv.status = if (purpose == EvenMode.CONVERSATION) "Te escucho…" else "En espera"
                } else {
                    if (settings.voiceMode) {
                        if (settings.naturalSpeech) {
                            // Modo natural: lee toda la respuesta de una vez, con entonación continua.
                            speakLongText(cleanForSpeech(conv.answer))
                        } else {
                            val rest = cleanForSpeech(pending.toString())
                            if (rest.isNotEmpty()) speak(rest)
                        }
                    }
                    if (conv.answer.isBlank()) {
                        // Solo hizo acciones: muestra qué hizo, sin hablar.
                        val summary = if (actions.isEmpty()) "Listo."
                        else actions.joinToString("\n") { (if (it.success) "✓ " else "✗ ") + it.message }
                        conv.answer = summary
                        evenMessage.text = summary
                    }
                    val seconds = (System.currentTimeMillis() - start) / 1000.0
                    conv.status = String.format(Locale.getDefault(), "Respuesta en %.1f s", seconds)
                }
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            } catch (e: Exception) {
                Log.e("SmartGlassesAI", "Fallo de Gemini", e)
                gemini.resetChat() // empezar limpio para que un error no se repita en cada mensaje
                conv.status = "Error de conexión"
                conv.answer = if (conv.answer.isBlank())
                    "No pude conectar con Gemini: ${e.message ?: "error desconocido"}"
                else conv.answer + "\n\n(La respuesta se interrumpió.)"
                evenMessage.text = conv.answer
            } finally {
                conv.working = false
                if (!cancelled) {
                    answerFinished = true
                    maybeContinueAfterAnswer()
                }
            }
        }
    }

    private fun isSilentAnswer(text: String): Boolean {
        val t = text.trim()
        return t == "…" || t == "..." || t == "."
    }

    /** Corta la respuesta y la voz. */
    private fun interruptAnswer() {
        answerJob?.cancel()
        answerJob = null
        conv.working = false
        tts?.stop()
        geminiVoice.stop()
        pendingUtterances = 0
        answerFinished = true
        updateSpeaking(false)
    }

    /** Cuando Even terminó de responder y de hablar, decide qué sigue. */
    private fun maybeContinueAfterAnswer() {
        if (!answerFinished || pendingUtterances > 0 || conv.working) return
        when (mode) {
            EvenMode.CONVERSATION -> if (recognizer == null) listen(EvenMode.CONVERSATION)
            EvenMode.ONE_SHOT -> {
                if (phone.pendingMessage != null) {
                    // Even preguntó "¿Lo envío?": escucha la respuesta.
                    mode = EvenMode.CONVERSATION
                    silences = 0
                    listen(EvenMode.CONVERSATION)
                } else {
                    goToRest()
                }
            }
            EvenMode.IDLE -> goToRest()
            EvenMode.WAKE -> if (!wake.running) startWakeListening()
        }
    }

    // =====================================================================
    // Voz
    // =====================================================================

    private fun speak(text: String) {
        if (text.isBlank()) return
        if (settings.voiceEngine == VoiceEngine.GEMINI) {
            stopRecognizer() // no escucharse a sí mismo
            wake.stop()
            pendingUtterances++
            geminiVoice.speak(text, settings.geminiVoice, settings.voiceStyle, settings.aiVoiceEffect)
        } else {
            speakWithPhone(text)
        }
    }

    private fun speakWithPhone(text: String) {
        val engine = tts ?: return
        if (text.isBlank()) return
        stopRecognizer() // no escucharse a sí mismo
        wake.stop()
        pendingUtterances++
        val result = engine.speak(text, TextToSpeech.QUEUE_ADD, null, "even_${System.nanoTime()}")
        if (result != TextToSpeech.SUCCESS) {
            pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
            maybeContinueAfterAnswer()
        }
    }

    /** Lee cada frase completa en cuanto llega, sin esperar a que Gemini termine. */
    private fun speakCompleteSentences(buffer: StringBuilder) {
        var i = 0
        while (i < buffer.length) {
            val ch = buffer[i]
            val endsSentence = ch == '\n' ||
                ((ch == '.' || ch == '!' || ch == '?' || ch == ':' || ch == ';') &&
                    i + 1 < buffer.length && buffer[i + 1].isWhitespace())
            if (endsSentence) {
                val sentence = buffer.substring(0, i + 1).trim()
                buffer.delete(0, i + 1)
                if (sentence.isNotEmpty() && !isSilentAnswer(sentence) && settings.voiceMode) speak(cleanForSpeech(sentence))
                i = 0
            } else {
                i++
            }
        }
    }

    private fun utteranceFinished() {
        pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
        if (pendingUtterances == 0) {
            updateSpeaking(false)
            maybeContinueAfterAnswer()
        }
    }

    private fun updateSpeaking(value: Boolean) {
        if (speaking == value) return
        speaking = value
        if (value) startLevelMeter() else stopLevelMeter()
    }

    /** Lee un texto largo en pocos bloques (Android tiene un límite por bloque). */
    private fun speakLongText(text: String) {
        if (text.isBlank()) return
        val limit = (TextToSpeech.getMaxSpeechInputLength() - 100).coerceAtLeast(500)
        var remaining = text
        while (remaining.length > limit) {
            val cut = remaining.lastIndexOf(". ", limit).takeIf { it > limit / 2 }?.plus(1) ?: limit
            speak(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut)
        }
        if (remaining.isNotBlank()) speak(remaining.trim())
    }

    /**
     * Prepara el texto para que suene natural al leerlo:
     * quita emojis, asteriscos, enlaces y signos que la voz lee raro.
     */
    private fun cleanForSpeech(text: String): String = text
        .replace(Regex("https?://\\S+"), "el enlace")
        .replace(Regex("[*_#`~>|]"), "")
        .replace(Regex("[\\p{So}\\p{Cn}\\p{Cs}]"), "") // emojis y símbolos
        .replace("…", ".")
        .replace(Regex("\\(([^)]*)\\)"), ", $1,") // paréntesis → pausas
        .replace(Regex("\\s*\\n+\\s*"), ". ")
        .replace(Regex("\\.\\s*\\."), ".")
        .replace(Regex("\\s{2,}"), " ")
        .trim()

    /** Voces en español instaladas en el celular, para elegir en Ajustes. */
    fun spanishVoices(): List<VoiceOption> {
        val engine = tts ?: return emptyList()
        val voices = try {
            engine.voices.orEmpty()
        } catch (_: Exception) {
            emptySet()
        }
        val countryNames = mapOf(
            "CO" to "Colombia", "US" to "EE. UU.", "MX" to "México", "ES" to "España",
            "AR" to "Argentina", "CL" to "Chile", "PE" to "Perú", "419" to "Latinoamérica"
        )
        val counters = mutableMapOf<String, Int>()
        return voices
            .filter { it.locale.language == "es" }
            .filterNot { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true }
            .sortedWith(
                compareBy<android.speech.tts.Voice> { it.locale.country }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
            .map { v ->
                val country = countryNames[v.locale.country] ?: v.locale.country.ifBlank { "Español" }
                val n = (counters[country] ?: 0) + 1
                counters[country] = n
                val quality = when {
                    v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH -> "muy alta calidad"
                    v.quality >= android.speech.tts.Voice.QUALITY_HIGH -> "alta calidad"
                    else -> "calidad normal"
                }
                val net = if (v.isNetworkConnectionRequired) " · con internet" else ""
                VoiceOption(v.name, "$country · voz $n · $quality$net")
            }
    }

    /** Aplica la voz y la velocidad elegidas en Ajustes. */
    fun applyVoiceSettings() {
        val engine = tts ?: return
        try {
            val chosen = settings.ttsVoiceName
            val voice = engine.voices.orEmpty().firstOrNull { it.name == chosen }
            if (voice != null) engine.voice = voice else useMostNaturalVoice(engine)
            engine.setSpeechRate(settings.speechRate)
            engine.setPitch(1.0f)
        } catch (_: Exception) {
        }
    }

    /** Botón «Probar voz» de Ajustes. */
    fun previewVoice() {
        applyVoiceSettings()
        interruptAnswer()
        answerFinished = true
        speak("Hola, soy Even. Estoy lista para ayudarte cuando lo necesites.")
    }

    /** Elige la voz en español de mejor calidad del celular. */
    private fun useMostNaturalVoice(engine: TextToSpeech) {
        try {
            val preferredCountries = listOf("CO", "US", "MX", "419")
            val best = engine.voices.orEmpty()
                .filter { it.locale.language == "es" }
                .filterNot { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true }
                .sortedWith(
                    compareByDescending<android.speech.tts.Voice> { it.quality }
                        .thenByDescending { it.locale.country in preferredCountries }
                        .thenByDescending { it.isNetworkConnectionRequired }
                )
                .firstOrNull()
            if (best != null) engine.voice = best
        } catch (_: Exception) {
        }
    }

    // =====================================================================
    // Círculo: nivel de la voz
    // =====================================================================

    /**
     * Mide qué tan fuerte suena Even. Primero intenta leer el audio real del
     * celular; si Android no lo permite, simula el movimiento con cada palabra.
     */
    private fun startLevelMeter() {
        if (levelJob?.isActive == true) return
        visualizer = try {
            Visualizer(0).apply {
                setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS)
                setEnabled(true)
            }
        } catch (_: Throwable) {
            null
        }
        val measure = Visualizer.MeasurementPeakRms()
        levelJob = scope.launch {
            var t = 0f
            var maxReal = 0f
            val started = System.currentTimeMillis()
            while (isActive) {
                val real = visualizer?.let { v ->
                    try {
                        v.getMeasurementPeakRms(measure)
                        ((measure.mRms + 4500) / 4500f).coerceIn(0f, 1f)
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (real != null) maxReal = maxOf(maxReal, real)
                // Si en 1 s no llegó audio real, Android lo bloquea: usar simulación.
                if (visualizer != null && System.currentTimeMillis() - started > 1000 && maxReal < 0.02f) {
                    releaseVisualizer()
                }
                val target = when {
                    settings.voiceEngine == VoiceEngine.GEMINI -> geminiVoice.level // volumen real del audio de Gemini
                    visualizer != null && real != null -> real
                    else -> synthetic(t)
                }
                voiceLevel += (target - voiceLevel) * 0.35f
                wordPulse *= 0.85f
                t += 0.05f
                delay(50)
            }
        }
    }

    private fun synthetic(t: Float): Float =
        (0.30f + 0.22f * abs(sin(t * 7f)) + 0.18f * abs(sin(t * 13.3f)) + 0.35f * wordPulse).coerceIn(0f, 1f)

    private fun stopLevelMeter() {
        levelJob?.cancel()
        levelJob = null
        releaseVisualizer()
        voiceLevel = 0f
    }

    private fun releaseVisualizer() {
        try {
            visualizer?.setEnabled(false)
            visualizer?.release()
        } catch (_: Throwable) {
        }
        visualizer = null
    }

    // =====================================================================
    // Utilidades de texto
    // =====================================================================

    /**
     * Si el texto contiene "Even", devuelve lo que se dijo después
     * ("hola even abre youtube" → "abre youtube"). Si no, null.
     */
    private fun textAfterWakeWord(text: String): String? {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val index = words.indexOfFirst { PhoneActions.normalize(it) in WAKE_WORDS }
        if (index < 0) return null
        return words.drop(index + 1).joinToString(" ").trim(' ', ',', '.', '!', '?', '¿', '¡')
    }

    private fun isMeaningful(text: String, confidence: Float): Boolean {
        val normalized = PhoneActions.normalize(text)
        if (normalized.length < 3) return false
        if (confidence > 0f && confidence < MIN_CONFIDENCE) return false
        val words = normalized.split(' ')
        return !words.all { it in FILLERS }
    }

    private fun isEndPhrase(text: String): Boolean {
        val normalized = PhoneActions.normalize(text)
        return END_PHRASES.any { normalized == it || normalized.startsWith("$it ") || normalized.endsWith(" $it") }
    }

    private fun recognitionErrorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH -> "No entendí lo que dijiste. Intenta otra vez."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No escuché nada."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Problema de conexión con el reconocimiento de voz."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Falta el permiso de micrófono."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "El micrófono está ocupado. Espera un momento."
        else -> "Error de reconocimiento ($error)."
    }
}
