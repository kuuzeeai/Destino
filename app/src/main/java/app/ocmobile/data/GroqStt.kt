package app.ocmobile.data

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.ocmobile.Graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Escucha sin SpeechRecognizer (sin pitidos): graba con AudioRecord, detecta cuándo dejas de hablar
 * y manda ese audio a Groq (Whisper). El silencio no se envía.
 */
class GroqListener {
    private var job: Job? = null
    @Volatile private var finishNow = false

    fun start(
        scope: CoroutineScope,
        onLevel: (Float) -> Unit,
        onTranscribing: () -> Unit,
        onText: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        cancel()
        finishNow = false
        job = scope.launch {
            try {
                val pcm = withContext(Dispatchers.IO) { record(onLevel) }
                onLevel(0f)
                if (pcm == null) { onText(""); return@launch }
                onTranscribing()
                val text = withContext(Dispatchers.IO) { transcribe(wav(pcm)) }
                onText(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onLevel(0f)
                onError(e.message ?: "No pude escuchar")
            }
        }
    }

    /** Dejar de grabar ya y transcribir lo dicho. */
    fun finish() { finishNow = true }

    fun cancel() { job?.cancel(); job = null }

    /** Devuelve el audio de una frase, o null si no se oyó voz. */
    @SuppressLint("MissingPermission")
    private fun CoroutineScope.record(onLevel: (Float) -> Unit): ByteArray? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 4),
        )
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "No pude abrir el micrófono" }
            rec.startRecording()
            val frame = ShortArray(FRAME)
            val before = ArrayDeque<ByteArray>() // un poco de audio previo para no cortar la primera sílaba
            val out = ByteArrayOutputStream()
            var noise = -1.0
            var voiced = 0
            var total = 0
            var run = 0
            var silence = 0
            var started = false
            while (!finishNow) {
                ensureActive()
                val n = rec.read(frame, 0, FRAME)
                check(n > 0) { "El micrófono dejó de responder" }
                var sum = 0.0
                for (i in 0 until n) sum += frame[i].toDouble() * frame[i]
                val rms = sqrt(sum / n)
                noise = if (noise < 0) rms.coerceIn(30.0, 600.0) else minOf(maxOf(rms, 30.0), noise * 1.02)
                val loud = rms > maxOf(noise * 3, 350.0)
                onLevel((rms / 4000).toFloat().coerceIn(0f, 1f))

                val bytes = ByteArray(n * 2)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(frame, 0, n)

                if (!started) {
                    before.addLast(bytes)
                    if (before.size > 6) before.removeFirst()
                    run = if (loud) run + 1 else 0
                    if (run >= 2) {
                        started = true
                        voiced = run
                        before.forEach { out.write(it) }
                    }
                } else {
                    out.write(bytes)
                    total++
                    if (loud) { voiced++; silence = 0 } else silence++
                    // 1,2 s de silencio cierra la frase; máximo 30 s
                    if (silence >= 12 || total >= 300) {
                        if (voiced >= 3) break
                        out.reset(); before.clear()
                        started = false; run = 0; silence = 0; total = 0; voiced = 0
                    }
                }
            }
            return if (started) out.toByteArray() else null
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    private fun wav(pcm: ByteArray): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        h.putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(pcm.size)
        return h.array() + pcm
    }

    private fun transcribe(audio: ByteArray): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "voz.wav", audio.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", "whisper-large-v3-turbo")
            .addFormDataPart("language", Speech.tag().substringBefore('-').lowercase())
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
            .build()
        val req = Request.Builder().url("https://api.groq.com/openai/v1/audio/transcriptions")
            .header("Authorization", "Bearer " + Graph.prefs.groqKey.trim())
            .post(body).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException(
                when (r.code) {
                    401 -> "Groq: la clave de API no es válida."
                    429 -> "Groq: llegaste al límite de uso. Espera un momento."
                    else -> "Groq falló (código ${r.code})."
                },
            )
            return JSONObject(r.body.string()).optString("text").trim()
        }
    }

    private companion object {
        const val RATE = 16000
        const val FRAME = 1600 // 100 ms
        val http by lazy {
            OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        }
    }
}
