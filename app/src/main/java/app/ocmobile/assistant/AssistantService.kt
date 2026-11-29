package app.ocmobile.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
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
        @Volatile var running = false
        fun prefs(c: Context) = c.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    private var overlay: IslandView? = null
    private var wm: WindowManager? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val n = note("Iniciando...")
        if (Build.VERSION.SDK_INT >= 30) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NID, n)
        if (work == null) {
            running = true
            showOverlay()
            work = scope.launch(Dispatchers.Default) { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        work?.cancel()
        scope.cancel()
        runCatching { overlay?.let { wm?.removeView(it) } }
        overlay = null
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
        getSystemService(NotificationManager::class.java).notify(NID, note(text))
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        val p = prefs(this)
        val d = resources.displayMetrics.density
        val v = IslandView(this)
        val lp = WindowManager.LayoutParams(
            (p.getInt("w", 170) * d).toInt(), (p.getInt("h", 40) * d).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = (p.getInt("y", 8) * d).toInt()
        v.visibility = View.GONE
        wm = getSystemService(WindowManager::class.java)
        runCatching { wm?.addView(v, lp); overlay = v }
        scope.launch { VoiceAssistant.face.collect { f -> v.face = f; v.visibility = if (f == Face.Sleep) View.GONE else View.VISIBLE } }
        scope.launch { VoiceAssistant.level.collect { l -> v.level = l } }
    }

    private suspend fun fail(msg: String) {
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
        val p = prefs(this)
        val wake = (p.getString("wake", "oye destino") ?: "oye destino").trim().lowercase()
        val dir = try { ensureModel() } catch (e: Exception) { fail("No pude bajar el modelo: " + e.message); return }
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val model = Model(dir.absolutePath)
        val spotter = Recognizer(model, 16000f, JSONArray(listOf(wake, "[unk]")).toString())
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 16000))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { spotter.close(); model.close(); fail("No pude abrir el microfono"); return }
        status("Escuchando. Di: " + wake)
        rec.startRecording()
        val buf = ShortArray(1600)
        try {
            while (currentCoroutineContext().isActive) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { delay(20); continue }
                val hit = if (spotter.acceptWaveForm(buf, n)) spotter.result else spotter.partialResult
                if (!hit.contains(wake)) continue
                spotter.reset()
                val pcm = capture(rec, buf)
                if (pcm == null) { VoiceAssistant.face.value = Face.Sleep; continue }
                rec.stop()
                VoiceAssistant.face.value = Face.Thinking
                val key = (p.getString("groq", "") ?: "").trim()
                var text = ""
                if (key.isNotEmpty()) text = runCatching { Stt.groq(key, pcm) }.getOrDefault("")
                if (text.isBlank()) text = runCatching { offline(model, pcm) }.getOrDefault("")
                if (text.isBlank()) {
                    VoiceAssistant.face.value = Face.Error; delay(1200)
                } else {
                    status("Tu: " + text.take(60))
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
