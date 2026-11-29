package app.ocmobile.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/** Escucha siempre la palabra de activacion (offline, Vosk), toma tu frase, la manda al agente y responde con voz. */
class AssistantService : Service() {
    companion object {
        const val ACTION_STOP = "app.ocmobile.assistant.STOP"
        const val CH = "assistant"
        const val NID = 4417
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip"
        const val MODEL_DIR = "vosk-model-small-es-0.42"
        const val MUTED = "El micrófono manda silencio total: Android lo está bloqueando. Revisa el permiso de Micrófono y “Sin ahorro de batería”."
        @Volatile var running = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    private var adbOn = false
    private var cpuLock: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        AssistantPrefs.init(this)
        if (i?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val n = note("Iniciando...")
        if (Build.VERSION.SDK_INT >= 30) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NID, n)
        if (work == null) {
            running = true
            AssistantStatus.set { it.copy(stage = "Iniciando...", error = "", mic = 0f) }
            // con la pantalla apagada la CPU sigue despierta para oir la palabra de activacion
            cpuLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "destino:escucha").also { it.setReferenceCounted(false); it.acquire() }
            if (AssistantPrefs.eyes) IslandOverlay.show(this)
            // la isla del sistema (Actualizacion en vivo) sigue a las caras: sale al activarse y se va al dormir
            scope.launch {
                VoiceAssistant.face.collect { f ->
                    if (f == Face.Sleep) AssistantLive.hide(applicationContext)
                    else AssistantLive.show(applicationContext, f, AssistantStatus.info.value.stage)
                }
            }
            if (AssistantPrefs.adbAuto) { AdbWireless.start(this); adbOn = true }
            work = scope.launch(Dispatchers.Default) { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { cpuLock?.release() }
        work?.cancel()
        scope.cancel()
        if (adbOn) AdbWireless.stop()
        IslandOverlay.hide()
        AssistantLive.hide(this)
        AssistantStatus.set { it.copy(stage = "Apagado", mic = 0f) }
        VoiceAssistant.face.value = Face.Sleep
        super.onDestroy()
    }

    private fun note(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Asistente de voz", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, AssistantService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Asistente")
            .setContentText(text)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stop)
            .build()
    }

    private fun status(text: String) {
        AssistantStatus.set { it.copy(stage = text) }
        getSystemService(NotificationManager::class.java).notify(NID, note(text))
        val f = VoiceAssistant.face.value
        if (f != Face.Sleep) AssistantLive.show(applicationContext, f, text)
    }

    private var zeroMs = 0

    /** Nivel del micro y si capta algo. Si manda ceros mucho rato, Android lo tiene silenciado y se avisa. */
    private fun meter(rms: Double, peak: Int) {
        val lvl = (rms / 3000.0).coerceIn(0.0, 1.0).toFloat()
        val now = System.currentTimeMillis()
        if (peak == 0) zeroMs += 100 else zeroMs = 0
        val muted = zeroMs >= 5000
        AssistantStatus.set {
            it.copy(
                mic = lvl,
                soundAt = if (rms > 500) now else it.soundAt,
                error = when { muted -> MUTED; it.error == MUTED -> ""; else -> it.error },
            )
        }
    }

    private suspend fun fail(msg: String) {
        AssistantStatus.set { it.copy(error = msg) }
        VoiceAssistant.face.value = Face.Error
        status(msg)
        delay(5000)
        stopSelf()
    }

    private fun ensureModel(): File {
        val root = File(filesDir, "vosk")
        val dir = File(root, MODEL_DIR)
        if (File(dir, "ok").exists()) return dir
        root.mkdirs()
        status("Descargando modelo de voz (40 MB)...")
        val zip = File(cacheDir, "vosk-es.zip")
        OkHttpClient().newCall(Request.Builder().url(MODEL_URL).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP " + r.code)
            r.body.byteStream().use { i -> zip.outputStream().use { o -> i.copyTo(o) } }
        }
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val f = File(root, e.name)
                if (!f.canonicalPath.startsWith(root.canonicalPath)) error("zip invalido")
                if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { o -> z.copyTo(o) } }
                e = z.nextEntry
            }
        }
        zip.delete()
        File(dir, "ok").writeText("1")
        return dir
    }

    private fun bytesOf(buf: ShortArray, n: Int): ByteArray {
        val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) bb.putShort(buf[i])
        return bb.array()
    }

    /** Graba hasta que dejes de hablar (1.2 s de silencio) o pasen 15 s. */
    private suspend fun capture(rec: AudioRecord, buf: ShortArray): ByteArray? {
        VoiceAssistant.face.value = Face.Awake
        val out = ByteArrayOutputStream()
        var prev: ByteArray? = null
        var started = false
        var quiet = 0
        var total = 0
        while (currentCoroutineContext().isActive && total < 15_000) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) { delay(10); continue }
            total += 100
            var sum = 0.0
            for (i in 0 until n) sum += buf[i].toDouble() * buf[i].toDouble()
            val rms = Math.sqrt(sum / n)
            VoiceAssistant.level.value = (rms / 5000.0).coerceIn(0.0, 1.0).toFloat()
            val chunk = bytesOf(buf, n)
            if (rms > 1000) {
                if (!started) { started = true; VoiceAssistant.face.value = Face.Listening; prev?.let { out.write(it) } }
                quiet = 0
            } else if (started) quiet += 100
            if (started) out.write(chunk) else prev = chunk
            if (!started && total > 6000) break
            if (started && quiet >= 1200) break
        }
        VoiceAssistant.level.value = 0f
        return if (started) out.toByteArray() else null
    }

    private fun offline(model: Model, pcm: ByteArray): String {
        val r = Recognizer(model, 16000f)
        try {
            r.acceptWaveForm(pcm, pcm.size)
            return JSONObject(r.finalResult).optString("text").trim()
        } finally { r.close() }
    }

    private suspend fun loop() {
        val wake = AssistantPrefs.wake.trim().lowercase()
        val dir = try { ensureModel() } catch (e: Exception) { fail("No pude bajar el modelo de voz (¿hay internet?): " + (e.message ?: e.javaClass.simpleName)); return }
        status("Cargando el modelo de voz...")
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val (model, spotter) = try {
            val m = Model(dir.absolutePath)
            m to Recognizer(m, 16000f, JSONArray(listOf(wake, "[unk]")).toString())
        } catch (e: Exception) {
            runCatching { File(filesDir, "vosk").deleteRecursively() }
            fail("No pude cargar el modelo de voz (lo borré: se baja de nuevo al activar): " + (e.message ?: e.javaClass.simpleName)); return
        }
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 16000))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { spotter.close(); model.close(); fail("No pude abrir el micrófono (¿otra app lo está usando o falta el permiso?)"); return }
        status("Escuchando. Di: " + wake)
        rec.startRecording()
        // aviso de "ya te estoy escuchando": un destello de carita feliz en la isla
        VoiceAssistant.face.value = Face.Happy
        scope.launch { delay(1500); if (VoiceAssistant.face.value == Face.Happy) VoiceAssistant.face.value = Face.Sleep }
        val buf = ShortArray(1600)
        try {
            while (currentCoroutineContext().isActive) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { delay(20); continue }
                var sum = 0.0
                var peak = 0
                for (i in 0 until n) {
                    val v = buf[i].toInt()
                    sum += v.toDouble() * v
                    if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
                }
                meter(Math.sqrt(sum / n), peak)
                val hit = if (spotter.acceptWaveForm(buf, n)) spotter.result else spotter.partialResult
                if (!hit.contains(wake)) continue
                AssistantStatus.set { it.copy(wakeCount = it.wakeCount + 1) }
                spotter.reset()
                val pcm = capture(rec, buf)
                if (pcm == null) { VoiceAssistant.face.value = Face.Sleep; continue }
                rec.stop()
                VoiceAssistant.face.value = Face.Thinking
                val key = AssistantPrefs.groq.trim()
                var text = ""
                var groqNote = ""
                if (key.isNotEmpty()) text = runCatching { Stt.groq(key, pcm) }.getOrElse { groqNote = "Groq falló (" + (it.message ?: "sin respuesta") + "): usé la voz sin internet, que entiende peor."; "" }
                if (text.isBlank()) text = runCatching { offline(model, pcm) }.getOrDefault("")
                if (text.isBlank()) {
                    AssistantStatus.set { it.copy(error = groqNote.ifBlank { "Te oí, pero no entendí la frase. Habla más cerca o pon la clave de Groq." }) }
                    VoiceAssistant.face.value = Face.Error; delay(1200)
                } else {
                    AssistantStatus.set { it.copy(heard = text, error = groqNote) }
                    status("Tú: " + text.take(60))
                    withContext(Dispatchers.Main) { VoiceAssistant.ask(applicationContext, text) }
                }
                VoiceAssistant.face.value = Face.Sleep
                status("Escuchando. Di: " + wake)
                rec.startRecording()
                spotter.reset()
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
            spotter.close()
            model.close()
        }
    }
}
