package com.jacobo.smartglasses

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Tema de la app. */
enum class ThemeMode(val label: String) {
    SISTEMA("Sistema"),
    CLARO("Claro"),
    OSCURO("Oscuro"),
    NEGRO("Negro (AMOLED)")
}

/** Color principal de la app (botones, títulos, chips). */
enum class AccentColor(val label: String, val onDark: Color, val onLight: Color) {
    TURQUESA("Turquesa", Color(0xFF66E3D1), Color(0xFF00796B)),
    AZUL("Azul", Color(0xFF8AB4FF), Color(0xFF1A5FD0)),
    MORADO("Morado", Color(0xFFC6A8FF), Color(0xFF6B3FC9)),
    NARANJA("Naranja", Color(0xFFFFB86B), Color(0xFFB8560B)),
    ROSA("Rosa", Color(0xFFFF9CC2), Color(0xFFB0306A))
}

/** Color del texto que "proyectan" las gafas en la vista con cámara. */
enum class HudColor(val label: String, val color: Color) {
    VERDE("Verde", Color(0xFF4DFF88)),
    CIAN("Cian", Color(0xFF5CF2FF)),
    BLANCO("Blanco", Color(0xFFF4F8FF)),
    AMBAR("Ámbar", Color(0xFFFFC857))
}

enum class HudSize(val label: String, val body: TextUnit) {
    PEQUENO("A-", 14.sp),
    MEDIANO("A", 17.sp),
    GRANDE("A+", 21.sp)
}

/** Quién genera la voz de Even. */
enum class VoiceEngine(val label: String, val description: String) {
    CELULAR("Voz del celular", "Instantánea y funciona sin internet."),
    GEMINI("Voz de Gemini (IA)", "Mucho más natural y con estilo. Necesita internet y tarda un poco más en empezar.")
}

/** Diseño de Even en la Now Bar / chip de la barra de estado. */
enum class NowBarStyle(val label: String, val description: String) {
    ETAPAS("Etapas", "Barra con 4 etapas: espera, escucha, piensa y habla."),
    VOZ("Ola de voz", "La barra se mueve con la voz de Even mientras habla."),
    SIMPLE("Simple", "Limpia: solo se llena cuando Even está activo.")
}

enum class NowBarColor(val label: String, val color: Color) {
    TURQUESA("Turquesa", Color(0xFF4FD8C4)),
    AZUL("Azul", Color(0xFF6EA8FF)),
    MORADO("Morado", Color(0xFFB794FF)),
    ROSA("Rosa", Color(0xFFFF7EB3)),
    NARANJA("Naranja", Color(0xFFFFA54F)),
    VERDE("Verde", Color(0xFF4DE58A)),
    BLANCO("Blanco", Color(0xFFF2F4F7))
}

enum class NowBarChip(val label: String) {
    ESTADO("Estado"),
    EMOJI("Emoji + estado"),
    NOMBRE("Solo «Even»")
}

enum class HudPosition(val label: String) {
    ARRIBA("Arriba"),
    CENTRO("Centro"),
    ABAJO("Abajo")
}

/**
 * Ajustes de la app. Se guardan en el celular (SharedPreferences), así que
 * se mantienen aunque cierres la app. Cada valor es "estado de Compose":
 * cuando cambia, la pantalla se actualiza sola.
 */
class AppSettings private constructor(context: Context) {
    companion object {
        @Volatile
        private var instance: AppSettings? = null

        /** Una sola copia de los ajustes para toda la app (pantallas y servicio). */
        fun get(context: Context): AppSettings =
            instance ?: synchronized(this) {
                instance ?: AppSettings(context.applicationContext).also { instance = it }
            }
    }

    private val prefs = context.getSharedPreferences("smartglasses_settings", Context.MODE_PRIVATE)

