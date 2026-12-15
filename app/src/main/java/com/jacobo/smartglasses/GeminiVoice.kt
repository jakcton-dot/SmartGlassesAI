package com.jacobo.smartglasses

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.SpeechMetadata
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/** Voces de Gemini para Even (todas suenan femeninas o neutras, como una asistente de IA). */
enum class GeminiVoiceOption(val apiName: String, val label: String, val description: String) {
    DESPINA("Despina", "Despina", "suave y serena"),
    KORE("Kore", "Kore", "firme y segura"),
    ERINOME("Erinome", "Erinome", "clara y precisa"),
    GACRUX("Gacrux", "Gacrux", "madura y tranquila"),
    ACHERNAR("Achernar", "Achernar", "suave y cercana"),
    SULAFAT("Sulafat", "Sulafat", "cálida"),
    VINDEMIATRIX("Vindemiatrix", "Vindemiatrix", "amable y pausada"),
    LEDA("Leda", "Leda", "joven")
}

/** Estilo de habla (instrucción que recibe la voz de Gemini). */
enum class VoiceStylePreset(val label: String, val style: String) {
    IA_SERENA(
        "IA serena (estilo E.D.I.T.H.)",
        "Voz femenina de asistente de inteligencia artificial avanzada: serena, clara, segura y precisa, " +
            "con un toque de calidez. Ritmo pausado y uniforme, sin exagerar las emociones, " +
            "como una IA que habla al oído por un auricular. Español latinoamericano neutro."
    ),
    NATURAL(
        "Natural",
        "Habla de forma natural y amable, como una persona tranquila conversando. Español latinoamericano neutro."
    ),
    ENERGICA(
        "Enérgica",
        "Habla con energía y buen ánimo, de forma clara y un poco más rápida. Español latinoamericano neutro."
    )
}

/**
 * Habla con la voz de Gemini (texto → voz con IA). Suena mucho más natural que
 * la voz del celular y sigue instrucciones de estilo ("serena", "pausada"…).
 *
 * El audio llega por partes (streaming) y se reproduce mientras llega. Opcionalmente
 * le pone un efecto "de IA" (un poco de brillo y un eco muy suave).
 */
@OptIn(PublicPreviewAPI::class) // la voz de Gemini (TTS) todavía es una función en versión de prueba
class GeminiVoice(private val scope: CoroutineScope) {

    companion object {
        const val TTS_MODEL = "gemini-3.8-flash-tts"
        private const val SAMPLE_RATE = 24_000
    }

    /** Callbacks hacia el motor de Even. Se llaman en el hilo principal. */
    var onStart: () -> Unit = {}
    var onDone: () -> Unit = {}
    var onError: (text: String, error: Exception) -> Unit = { _, _ -> }

    /** 0..1: volumen actual de la voz (para el círculo). */
    @Volatile
    var level = 0f
        private set

    private val queue = Channel<Request>(Channel.UNLIMITED)
    private var worker: Job? = null
    private var currentTrack: AudioTrack? = null
    private val models = mutableMapOf<String, GenerativeModel>()

    /**
     * Una frase para decir. Su audio se empieza a generar EN CUANTO llega
     * (aunque todavía esté sonando la frase anterior), y se guarda en [audio]
     * hasta que le toque sonar. Así no hay pausas entre frases.
     */
    private class Request(val text: String, val aiEffect: Boolean) {
        val audio = Channel<ByteArray>(Channel.UNLIMITED)
        var producer: Job? = null
    }

    /** Frases que se están preparando o esperando turno (para poder cancelarlas). */
    private val inFlight = mutableListOf<Request>()

    fun speak(text: String, voice: GeminiVoiceOption, style: VoiceStylePreset, aiEffect: Boolean) {
        val request = Request(text, aiEffect)
        // 1. Empezar a generar el audio YA, en paralelo.
        request.producer = scope.launch(Dispatchers.IO) {
            try {
                val prompt = content { text(text, speechMetadata = SpeechMetadata(style = style.style)) }
                model(voice.apiName).generateContentStream(prompt).collect { chunk ->
                    chunk.candidates.firstOrNull()?.content?.parts.orEmpty()
                        .filterIsInstance<InlineDataPart>()
                        .forEach { request.audio.send(it.inlineData) }
                }
                request.audio.close()
            } catch (e: kotlinx.coroutines.CancellationException) {
                request.audio.close()
                throw e
            } catch (e: Exception) {
                request.audio.close(e) // el reproductor verá el error al llegar a esta frase
            }
        }
        synchronized(inFlight) { inFlight += request }
        // 2. Ponerla en la fila para sonar después de las anteriores.
        ensureWorker()
        queue.trySend(request)
    }

