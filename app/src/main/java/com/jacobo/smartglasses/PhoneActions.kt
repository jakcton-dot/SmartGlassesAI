package com.jacobo.smartglasses

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer

/**
 * Resultado de una acción.
 * @param quiet true si es una acción "obvia" (abrir app, atrás, volumen…):
 *              Even la hace y ya, sin hablar ni pedirle a Gemini que la confirme.
 */
class ActionOutcome(
    val name: String,
    val message: String,
    val success: Boolean,
    val quiet: Boolean
) {
    val response: FunctionResponsePart
        get() = FunctionResponsePart(name, JsonObject(mapOf("resultado" to JsonPrimitive(message))))
}

/**
 * Acciones que Even puede hacer en el celular.
 *
 * Gemini decide cuándo usarlas ("function calling"): si dices "abre YouTube",
 * Gemini pide ejecutar abrir_app(nombre = "YouTube") y esta clase lo hace.
 */
class PhoneActions(private val context: Context) {

    private val taskStore = TaskStore.get(context)

    /** Mensaje listo para enviar, esperando que el usuario diga "sí". */
    class PendingMessage(val target: ReplyTarget, val text: String, val createdAt: Long = System.currentTimeMillis())

    var pendingMessage: PendingMessage? = null
        private set
        get() = field?.takeIf { System.currentTimeMillis() - it.createdAt < 2 * 60_000 } // caduca en 2 min

    /** Acciones que no necesitan que Even diga nada después. */
    private val quietActions = setOf(
        "abrir_app", "buscar_en_internet", "buscar_en_youtube", "abrir_mapa", "accion_del_sistema",
        "volumen", "linterna", "poner_alarma", "poner_temporizador",
        "agregar_tarea", "completar_tarea", "eliminar_tarea", "agregar_detalle_a_tarea"
    )

    private val failurePrefixes = listOf(
        "No ", "Falta", "Para eso", "Este celular", "Android no", "El usuario no"
    )

