package app.ocmobile.data

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import app.ocmobile.Graph
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/** Espera "Oye Destino" con Vosk, sin internet (salvo la primera descarga del modelo). */
object Wake {
    private const val NAME = "vosk-model-small-es-0.42"
    private var model: Model? = null

    private fun names(): List<String> = listOf(Graph.prefs.wakeName1, Graph.prefs.wakeName2)
        .map { it.lowercase().replace(Regex("[^a-záéíóúüñ ]"), "").trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf("destino") }

    /** Lo que activa: «oye nombre» si se exige el «Oye», o solo el nombre. */
    fun phrases(): List<String> = names().map { if (Graph.prefs.wakeOye) "oye $it" else it }

    /** ¿Suena música o un vídeo? Entonces se pide «Oye» y se es más estricto. */
    private fun mediaPlaying(): Boolean =
        Graph.app.getSystemService(AudioManager::class.java)?.isMusicActive == true

    /**
     * Solo vale si lo oído es la frase casi sola (como mucho una palabra más). Una canción o un vídeo
     * sueltan frases largas donde de vez en cuando cae el nombre: eso no debe activar.
     */
    private fun matches(heard: String, wanted: List<String>, extra: Int = 1): Boolean {
        val words = heard.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return wanted.any { p -> p in heard && words.size - p.split(' ').size <= extra }
    }

    /** Lo que Vosk puede reconocer: siempre las dos formas, para que «oye destino» no se confunda con otra cosa. */
    private fun grammar(): List<String> = names().flatMap { listOf(it, "oye $it") }

    private fun load(): Model {
        model?.let { return it }
        val root = Graph.app.filesDir
        val dir = File(root, NAME)
        if (!dir.isDirectory) {
            val tmp = File(root, "vosk-tmp")
            tmp.deleteRecursively()
            val req = Request.Builder().url("https://alphacephei.com/vosk/models/$NAME.zip").build()
            OkHttpClient().newCall(req).execute().use { r ->
                check(r.isSuccessful) { "No pude descargar el modelo (${r.code})" }
                ZipInputStream(r.body.byteStream()).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        val f = File(tmp, e.name)
                        check(f.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) { "Zip no válido" }
                        if (e.isDirectory) f.mkdirs() else {
                            f.parentFile?.mkdirs()
                            f.outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
            }
            check(File(tmp, NAME).renameTo(dir)) { "No pude guardar el modelo" }
            tmp.deleteRecursively()
        }
        return Model(dir.absolutePath).also { model = it }
    }

    /**
     * Vuelve cuando oye la frase. Suelta el micrófono mientras hay una llamada.
     * [interrupt]: se usa mientras la burbuja habla, para cortarla diciendo el nombre; ahí la música que suena
     * es la propia voz, así que no se exige «Oye», y se usa la fuente del micrófono con cancelación de eco.
     */
    @SuppressLint("MissingPermission")
    suspend fun await(interrupt: Boolean = false, onReady: () -> Unit = {}) = withContext(Dispatchers.IO) {
        val m = load()
        withContext(Dispatchers.Main) { onReady() }
        while (true) {
            coroutineContext.ensureActive()
            if (Sounds.inCall) { delay(500); continue }
            val phrases = phrases()
            val recognizer = Recognizer(m, 16000f, org.json.JSONArray(grammar() + "[unk]").toString())
            val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val src = if (interrupt) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val rec = AudioRecord(src, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 12800))
            try {
                check(rec.state == AudioRecord.STATE_INITIALIZED) { "No pude abrir el micrófono" }
                rec.startRecording()
                val buf = ShortArray(3200)
                while (!Sounds.inCall) {
                    coroutineContext.ensureActive()
                    val n = rec.read(buf, 0, buf.size)
                    check(n > 0) { "El micrófono dejó de responder" }
                    // solo el resultado final: los parciales se activan con demasiada facilidad
                    if (recognizer.acceptWaveForm(buf, n)) {
                        val heard = org.json.JSONObject(recognizer.result).optString("text")
                        val ok = if (interrupt) matches(heard, phrases, extra = 2)
                        else matches(heard, if (mediaPlaying()) names().map { "oye $it" } else phrases)
                        if (ok) return@withContext
                    }
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
                recognizer.close()
            }
        }
    }
}
