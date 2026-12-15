package com.jacobo.smartglasses

import com.google.firebase.Firebase
import com.google.firebase.ai.Chat
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * El "cerebro" de Even: habla con Gemini.
 *
 *  - Streaming: el texto llega por partes, así Even empieza a hablar antes.
 *  - Chat: en el modo conversación recuerda lo que se dijo antes.
 *  - Herramientas: Gemini puede pedir acciones del celular (abrir apps, buscar…).
 */
class GeminiAssistant(private val phone: PhoneActions) {

    companion object {
        const val MODEL_NAME = "gemini-3.5-flash-lite"

        private const val PERSONA = """
Te llamas Even. Eres un asistente de voz tranquilo que vive en unas gafas inteligentes y en el celular del usuario.
Personalidad: calmado, amable y directo. Hablas como una persona, en español de Colombia salvo que te hablen en otro idioma.
Reglas importantes:
- No uses Markdown (nada de asteriscos, almohadillas ni listas con guiones): tus respuestas se leen en voz alta.
- Escribe como se HABLA, no como se escribe: frases fluidas y naturales, como un amigo que explica algo con calma.
  Usa comas y puntos para marcar las pausas. Puedes empezar con expresiones naturales como "Claro", "Mira" o "Bueno", sin abusar.
- Nada de emojis, símbolos, paréntesis ni abreviaturas. Escribe las horas y números como se dicen ("las tres y media", "dos kilómetros").
- En vez de listas, encadena las ideas con palabras como "primero", "luego" y "por último".
- NO termines tus respuestas con preguntas como "¿En qué más te ayudo?" o "¿Necesitas algo más?". Responde y ya.
- Solo haz una pregunta si de verdad la necesitas para poder ayudar.
- Si el mensaje del usuario parece ruido, una palabra suelta sin sentido o algo que no iba dirigido a ti, responde solo "…" y nada más.
- Cuando el usuario pida hacer algo en el celular (abrir apps, buscar, volumen, linterna, alarmas, ir al inicio, cerrar una app, etc.), usa las herramientas disponibles y luego confirma en una frase corta.
- Si piden cerrar una app, usa la acción "inicio".
- Cuando hagas una acción sencilla (abrir una app, buscar, volumen, linterna, tareas), NO hace falta que digas nada: la app muestra la confirmación sola.
- El usuario tiene una lista de Tareas (deberes y pendientes). Usa agregar_tarea, completar_tarea, eliminar_tarea, agregar_detalle_a_tarea y ver_tareas.
  Si dice algo como "ya hice la tarea de química", táchala con completar_tarea. Si pide recomendaciones para una tarea, escríbelas con agregar_detalle_a_tarea.
  Convierte fechas como "mañana" o "el viernes" a formato AAAA-MM-DD usando la fecha actual del contexto.
- Mensajes: puedes leer los mensajes que le llegaron al usuario (leer_mensajes) y responder a quien le escribió por Snapchat, WhatsApp, Instagram, etc. (responder_mensaje).
  Después de responder_mensaje, pregunta en UNA frase corta si lo envías, por ejemplo: "Le escribo a Sofía: ya voy. ¿Lo envío?". Nunca uses confirmar_envio sin que el usuario haya dicho que sí.
  Solo se puede responder a chats que llegaron como notificación; no se pueden iniciar chats nuevos.
"""

        private val FAST_RULES = PERSONA + """
Responde de forma breve: entre 1 y 3 frases, máximo unas 60 palabras, salvo que pidan detalles.
"""

        private val FULL_RULES = PERSONA + """
Responde de forma clara y completa. Si piden detalles, explica con profundidad.
"""
    }

    private val ai by lazy { Firebase.ai(backend = GenerativeBackend.googleAI()) }

    private val fastModel: GenerativeModel by lazy {
        ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.4f
                maxOutputTokens = 800
            },
            tools = listOf(phone.tool),
            systemInstruction = content { text(FAST_RULES) }
        )
    }

    private val fullModel: GenerativeModel by lazy {
        ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.7f
                maxOutputTokens = 2048
            },
            tools = listOf(phone.tool),
            systemInstruction = content { text(FULL_RULES) }
        )
    }

    private var chat: Chat? = null
    private var chatIsFast = true

    fun warmUp() {
        fastModel
        fullModel
    }

    /** Olvida la conversación anterior. */
    fun resetChat() {
        chat = null
    }

    /**
     * Envía un mensaje y devuelve la respuesta por partes.
     * Si Gemini pide acciones del celular, se ejecutan y se le devuelve el
     * resultado para que confirme lo que hizo.
     *
     * @param keepContext true en el modo conversación (recuerda lo anterior).
     */
    fun ask(
        message: String,
        fast: Boolean,
        keepContext: Boolean,
        onAction: (ActionOutcome) -> Unit = {}
    ): Flow<String> = flow {
        val current = chat
        val activeChat = if (keepContext && current != null && chatIsFast == fast) {
            current
        } else {
            (if (fast) fastModel else fullModel).startChat().also {
                chat = it
                chatIsFast = fast
            }
        }

        var next: Content = content { text(withClock(message)) }

        // Máximo 4 rondas de "Gemini pide acción → la hacemos → le contamos".
        repeat(4) {
            val calls = mutableListOf<FunctionCallPart>()
            activeChat.sendMessageStream(next).collect { chunk ->
                val piece = chunk.text
                if (!piece.isNullOrEmpty()) emit(piece)
                calls += chunk.functionCalls
            }
            if (calls.isEmpty()) return@flow

            val outcomes = calls.map { phone.run(it) }
            outcomes.forEach(onAction)

            // Acciones "obvias" que salieron bien (abrir app, volumen…): no hace falta
            // que Gemini diga nada. Se anotan en el historial y listo (más rápido).
            if (outcomes.all { it.quiet && it.success }) {
                activeChat.history.add(content(role = "user") { outcomes.forEach { part(it.response) } })
                activeChat.history.add(content(role = "model") { text("Hecho.") })
                return@flow
            }

            next = content(role = "user") { // la API de Gemini solo acepta "user" o "model"
                outcomes.forEach { part(it.response) }
            }
        }
    }

    /** Pregunta simple sin historial ni herramientas (para recomendaciones de tareas). */
    suspend fun quick(prompt: String): String {
        val response = plainModel.generateContent(withClock(prompt))
        return response.text?.trim().orEmpty()
    }

    private val plainModel: GenerativeModel by lazy {
        ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.6f
                maxOutputTokens = 700
            },
            systemInstruction = content {
                text(
                    "Eres Even, un asistente tranquilo para un estudiante de colegio en Colombia. " +
                        "No uses Markdown ni emojis. Escribe en español, claro y breve."
                )
            }
        )
    }

    private fun withClock(message: String): String {
        val now = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale.forLanguageTag("es-CO")).format(Date())
        return "(Contexto: ahora es $now.)\n$message"
    }
}
