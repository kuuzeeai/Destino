package app.ocmobile.data

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import app.ocmobile.Graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * «Leer en voz alta» con Fish Audio (api.fish.audio/v1/tts): manda el texto con tu clave y el ID de la voz
 * y reproduce el mp3 que devuelve. Corta el texto en trozos y baja el siguiente mientras suena el anterior.
 * Gasta créditos de Fish Audio, no tokens del modelo.
 */
object FishTts {
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var player: MediaPlayer? = null

    /** Activo solo con clave y voz puestas. */
    val enabled: Boolean get() = Graph.prefs.fishKey.isNotBlank() && Graph.prefs.fishVoice.isNotBlank()

    /** Dónde habla: lecturas de respuestas y llamadas, con un interruptor cada uno en Ajustes → Voice. */
    val enabledRead: Boolean get() = enabled && Graph.prefs.fishRead
    val enabledCall: Boolean get() = enabled && Graph.prefs.fishCall

    fun stop() {
        job?.cancel(); job = null
        release()
    }

    private fun release() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    /** [onDone] al terminar de leer; [onError] con un mensaje corto si algo falla. */
    fun speak(ctx: Context, text: String, onDone: () -> Unit, onError: (String) -> Unit) {
        stop()
        val chunks = split(prepare(text), first = 300)
        if (chunks.isEmpty()) { onDone(); return }
        job = scope.launch {
            try {
                coroutineScope {
                    var next: Deferred<File> = async(Dispatchers.IO) { fetch(ctx, chunks[0]) }
                    for (i in chunks.indices) {
                        val file = next.await()
                        if (i + 1 < chunks.size) next = async(Dispatchers.IO) { fetch(ctx, chunks[i + 1]) }
                        play(file)
                    }
                }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.message ?: "Falló Fish Audio")
            }
        }
    }

    /** Sin bloques de código, enlaces ni signos de markdown; como mucho 4000 caracteres. */
    private fun prepare(t: String): String = t
        .replace(Regex("```[\\s\\S]*?```"), " Código omitido. ")
        .replace(Regex("\\[([^\\]]*)\\]\\((/|https?://)[^)]*\\)"), "$1")
        .replace(Regex("https?://\\S+"), "")
        .replace(Regex("[`*#>_|]"), "")
        .trim()
        .take(4000)

    /** El primer trozo es corto para que empiece a sonar pronto. */
    private fun split(t: String, first: Int, max: Int = 900): List<String> {
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        for (s in t.split(Regex("(?<=[.!?…\\n])\\s+"))) {
            val lim = if (out.isEmpty()) first else max
            if (cur.isNotEmpty() && cur.length + s.length + 1 > lim) { out += cur.toString().trim(); cur = StringBuilder() }
            if (s.length > max) s.chunked(max).forEach { out += it } else cur.append(s).append(' ')
        }
        if (cur.isNotBlank()) out += cur.toString().trim()
        return out.filter { it.isNotBlank() }
    }

    private fun fetch(ctx: Context, text: String): File {
        val p = Graph.prefs
        val body = JSONObject()
            .put("text", text)
            .put("reference_id", p.fishVoice.trim())
            .put("format", "mp3")
            .put("latency", "balanced")
            .toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("https://api.fish.audio/v1/tts")
            .header("Authorization", "Bearer " + p.fishKey.trim())
            .apply { if (p.fishModel.isNotBlank()) header("model", p.fishModel.trim()) }
            .post(body).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException(
                when (r.code) {
                    401 -> "Fish Audio: la clave de API no es válida."
                    402 -> "Fish Audio: sin saldo o tu plan no permite este modelo."
                    404, 422 -> "Fish Audio: revisa el ID de la voz (o el modelo)."
                    503 -> "Fish Audio está saturado. Intenta otra vez."
                    else -> "Fish Audio falló (código ${r.code})."
                },
            )
            val f = File.createTempFile("fish", ".mp3", ctx.cacheDir)
            r.body.byteStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            return f
        }
    }

    private suspend fun play(file: File) {
        try {
            suspendCancellableCoroutine<Unit> { c ->
                val mp = MediaPlayer()
                player = mp
                mp.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                mp.setDataSource(file.absolutePath)
                mp.setOnPreparedListener { it.start() }
                mp.setOnCompletionListener { if (c.isActive) c.resume(Unit) }
                mp.setOnErrorListener { _, w, e ->
                    if (c.isActive) c.resumeWithException(IllegalStateException("No pude reproducir el audio ($w/$e)."))
                    true
                }
                mp.prepareAsync()
            }
        } finally {
            release()
            file.delete()
        }
    }
}