    // ----- Lo que Gemini sabe que puede pedir -----
    val tool: Tool = Tool.functionDeclarations(
        listOf(
            FunctionDeclaration(
                name = "abrir_app",
                description = "Abre una aplicación instalada en el celular por su nombre (por ejemplo WhatsApp, YouTube, Spotify, Cámara).",
                parameters = mapOf("nombre" to Schema.string("Nombre de la aplicación a abrir"))
            ),
            FunctionDeclaration(
                name = "buscar_en_internet",
                description = "Busca algo en Google y muestra los resultados en el navegador.",
                parameters = mapOf("consulta" to Schema.string("Lo que se quiere buscar"))
            ),
            FunctionDeclaration(
                name = "buscar_en_youtube",
                description = "Busca videos en YouTube.",
                parameters = mapOf("consulta" to Schema.string("Lo que se quiere buscar en YouTube"))
            ),
            FunctionDeclaration(
                name = "abrir_mapa",
                description = "Busca un lugar en Google Maps o inicia la navegación hacia él.",
                parameters = mapOf(
                    "lugar" to Schema.string("Lugar o dirección"),
                    "navegar" to Schema.boolean("true para iniciar la navegación, false para solo mostrar el lugar")
                ),
                optionalParameters = listOf("navegar")
            ),
            FunctionDeclaration(
                name = "accion_del_sistema",
                description = "Controla la pantalla del celular. Usa 'inicio' también cuando el usuario pida cerrar una app " +
                    "(Android no permite cerrar apps de otras aplicaciones; ir al inicio es lo más cercano).",
                parameters = mapOf(
                    "accion" to Schema.enumeration(
                        listOf("inicio", "atras", "recientes", "notificaciones", "bloquear_pantalla", "captura_de_pantalla"),
                        "Acción a realizar"
                    )
                )
            ),
            FunctionDeclaration(
                name = "volumen",
                description = "Cambia el volumen multimedia del celular.",
                parameters = mapOf(
                    "accion" to Schema.enumeration(listOf("subir", "bajar", "silenciar", "maximo"), "Qué hacer con el volumen")
                )
            ),
            FunctionDeclaration(
                name = "linterna",
                description = "Enciende o apaga la linterna del celular.",
                parameters = mapOf("encender" to Schema.boolean("true para encender, false para apagar"))
            ),
            FunctionDeclaration(
                name = "poner_alarma",
                description = "Crea una alarma en la app de reloj.",
                parameters = mapOf(
                    "hora" to Schema.integer("Hora en formato 24 horas (0-23)"),
                    "minutos" to Schema.integer("Minutos (0-59)"),
                    "etiqueta" to Schema.string("Nombre de la alarma")
                ),
                optionalParameters = listOf("etiqueta")
            ),
            FunctionDeclaration(
                name = "poner_temporizador",
                description = "Inicia un temporizador.",
                parameters = mapOf(
                    "segundos" to Schema.integer("Duración total en segundos"),
                    "etiqueta" to Schema.string("Nombre del temporizador")
                ),
                optionalParameters = listOf("etiqueta")
            ),
            FunctionDeclaration(
                name = "leer_notificaciones",
                description = "Devuelve las notificaciones recientes del celular (mensajes, correos, etc.).",
                parameters = emptyMap()
            ),
            FunctionDeclaration(
                name = "agregar_tarea",
                description = "Guarda una tarea, deber o pendiente en la lista de Tareas del usuario.",
                parameters = mapOf(
                    "titulo" to Schema.string("Título corto de la tarea, por ejemplo 'Estudiar para el examen de química'"),
                    "descripcion" to Schema.string("Detalles, notas o recomendaciones para hacerla"),
                    "fecha" to Schema.string("Fecha límite en formato AAAA-MM-DD, si el usuario dijo para cuándo")
                ),
                optionalParameters = listOf("descripcion", "fecha")
            ),
            FunctionDeclaration(
                name = "completar_tarea",
                description = "Marca como terminada (tacha) una tarea de la lista.",
                parameters = mapOf("titulo" to Schema.string("Título o palabras de la tarea terminada"))
            ),
            FunctionDeclaration(
                name = "eliminar_tarea",
                description = "Borra una tarea de la lista.",
                parameters = mapOf("titulo" to Schema.string("Título o palabras de la tarea a borrar"))
            ),
            FunctionDeclaration(
                name = "agregar_detalle_a_tarea",
                description = "Agrega notas, pasos o recomendaciones a la descripción de una tarea existente.",
                parameters = mapOf(
                    "titulo" to Schema.string("Título o palabras de la tarea"),
                    "detalle" to Schema.string("Texto a agregar (notas o recomendaciones, en frases cortas)")
                )
            ),
            FunctionDeclaration(
                name = "leer_mensajes",
                description = "Devuelve los mensajes recientes que llegaron como notificación (Snapchat, WhatsApp, Instagram…), " +
                    "con el nombre de quién los envió.",
                parameters = mapOf("app" to Schema.string("Nombre de la app para filtrar, por ejemplo 'Snapchat'. Vacío para todas.")),
                optionalParameters = listOf("app")
            ),
            FunctionDeclaration(
                name = "responder_mensaje",
                description = "Prepara una respuesta a alguien que le escribió al usuario (Snapchat, WhatsApp, Instagram…), " +
                    "usando el botón Responder de la notificación. NO la envía: después debes preguntarle al usuario si la envía.",
                parameters = mapOf(
                    "contacto" to Schema.string("Nombre de la persona o del chat"),
                    "texto" to Schema.string("El mensaje a enviar, tal como lo quiere el usuario"),
                    "app" to Schema.string("App, por ejemplo 'Snapchat'. Vacío si no la dijo.")
                ),
                optionalParameters = listOf("app")
            ),
            FunctionDeclaration(
                name = "confirmar_envio",
                description = "Envía el mensaje preparado con responder_mensaje, SOLO si el usuario acaba de decir que sí.",
                parameters = emptyMap()
            ),
            FunctionDeclaration(
                name = "cancelar_envio",
                description = "Cancela el mensaje preparado.",
                parameters = emptyMap()
            ),
            FunctionDeclaration(
                name = "ver_tareas",
                description = "Devuelve la lista de tareas pendientes y las terminadas recientemente.",
                parameters = emptyMap()
            )
        )
    )