    private inline fun <reified T : Enum<T>> loadEnum(key: String, default: T): T =
        prefs.getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    private fun save(key: String, value: String) = prefs.edit().putString(key, value).apply()
    private fun save(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    private fun save(key: String, value: Float) = prefs.edit().putFloat(key, value).apply()

    // --- Apariencia ---
    private var _themeMode by mutableStateOf(loadEnum("theme", ThemeMode.SISTEMA))
    var themeMode: ThemeMode
        get() = _themeMode
        set(value) { _themeMode = value; save("theme", value.name) }

    private var _accent by mutableStateOf(loadEnum("accent", AccentColor.TURQUESA))
    var accent: AccentColor
        get() = _accent
        set(value) { _accent = value; save("accent", value.name) }

    // --- Respuestas ---
    private var _voiceMode by mutableStateOf(prefs.getBoolean("voice", true))
    var voiceMode: Boolean
        get() = _voiceMode
        set(value) { _voiceMode = value; save("voice", value) }

    private var _fastMode by mutableStateOf(prefs.getBoolean("fast", true))
    var fastMode: Boolean
        get() = _fastMode
        set(value) { _fastMode = value; save("fast", value) }

    private var _translateMode by mutableStateOf(prefs.getBoolean("translate", false))
    var translateMode: Boolean
        get() = _translateMode
        set(value) { _translateMode = value; save("translate", value) }

    private var _translateLanguage by mutableStateOf(prefs.getString("translate_lang", "inglés") ?: "inglés")
    var translateLanguage: String
        get() = _translateLanguage
        set(value) { _translateLanguage = value; save("translate_lang", value) }

    private var _allowAiNotifications by mutableStateOf(prefs.getBoolean("ai_notifications", false))
    var allowAiNotifications: Boolean
        get() = _allowAiNotifications
        set(value) { _allowAiNotifications = value; save("ai_notifications", value) }

    // --- Even ---
    private var _wakeWordEnabled by mutableStateOf(prefs.getBoolean("wake_word", false))
    /** Escuchar «Hola Even» en segundo plano. */
    var wakeWordEnabled: Boolean
        get() = _wakeWordEnabled
        set(value) { _wakeWordEnabled = value; save("wake_word", value) }

    private var _liveStatusChip by mutableStateOf(prefs.getBoolean("live_chip", true))
    /** Mostrar el estado de Even arriba a la izquierda (Live Update / Now Bar de Samsung). */
    var liveStatusChip: Boolean
        get() = _liveStatusChip
        set(value) { _liveStatusChip = value; save("live_chip", value) }

    // --- Motor de voz ---
    private var _voiceEngine by mutableStateOf(loadEnum("voice_engine", VoiceEngine.CELULAR))
    var voiceEngine: VoiceEngine
        get() = _voiceEngine
        set(value) { _voiceEngine = value; save("voice_engine", value.name) }

    private var _geminiVoice by mutableStateOf(loadEnum("gemini_voice", GeminiVoiceOption.DESPINA))
    var geminiVoice: GeminiVoiceOption
        get() = _geminiVoice
        set(value) { _geminiVoice = value; save("gemini_voice", value.name) }

    private var _voiceStyle by mutableStateOf(loadEnum("voice_style", VoiceStylePreset.IA_SERENA))
    var voiceStyle: VoiceStylePreset
        get() = _voiceStyle
        set(value) { _voiceStyle = value; save("voice_style", value.name) }

    private var _aiVoiceEffect by mutableStateOf(prefs.getBoolean("ai_voice_effect", true))
    /** Efecto "de IA" en la voz de Gemini (más nítida, eco suave). */
    var aiVoiceEffect: Boolean
        get() = _aiVoiceEffect
        set(value) { _aiVoiceEffect = value; save("ai_voice_effect", value) }

    // --- Now Bar ---
    private var _nowBarStyle by mutableStateOf(loadEnum("nowbar_style", NowBarStyle.ETAPAS))
    var nowBarStyle: NowBarStyle
        get() = _nowBarStyle
        set(value) { _nowBarStyle = value; save("nowbar_style", value.name) }

    private var _nowBarColor by mutableStateOf(loadEnum("nowbar_color", NowBarColor.TURQUESA))
    var nowBarColor: NowBarColor
        get() = _nowBarColor
        set(value) { _nowBarColor = value; save("nowbar_color", value.name) }

    private var _nowBarChip by mutableStateOf(loadEnum("nowbar_chip", NowBarChip.ESTADO))
    var nowBarChip: NowBarChip
        get() = _nowBarChip
        set(value) { _nowBarChip = value; save("nowbar_chip", value.name) }

    private var _nowBarShowMessage by mutableStateOf(prefs.getBoolean("nowbar_message", true))
    /** Mostrar en la Now Bar lo último que dijiste o respondió Even. */
    var nowBarShowMessage: Boolean
        get() = _nowBarShowMessage
        set(value) { _nowBarShowMessage = value; save("nowbar_message", value) }

    private var _nowBarButtons by mutableStateOf(prefs.getBoolean("nowbar_buttons", true))
    /** Botones «Hablar», «Callar» y «Terminar» en la Now Bar. */
    var nowBarButtons: Boolean
        get() = _nowBarButtons
        set(value) { _nowBarButtons = value; save("nowbar_buttons", value) }

    // --- Voz de Even ---
    private var _ttsVoiceName by mutableStateOf(prefs.getString("tts_voice", "") ?: "")
    /** Nombre de la voz del celular elegida ("" = elegir la mejor automáticamente). */
    var ttsVoiceName: String
        get() = _ttsVoiceName
        set(value) { _ttsVoiceName = value; save("tts_voice", value) }

    private var _speechRate by mutableStateOf(prefs.getFloat("speech_rate", 0.95f))
    /** Velocidad de la voz (1.0 = normal). */
    var speechRate: Float
        get() = _speechRate
        set(value) { _speechRate = value; save("speech_rate", value) }

    private var _naturalSpeech by mutableStateOf(prefs.getBoolean("natural_speech", true))
    /** Leer la respuesta completa de una vez (suena más natural, empieza un poco después). */
    var naturalSpeech: Boolean
        get() = _naturalSpeech
        set(value) { _naturalSpeech = value; save("natural_speech", value) }

    // --- Vista de gafas ---
    private var _hudColor by mutableStateOf(loadEnum("hud_color", HudColor.VERDE))
    var hudColor: HudColor
        get() = _hudColor
        set(value) { _hudColor = value; save("hud_color", value.name) }

    private var _hudSize by mutableStateOf(loadEnum("hud_size", HudSize.MEDIANO))
    var hudSize: HudSize
        get() = _hudSize
        set(value) { _hudSize = value; save("hud_size", value.name) }

    private var _hudPosition by mutableStateOf(loadEnum("hud_position", HudPosition.ARRIBA))
    var hudPosition: HudPosition
        get() = _hudPosition
        set(value) { _hudPosition = value; save("hud_position", value.name) }
}