    /** Corta la voz al instante y descarta lo que faltaba (también lo que se estaba preparando). */
    fun stop() {
        while (queue.tryReceive().isSuccess) { /* vaciar la cola */ }
        synchronized(inFlight) {
            inFlight.forEach { it.producer?.cancel() }
            inFlight.clear()
        }
        worker?.cancel()
        worker = null
        currentTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.release()
            }
        }
        currentTrack = null
        level = 0f
    }

    private fun ensureWorker() {
        if (worker?.isActive == true) return
        worker = scope.launch(Dispatchers.IO) {
            for (request in queue) {
                try {
                    withContext(Dispatchers.Main) { onStart() }
                    play(request)
                    withContext(Dispatchers.Main) { onDone() }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("SmartGlassesAI", "Voz de Gemini", e)
                    withContext(Dispatchers.Main) { onError(request.text, e) }
                } finally {
                    synchronized(inFlight) { inFlight.remove(request) }
                }
            }
        }
    }

    private fun model(voice: String): GenerativeModel = synchronized(models) {
        models.getOrPut(voice) {
            Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                modelName = TTS_MODEL,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(voice))
                }
            )
        }
    }

    /** Reproduce el audio de una frase (el que ya se preparó y el que siga llegando). */
    private suspend fun play(request: Request) {
        val track = newTrack()
        currentTrack = track
        val effects = if (request.aiEffect) attachAiEffect(track) else emptyList()
        var framesWritten = 0L
        try {
            track.play()
            for (pcm in request.audio) { // si la generación falló, aquí se lanza el error
                level = rms(pcm)
                track.write(pcm, 0, pcm.size) // se bloquea al ritmo de la reproducción
                framesWritten += pcm.size / 2
            }
            // Esperar a que termine de sonar lo que quedó en el buffer.
            while (currentTrack === track && track.playbackHeadPosition < framesWritten) {
                delay(40)
            }
        } finally {
            level = 0f
            effects.forEach { runCatching { it.release() } }
            if (currentTrack === track) {
                runCatching { track.stop(); track.release() }
                currentTrack = null
            }
        }
    }

    private fun newTrack(): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE / 5 * 2)) // ~200 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /**
     * Efecto "de IA": realza un poco los agudos (voz más nítida, tipo auricular)
     * y añade un eco muy suave de habitación pequeña.
     */
    private fun attachAiEffect(track: AudioTrack): List<android.media.audiofx.AudioEffect> {
        val effects = mutableListOf<android.media.audiofx.AudioEffect>()
        try {
            val eq = Equalizer(0, track.audioSessionId)
            val (minLevel, maxLevel) = eq.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
            for (band in 0 until eq.numberOfBands) {
                val centerHz = eq.getCenterFreq(band.toShort()) / 1000
                val gain = when {
                    centerHz < 200 -> -300         // menos graves: más "digital"
                    centerHz in 2000..6000 -> 400  // más presencia y claridad
                    centerHz > 6000 -> 250         // un poco de brillo
                    else -> 0
                }.coerceIn(minLevel, maxLevel)
                eq.setBandLevel(band.toShort(), gain.toShort())
            }
            eq.setEnabled(true)
            effects += eq
        } catch (e: Exception) {
            Log.w("SmartGlassesAI", "Ecualizador no disponible", e)
        }
        try {
            val reverb = PresetReverb(0, 0)
            reverb.preset = PresetReverb.PRESET_SMALLROOM
            reverb.setEnabled(true)
            track.attachAuxEffect(reverb.id)
            track.setAuxEffectSendLevel(0.18f)
            effects += reverb
        } catch (e: Exception) {
            Log.w("SmartGlassesAI", "Eco no disponible", e)
        }
        return effects
    }

    /** Volumen (0..1) de un trozo de audio PCM de 16 bits. */
    private fun rms(pcm: ByteArray): Float {
        if (pcm.size < 2) return 0f
        var sum = 0.0
        var i = 0
        var n = 0
        while (i + 1 < pcm.size) {
            val sample = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            val s = sample.toShort().toDouble() / Short.MAX_VALUE
            sum += s * s
            i += 8 // basta con una de cada 4 muestras
            n++
        }
        return (sqrt(sum / maxOf(n, 1)) * 3.0).toFloat().coerceIn(0f, 1f)
    }
}
