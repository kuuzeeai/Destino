package app.ocmobile.data

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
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
import kotlin.math.abs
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
                val text = withContext(Dispatchers.IO) { transcribe(wav(boost(pcm))) }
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
        // Sensibilidad (Voice → Micrófono): 1 normal, 2 alta, 3 máxima. Más sensible = oye más lejos, pero también más ruido.
        val lv = Graph.prefs.micSens.toIntOrNull()?.coerceIn(1, 3) ?: 2
        val startFloor = doubleArrayOf(140.0, 70.0, 40.0)[lv - 1]
        val talkFloor = doubleArrayOf(90.0, 45.0, 28.0)[lv - 1]
        val startMul = doubleArrayOf(2.5, 2.0, 1.7)[lv - 1]
        val talkMul = doubleArrayOf(1.8, 1.5, 1.3)[lv - 1]
        // el control automático de ganancia del teléfono sube la voz lejana al grabar (si el aparato lo trae)
        var agc: AutomaticGainControl? = null
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "No pude abrir el micrófono" }
            if (lv >= 2 && AutomaticGainControl.isAvailable()) {
                agc = runCatching { AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = true } }.getOrNull()
            }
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
            var waited = 0
            while (!finishNow) {
                ensureActive()
                val n = rec.read(frame, 0, FRAME)
                check(n > 0) { "El micrófono dejó de responder" }
                var sum = 0.0
                for (i in 0 until n) sum += frame[i].toDouble() * frame[i]
                val rms = sqrt(sum / n)
                // Umbral adaptable: para empezar hay que superar bien el ruido; ya hablando basta con menos,
                // así las sílabas bajas no cuentan como silencio. El ruido solo sube mientras NO hay voz.
                if (noise < 0) noise = rms.coerceIn(30.0, 300.0)
                val loud = rms > (if (started) maxOf(noise * talkMul, talkFloor) else maxOf(noise * startMul, startFloor))
                noise = if (rms < noise) maxOf(rms, 30.0) else if (loud) noise else minOf(rms, noise * 1.02)
                onLevel((rms / 4000).toFloat().coerceIn(0f, 1f))

                val bytes = ByteArray(n * 2)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(frame, 0, n)

                if (!started) {
                    if (++waited >= 150) break // 15 s sin voz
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
                        if (voiced >= 4) break
                        out.reset(); before.clear()
                        started = false; run = 0; silence = 0; total = 0; voiced = 0
                    }
                }
            }
            return if (started) out.toByteArray() else null
        } finally {
            runCatching { rec.stop() }
            runCatching { agc?.release() }
            rec.release()
        }
    }

    /** Sube el volumen si la voz quedó baja (hasta 6, 10 o 14 veces según la sensibilidad); Whisper entiende mejor el audio fuerte. */
    private fun boost(pcm: ByteArray): ByteArray {
        val s = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var peak = 1
        for (i in 0 until s.limit()) peak = maxOf(peak, abs(s.get(i).toInt()))
        val most = floatArrayOf(6f, 10f, 14f)[(Graph.prefs.micSens.toIntOrNull() ?: 2).coerceIn(1, 3) - 1]
        val gain = (26000f / peak).coerceIn(1f, most)
        if (gain < 1.2f) return pcm
        val out = ByteBuffer.allocate(pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until s.limit()) out.putShort((s.get(i) * gain).toInt().coerceIn(-32768, 32767).toShort())
        return out.array()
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
            .addFormDataPart("response_format", "verbose_json")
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
            return clean(JSONObject(r.body.string()))
        }
    }

    /** Whisper inventa frases con ruido: se descartan los trozos dudosos y las muletillas de YouTube. */
    private fun clean(json: JSONObject): String {
        val parts = json.optJSONArray("segments") ?: return ""
        val text = (0 until parts.length()).map { parts.getJSONObject(it) }
            .filter {
                val noSpeech = it.optDouble("no_speech_prob", 0.0)
                val logprob = it.optDouble("avg_logprob", 0.0)
                logprob > -1.0 && !(noSpeech > 0.5 && logprob < -0.5)
            }
            .joinToString("") { it.optString("text") }.trim()
        val low = text.lowercase()
        val fake = listOf("suscríbete", "suscribete al canal", "subtítulos realizados", "amara.org", "gracias por ver")
        return if (text.length < 80 && fake.any { it in low }) "" else text
    }

    private companion object {
        const val RATE = 16000
        const val FRAME = 1600 // 100 ms
        val http by lazy {
            OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        }
    }
}