    /** Ejecuta lo que Gemini pidió. */
    fun run(call: FunctionCallPart): ActionOutcome {
        val result = try {
            when (call.name) {
                "abrir_app" -> openApp(call.string("nombre"))
                "buscar_en_internet" -> openUrl("https://www.google.com/search?q=" + Uri.encode(call.string("consulta")), "Busqué en Google.")
                "buscar_en_youtube" -> openUrl("https://www.youtube.com/results?search_query=" + Uri.encode(call.string("consulta")), "Busqué en YouTube.")
                "abrir_mapa" -> openMap(call.string("lugar"), call.bool("navegar"))
                "accion_del_sistema" -> systemAction(call.string("accion"))
                "volumen" -> volume(call.string("accion"))
                "linterna" -> torch(call.bool("encender") ?: true)
                "poner_alarma" -> setAlarm(call.int("hora"), call.int("minutos"), call.string("etiqueta"))
                "poner_temporizador" -> setTimer(call.int("segundos"), call.string("etiqueta"))
                "leer_notificaciones" -> notificationsForAi()
                "agregar_tarea" -> addTask(call.string("titulo"), call.string("descripcion"), call.string("fecha"))
                "completar_tarea" -> completeTask(call.string("titulo"))
                "eliminar_tarea" -> deleteTask(call.string("titulo"))
                "agregar_detalle_a_tarea" -> addTaskDetail(call.string("titulo"), call.string("detalle"))
                "ver_tareas" -> taskStore.summaryForAi()
                "leer_mensajes" -> readMessages(call.string("app"))
                "responder_mensaje" -> prepareReply(call.string("contacto"), call.string("texto"), call.string("app"))
                "confirmar_envio" -> sendPending().message
                "cancelar_envio" -> cancelPending()
                else -> "No sé hacer la acción ${call.name}."
            }
        } catch (e: Exception) {
            Log.e("SmartGlassesAI", "Acción ${call.name} falló", e)
            "No se pudo: ${e.message ?: "error desconocido"}"
        }
        Log.i("SmartGlassesAI", "Even ejecutó ${call.name}: $result")
        return outcome(call.name, result)
    }

    private fun outcome(name: String, message: String) = ActionOutcome(
        name = name,
        message = message,
        success = failurePrefixes.none { message.startsWith(it) },
        quiet = name in quietActions
    )

