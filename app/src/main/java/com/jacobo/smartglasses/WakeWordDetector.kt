package com.jacobo.smartglasses

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Detecta «Hola Even» SIN pausar la música.
 *
 * El reconocimiento de voz de Google pide el "foco de audio" cada vez que
 * empieza a escuchar, y eso pausa Spotify, YouTube, etc. Este detector usa
 * Vosk: reconoce la voz dentro del celular (sin internet), lee el micrófono
 * directamente y no toca la música.
 *
 * La primera vez descarga el modelo de español (unos 40 MB).
 */
class WakeWordDetector(private val context: Context, private val scope: CoroutineScope) {

    enum class ModelState { MISSING, DOWNLOADING, READY, ERROR }

    companion object {
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip"
        private const val SAMPLE_RATE = 16000.0f

        /** Cómo puede entender Vosk la palabra "Even". */
        private val NAME_WORDS = setOf("even", "iven", "ivan", "eben", "iben", "evan", "heaven", "iven", "ebben")

        /** Frases de dos palabras que también cuentan ("hola y ven" ≈ "hola Even"). */
        private val NAME_PHRASES = listOf("y ven", "e ven", "i ven", "he ven")
    }

    var modelState by mutableStateOf(ModelState.MISSING)
        private set

    /** 0..1 mientras se descarga el modelo. */
    var downloadProgress by mutableFloatStateOf(0f)
        private set

    /** Lo último que oyó (para revisar si entiende bien "Even"). */
    var lastHeard by mutableStateOf("")
        private set

    var running by mutableStateOf(false)
        private set

    private val modelDir = File(context.filesDir, "vosk-es")
    private var model: Model? = null
    private var service: SpeechService? = null
    private var generation = 0

    init {
        if (File(modelDir, "conf").exists()) modelState = ModelState.READY
    }

    /**
     * Empieza a escuchar. Cuando oye "Even", llama a [onDetected] con lo que
     * dijiste después del nombre ("hola even abre youtube" → "abre youtube").
     */
    fun start(onDetected: (String) -> Unit) {
        if (running) return
        running = true
        val myGeneration = ++generation
        scope.launch {
            if (!ensureModel()) {
                running = false
                return@launch
            }
            val loaded = model ?: withContext(Dispatchers.IO) {
                try {
                    Model(modelDir.absolutePath)
                } catch (e: Exception) {
                    Log.e("SmartGlassesAI", "No se pudo cargar el modelo de Vosk", e)
                    null
                }
            }
            if (loaded == null) {
                modelState = ModelState.ERROR
                running = false
                return@launch
            }
            model = loaded
            if (myGeneration != generation || !running) return@launch // se detuvo mientras cargaba
            try {
                val recognizer = Recognizer(loaded, SAMPLE_RATE)
                val speech = SpeechService(recognizer, SAMPLE_RATE)
                service = speech
                speech.startListening(object : RecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {}

                    override fun onResult(hypothesis: String?) {
                        handle(hypothesis, onDetected)
                    }

                    override fun onFinalResult(hypothesis: String?) {
                        handle(hypothesis, onDetected)
                    }

                    override fun onError(exception: Exception?) {
                        Log.e("SmartGlassesAI", "Vosk", exception)
                        stop()
                    }

                    override fun onTimeout() {}
                })
            } catch (e: Exception) {
                Log.e("SmartGlassesAI", "No se pudo iniciar Vosk", e)
                running = false
            }
        }
    }

    fun stop() {
        generation++
        running = false
        val s = service ?: return
        service = null
        try {
            s.stop()
            s.shutdown()
        } catch (_: Exception) {
        }
    }

    private fun handle(json: String?, onDetected: (String) -> Unit) {
        if (!running || json.isNullOrBlank()) return
        val text = try {
            JSONObject(json).optString("text")
        } catch (_: Exception) {
            ""
        }
        if (text.isBlank()) return
        lastHeard = text
        val after = textAfterName(text) ?: return
        stop()
        onDetected(after)
    }

    /** "hola even abre youtube" → "abre youtube". Si no dijo "Even", null. */
    private fun textAfterName(text: String): String? {
        val normalized = PhoneActions.normalize(text)
        val words = normalized.split(' ')
        val index = words.indexOfFirst { it in NAME_WORDS }
        if (index >= 0) return words.drop(index + 1).joinToString(" ")
        for (phrase in NAME_PHRASES) {
            val at = normalized.indexOf("hola $phrase")
            if (at >= 0) return normalized.substring(at + "hola $phrase".length).trim()
        }
        return null
    }

    // ----- Descarga del modelo -----

    /** Descarga el modelo si falta. Devuelve true si está listo. */
    suspend fun ensureModel(): Boolean {
        if (modelState == ModelState.READY) return true
        if (modelState == ModelState.DOWNLOADING) return false
        modelState = ModelState.DOWNLOADING
        downloadProgress = 0f
        val ok = withContext(Dispatchers.IO) {
            try {
                download()
                true
            } catch (e: Exception) {
                Log.e("SmartGlassesAI", "No se pudo descargar el modelo de Vosk", e)
                false
            }
        }
        modelState = if (ok) ModelState.READY else ModelState.ERROR
        return ok
    }

    private suspend fun download() {
        val zip = File(context.cacheDir, "vosk-es.zip")
        val tmpDir = File(context.filesDir, "vosk-tmp")
        tmpDir.deleteRecursively()

        // 1. Descargar el .zip
        val connection = URL(MODEL_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.connect()
        val total = connection.contentLengthLong
        connection.inputStream.use { input ->
            zip.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    done += n
                    if (total > 0) {
                        val p = (done.toFloat() / total).coerceIn(0f, 1f)
                        withContext(Dispatchers.Main) { downloadProgress = p * 0.9f }
                    }
                }
            }
        }

        // 2. Descomprimir
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val entry = zin.nextEntry ?: break
                val out = File(tmpDir, entry.name)
                // Seguridad: no escribir fuera de la carpeta
                if (!out.canonicalPath.startsWith(tmpDir.canonicalPath)) continue
                if (entry.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zin.copyTo(it) }
                }
            }
        }
        zip.delete()

        // 3. El zip trae una carpeta adentro (vosk-model-small-es-0.42): moverla a su lugar.
        val root = tmpDir.listFiles()?.firstOrNull { File(it, "conf").exists() } ?: tmpDir
        modelDir.deleteRecursively()
        if (!root.renameTo(modelDir)) {
            root.copyRecursively(modelDir, overwrite = true)
        }
        tmpDir.deleteRecursively()
        withContext(Dispatchers.Main) { downloadProgress = 1f }
    }
}