    /**
     * Comandos que Even entiende solo, sin preguntarle a Gemini (instantáneos):
     * "abre WhatsApp", "atrás", "ve al inicio", "sube el volumen", "prende la linterna"…
     * Devuelve null si no es uno de estos comandos (o si no se pudo, para que Gemini lo intente).
     */
    fun tryQuickCommand(text: String): ActionOutcome? {
        val t = normalize(text)
            .removePrefix("por favor ").removeSuffix(" por favor")
            .removePrefix("even ").trim()

        Regex("^(abre|abrir|abreme|abra|abrime) (la app |la aplicacion |el |la )?(.+)$").find(t)?.let { m ->
            val app = m.groupValues[3].trim()
            if (app.split(' ').size > 3) return null // "abre youtube y busca…" → mejor Gemini
            val result = openApp(app)
            return outcome("abrir_app", result).takeIf { it.success }
        }

        val system = when (t) {
            "inicio", "ve al inicio", "vete al inicio", "ir al inicio", "pantalla de inicio", "volver al inicio",
            "cierra la app", "cierra esta app", "cierra esto", "cierra la aplicacion", "cierrala", "cierra" -> "inicio"
            "atras", "ve atras", "vuelve", "vuelve atras", "regresa", "devuelvete", "volver", "para atras" -> "atras"
            "recientes", "apps recientes", "aplicaciones recientes", "cambiar de app" -> "recientes"
            "bloquea la pantalla", "bloquear pantalla", "bloquea el celular" -> "bloquear_pantalla"
            "toma una captura", "captura de pantalla", "toma captura de pantalla" -> "captura_de_pantalla"
            else -> null
        }
        if (system != null) return outcome("accion_del_sistema", systemAction(system)).takeIf { it.success }

        val vol = when {
            Regex("^(sube|subele|subir|mas) (el )?volumen$").matches(t) -> "subir"
            Regex("^(baja|bajale|bajar|menos) (el )?volumen$").matches(t) -> "bajar"
            Regex("^(silencia|silencio|mute|quita el sonido)$").matches(t) -> "silenciar"
            else -> null
        }
        if (vol != null) return outcome("volumen", volume(vol))

        if (Regex("^(prende|enciende|activa|pon) (la )?linterna$").matches(t)) return outcome("linterna", torch(true))
        if (Regex("^(apaga|desactiva|quita) (la )?linterna$").matches(t)) return outcome("linterna", torch(false))

        return null
    }

    // ----- Notificaciones -----

    /** Texto de las notificaciones recientes (o un mensaje si no hay permiso). */
    fun readNotifications(): String {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.isNotificationListenerAccessGranted(ComponentName(context, GlassesNotificationListener::class.java))) {
            return "No tengo permiso para leer notificaciones. Pulsa «Permitir acceso a notificaciones»."
        }
        val listener = GlassesNotificationListener.instance
            ?: return "El servicio de notificaciones todavía no está conectado. Revisa el permiso y vuelve a abrir la aplicación."
        return listener.notificationSummary()
    }

    private fun notificationsForAi(): String {
        if (!AppSettings.get(context).allowAiNotifications) {
            return "El usuario no ha permitido que Gemini lea sus notificaciones. Dile que lo active en Ajustes: «Permitir que Gemini analice notificaciones»."
        }
        return readNotifications()
    }

    // ----- Apps y enlaces -----

    private fun openApp(name: String?): String {
        if (name.isNullOrBlank()) return "Falta el nombre de la app."
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val wanted = normalize(name)
        val match = apps
            .map { it to normalize(it.loadLabel(pm).toString()) }
            .sortedBy { (_, label) ->
                when {
                    label == wanted -> 0
                    label.startsWith(wanted) -> 1
                    label.contains(wanted) || wanted.contains(label) -> 2
                    else -> 3
                }
            }
            .firstOrNull { (_, label) -> label.contains(wanted) || wanted.contains(label) }
            ?.first
            ?: return "No encontré ninguna app llamada «$name»."

        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "No pude abrir ${match.loadLabel(pm)}."
        launch(intent)
        return "Abrí ${match.loadLabel(pm)}."
    }

    private fun openUrl(url: String, done: String): String {
        launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        return done
    }

    private fun openMap(place: String?, navigate: Boolean?): String {
        if (place.isNullOrBlank()) return "Falta el lugar."
        val uri = if (navigate == true) Uri.parse("google.navigation:q=" + Uri.encode(place))
        else Uri.parse("geo:0,0?q=" + Uri.encode(place))
        launch(Intent(Intent.ACTION_VIEW, uri))
        return if (navigate == true) "Inicié la navegación hacia $place." else "Mostré $place en el mapa."
    }

    /** Abre una pantalla. Con Accesibilidad activa funciona aunque la app esté en segundo plano. */
    private fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val starter: Context = EvenAccessibilityService.instance ?: context
        starter.startActivity(intent)
    }

    // ----- Sistema (necesita Accesibilidad) -----

    private fun systemAction(action: String?): String {
        val service = EvenAccessibilityService.instance
            ?: return "Para eso necesito el permiso de Accesibilidad. Pídele al usuario que lo active en la app, en «Control del celular»."
        val (code, done) = when (action) {
            "inicio" -> AccessibilityService.GLOBAL_ACTION_HOME to "Fui a la pantalla de inicio."
            "atras" -> AccessibilityService.GLOBAL_ACTION_BACK to "Fui atrás."
            "recientes" -> AccessibilityService.GLOBAL_ACTION_RECENTS to "Abrí las apps recientes."
            "notificaciones" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to "Abrí las notificaciones."
            "bloquear_pantalla" -> {
                if (Build.VERSION.SDK_INT < 28) return "Este celular no permite bloquear la pantalla así."
                AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN to "Bloqueé la pantalla."
            }
            "captura_de_pantalla" -> {
                if (Build.VERSION.SDK_INT < 28) return "Este celular no permite tomar capturas así."
                AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT to "Tomé una captura de pantalla."
            }
            else -> return "No conozco la acción «$action»."
        }
        return if (service.performGlobalAction(code)) done else "Android no dejó hacer esa acción."
    }

    private fun volume(action: String?): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_MUSIC
        when (action) {
            "subir" -> repeat(2) { audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            "bajar" -> repeat(2) { audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
            "silenciar" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            "maximo" -> audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), AudioManager.FLAG_SHOW_UI)
            else -> return "No entendí qué hacer con el volumen."
        }
        return "Listo, volumen: $action."
    }

    private fun torch(on: Boolean): String {
        val cameras = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cameras.cameraIdList.firstOrNull { cid ->
            val c = cameras.getCameraCharacteristics(cid)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return "Este celular no tiene linterna."
        cameras.setTorchMode(id, on)
        return if (on) "Encendí la linterna." else "Apagué la linterna."
    }

    private fun setAlarm(hour: Int?, minutes: Int?, label: String?): String {
        if (hour == null || hour !in 0..23) return "Falta la hora de la alarma."
        val m = (minutes ?: 0).coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!label.isNullOrBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        launch(intent)
        return "Puse una alarma a las %02d:%02d.".format(hour, m)
    }

    private fun setTimer(seconds: Int?, label: String?): String {
        if (seconds == null || seconds <= 0) return "Falta la duración del temporizador."
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!label.isNullOrBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        launch(intent)
        return "Inicié un temporizador de $seconds segundos."
    }

    // ----- Mensajes (Snapchat, WhatsApp, Instagram…) -----

    private fun readMessages(app: String?): String {
        if (!AppSettings.get(context).allowAiNotifications) {
            return "El usuario no ha permitido que Gemini lea sus notificaciones. Dile que lo active en Ajustes: «Permitir que Gemini analice notificaciones»."
        }
        val all = readNotifications()
        if (!all.startsWith("[") || app.isNullOrBlank()) return all
        val wanted = normalize(app)
        val lines = all.lines().filter { normalize(it).contains(wanted) }
        return if (lines.isEmpty()) "No hay mensajes recientes de $app." else lines.joinToString("\n")
    }

    private fun prepareReply(contact: String?, text: String?, app: String?): String {
        if (contact.isNullOrBlank()) return "Falta a quién enviarle el mensaje."
        if (text.isNullOrBlank()) return "Falta el texto del mensaje."
        val listener = GlassesNotificationListener.instance
            ?: return "No tengo acceso a las notificaciones. El usuario debe tocar «Permitir acceso a notificaciones» en Ajustes."
        val wantedContact = normalize(contact)
        val wantedApp = app?.let { normalize(it) }?.takeIf { it.isNotBlank() }
        val target = listener.replyTargets()
            .filter { wantedApp == null || normalize(it.app).contains(wantedApp) }
            .firstOrNull { t ->
                val name = normalize(t.contact)
                name.contains(wantedContact) || wantedContact.contains(name) ||
                    wantedContact.split(' ').any { it.length > 2 && name.contains(it) }
            }
            ?: return "No tengo un mensaje reciente de $contact" + (app?.let { " en $it" } ?: "") +
                " para responder. Solo puedo responder chats que le llegaron al usuario como notificación."
        pendingMessage = PendingMessage(target, text.trim())
        return "Mensaje preparado, todavía NO enviado: «${text.trim()}» para ${target.contact} por ${target.app}. " +
            "Pregúntale al usuario en una frase corta si lo envías."
    }

    /** Envía el mensaje preparado (cuando el usuario dice "sí"). */
    fun sendPending(): ActionOutcome {
        val pending = pendingMessage ?: return outcome("confirmar_envio", "No hay ningún mensaje preparado.")
        pendingMessage = null
        val listener = GlassesNotificationListener.instance
            ?: return outcome("confirmar_envio", "No tengo acceso a las notificaciones para enviarlo.")
        val ok = listener.sendReply(pending.target, pending.text)
        return outcome(
            "confirmar_envio",
            if (ok) "Envié a ${pending.target.contact} por ${pending.target.app}: «${pending.text}»."
            else "No se pudo enviar: la notificación de ${pending.target.app} ya no está disponible. Abre el chat y escríbele desde ahí."
        )
    }

    fun cancelPending(): String {
        pendingMessage = null
        return "Listo, cancelé el mensaje."
    }

    // ----- Tareas -----

    private fun addTask(title: String?, description: String?, due: String?): String {
        if (title.isNullOrBlank()) return "Falta el título de la tarea."
        val task = taskStore.add(title, description.orEmpty(), due)
        return "Agregué la tarea «${task.title}»" + (task.dueLabel()?.let { " para $it" } ?: "") + "."
    }

    private fun completeTask(title: String?): String {
        val task = title?.let { taskStore.find(it) } ?: return "No encontré esa tarea en la lista."
        if (task.done) return "La tarea «${task.title}» ya estaba terminada."
        taskStore.setDone(task, true)
        return "Taché «${task.title}»."
    }

    private fun deleteTask(title: String?): String {
        val task = title?.let { taskStore.find(it, preferPending = false) } ?: return "No encontré esa tarea en la lista."
        taskStore.remove(task)
        return "Borré la tarea «${task.title}»."
    }

    private fun addTaskDetail(title: String?, detail: String?): String {
        val task = title?.let { taskStore.find(it) } ?: return "No encontré esa tarea en la lista."
        if (detail.isNullOrBlank()) return "Falta el detalle a agregar."
        taskStore.appendToDescription(task, detail)
        return "Agregué notas a «${task.title}»."
    }

    // ----- Utilidades -----

    private fun FunctionCallPart.string(key: String): String? = args[key]?.jsonPrimitive?.contentOrNull
    private fun FunctionCallPart.int(key: String): Int? = args[key]?.jsonPrimitive?.intOrNull
        ?: args[key]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toInt()
    private fun FunctionCallPart.bool(key: String): Boolean? =
        args[key]?.jsonPrimitive?.contentOrNull?.lowercase()?.let { it == "true" }

    companion object {
        /** minúsculas, sin tildes ni signos: "Cámara!" -> "camara" */
        fun normalize(text: String): String =
            Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .replace(Regex("[^a-z0-9ñ ]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

        /** true si el servicio de Accesibilidad de Even está activado en Ajustes. */
        fun isAccessibilityEnabled(context: Context): Boolean {
            if (EvenAccessibilityService.instance != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, EvenAccessibilityService::class.java).flattenToString()
            return enabled.split(':').any { it.equals(me, ignoreCase = true) }
        }

        fun hasMic(context: Context): Boolean =
            context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}

/**
 * Servicio de Accesibilidad de Even. No lee la pantalla: solo lo usa para
 * acciones como "ir al inicio", "atrás" o "recientes", y para poder abrir
 * apps cuando la app de Even no está en pantalla.
 */
class EvenAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: EvenAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
