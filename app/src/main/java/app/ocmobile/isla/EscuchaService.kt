package app.ocmobile.isla

import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.ocmobile.Graph
import app.ocmobile.R
import app.ocmobile.data.FishTts
import kotlinx.coroutines.launch
import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

class EscuchaService : Service() {
    companion object {
        @Volatile var activo = false
        @Volatile var oido = "Nada todavía"
        @Volatile var peticion = ""
        @Volatile var respuesta = ""
        @Volatile var volumen = 0
        const val ACCION_PARAR = "app.ocmobile.isla.PARAR"
    }
    @Volatile private var modeloVosk: Model? = null
    @Volatile private var hablandoFish = false
    private var hilo: Thread? = null
    private var lock: PowerManager.WakeLock? = null
    private val principal = Handler(Looper.getMainLooper())
    private var veces = 0
    @Volatile private var idPet = 0
    @Volatile private var fase = 0          // 0 espera "Destino", 1 escucha la peticion, 2 esperando a Groq
    @Volatile private var reabrir = false
    private var tts: TextToSpeech? = null
    @Volatile private var ttsListo = false
    @Volatile private var ocActivo = false

    override fun onBind(i: Intent?): IBinder? = null

    @SuppressLint("MissingPermission", "WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("escucha", "Escucha de Destino", NotificationManager.IMPORTANCE_LOW))
        val parar = PendingIntent.getService(this, 7,
            Intent(this, EscuchaService::class.java).setAction(ACCION_PARAR), PendingIntent.FLAG_IMMUTABLE)
        val aviso = Notification.Builder(this, "escucha")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Destino está escuchando")
            .setContentText("Di «Destino» y tu petición")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Detener", parar).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, aviso, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, aviso)
        if (intent?.action == ACCION_PARAR) {
            activo = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (activo) return START_NOT_STICKY
        lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "destiny:escucha").apply { acquire() }
        tts = TextToSpeech(this) { estado ->
            val m = tts
            if (estado == TextToSpeech.SUCCESS && m != null) {
                if (m.setLanguage(Locale("es", "CO")) < 0) m.setLanguage(Locale("es"))
                m.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        principal.post { if (fase == 0) IslaService.activo?.mostrar(Estado.ESPERA) }
                    }
                    override fun onError(id: String?) {
                        principal.post { if (fase == 0) IslaService.activo?.mostrar(Estado.ESPERA) }
                    }
                })
                ttsListo = true
            }
        }
        activo = true
        hilo = thread {
            try { escuchar() } catch (e: Exception) {
                Log.e("Destiny", "escucha", e)
                oido = "Error: ${e.message}"
                principal.post { IslaService.activo?.mostrar(Estado.ERROR) }
                activo = false
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun escuchar() {
        principal.post { IslaService.activo?.mostrar(Estado.PIENSA) }
        val carpeta = try {
            ModeloVoz.asegurar(this) { oido = it }
        } catch (e: Exception) {
            oido = "No pude preparar el modelo de voz: ${e.message}"
            principal.post { IslaService.activo?.mostrar(Estado.ERROR) }
            activo = false
            stopSelf()
            return
        }
        principal.post { IslaService.activo?.mostrar(Estado.ESPERA) }
        val modelo = Model(carpeta.absolutePath)
        modeloVosk = modelo
        val voz = Recognizer(modelo, 16000f, """["destino", "oye destino", "[unk]", "de", "del", "desde", "después", "decir", "deja", "dedo", "debe", "donde", "dos", "doy", "domingo", "día", "digo", "dice", "dinero", "dime", "da", "dame", "dar", "tiene", "tengo", "este", "esto", "estoy"]""")
        voz.setWords(true)
        val voz2 = Recognizer(modelo, 16000f)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 16384)
        val trozo = ShortArray(1600)
        val estableMin = 2          // trozos de 100 ms seguidos con "destino" para activar
        var parcial = ""
        var estable = 0
        var porParcial = false
        var falsas = 0
        val previo = ArrayDeque<ShortArray>()       // ultimo segundo de audio antes de activar
        val audioPet = ArrayList<ShortArray>()
        var ruido = 300f
        var inicioPet = 0L
        var silencio = 0
        var vozMs = 0
        var pedido = 0
        var hueco = false
        var maxVoz = 0f
        var ultimoInfo = 0L
        var nivelDestino = 0f
        var fuerte = 0
        var pausaMs = 500
        var umbralPref = 600
        var ultParcial = ""
        var cambios = 0
        var ultVisto = ""
        var respaldo = false
        fase = 0
        oido = "Nada todavía"
        try {
            mic.startRecording()
            while (activo) {
                val n = mic.read(trozo, 0, trozo.size)
                if (n <= 0) break
                var pico = 0
                var suma = 0.0
                for (i in 0 until n) {
                    val v = trozo[i].toInt()
                    pico = maxOf(pico, abs(v))
                    suma += v.toDouble() * v
                }
                val rms = sqrt(suma / n).toFloat()
                volumen = pico * 100 / 32768
                val ahora = SystemClock.elapsedRealtime()
                val copia = trozo.copyOf(n)
                if (fase != 0) {
                    audioPet.add(copia)
                    if (previo.isNotEmpty()) previo.clear()
                } else {
                    previo.addLast(copia)
                    if (previo.size > 10) previo.removeFirst()
                    val suena = hablandoFish || tts?.isSpeaking == true
                    if (!suena) {
                        if (rms <= ruido * 1.5f + 60f) {
                            ruido = ruido * 0.98f + rms * 0.02f
                            fuerte = 0
                        } else {
                            fuerte++       // sonido fuerte: si dura mas de 5 s ya es el nuevo fondo
                            ruido = if (fuerte > 50) ruido * 0.9f + minOf(rms, 2000f) * 0.1f else ruido * 0.995f
                        }
                    }
                }

                // 1) Vosk: solo la palabra de activacion
                var activar = false
                var cancelar = false
                if (voz.acceptWaveForm(trozo, n)) {
                    val r = JSONObject(voz.result)
                    val texto = r.optString("text")
                    parcial = ""
                    estable = 0
                    var seguridad = -1
                    val palabras = r.optJSONArray("result")
                    if (palabras != null) for (k in 0 until palabras.length()) {
                        val w = palabras.getJSONObject(k)
                        if (w.optString("word") == "destino") seguridad = (w.optDouble("conf", 0.0) * 100).toInt()
                    }
                    val bien = seguridad >= 80
                    val limpio = texto.trim().trim(',', '.', '!', '?', '¿', '¡')
                    if (porParcial) {
                        if (!bien) cancelar = true
                    } else if (limpio == "destino" || limpio == "oye destino" || limpio == "hola destino") {
                        if (bien) activar = true else oido = "Descartado (seguridad $seguridad%)"
                    }
                    porParcial = false
                } else {
                    val p = JSONObject(voz.partialResult).optString("partial")
                    val limpio = p.trim().trim(',', '.', '!', '?', '¿', '¡')
                    if (limpio == "destino" || limpio == "oye destino" || limpio == "hola destino") {
                        estable = if (p == parcial) estable + 1 else 1
                    } else estable = 0
                    parcial = p
                    if (estable >= estableMin && !porParcial && fase == 0) {
                        activar = true
                        porParcial = true
                    }
                }

                var nuevo = false
                if (activar && fase == 0) {
                    nuevo = true
                    veces++
                    oido = (if (porParcial) "Destino rápido" else "Destino") +
                        " (detecciones: $veces, falsas: $falsas)"
                    val pref = getSharedPreferences("isla", MODE_PRIVATE)
                    pausaMs = pref.getInt("pausa2", 700)
                    umbralPref = pref.getInt("umbral", 600)
                    idPet++
                    audioPet.clear()
                    audioPet.addAll(previo)
                    nivelDestino = 0f
                    for (c in previo) {
                        var s2 = 0.0
                        for (v in c) s2 += v.toDouble() * v
                        val r2 = sqrt(s2 / c.size).toFloat()
                        if (r2 > nivelDestino) nivelDestino = r2
                    }
                    inicioPet = ahora
                    silencio = 0; vozMs = 0; pedido = 0; hueco = false; maxVoz = 0f
                    cambios = 0; ultVisto = ""; respaldo = false; ultParcial = ""
                    voz2.finalResult
                    reabrir = false
                    fase = 1
                    pararVoz()                        // "Destino" corta la voz y lo que esté haciendo el agente
                    if (ocActivo) { ocActivo = false; Asistente.interrumpir() }
                    vibrar()
                    principal.post { IslaService.activo?.mostrar(Estado.ESCUCHA) }
                }
                if (cancelar && fase != 0) {
                    fase = 0
                    idPet++
                    falsas++
                    oido = "Falsa alarma cancelada (falsas: $falsas)"
                    principal.post { IslaService.activo?.mostrar(Estado.ESPERA) }
                }

                // 2) Peticion: fin de frase por silencio, sin Vosk
                if (fase != 0 && !nuevo) {
                    if (reabrir) {
                        reabrir = false
                        hueco = true; pedido = 0; silencio = 0; vozMs = 0
                        inicioPet = ahora
                        ultParcial = ""
                        voz2.finalResult
                    }
                    // [asistente_f1] voz por volumen, no por Vosk
                    val umbral = maxOf(ruido * 1.8f + 80f, nivelDestino * 0.2f, 200f)
                    if (rms > maxVoz) maxVoz = rms
                    val hablando = rms > umbral
                    if (hablando) cambios++
                    ultVisto = if (hablando) "voz" else ""
                    if (hablando) {
                        silencio = 0
                        vozMs += 100
                        if (hueco) pedido += 100 else if (vozMs > 600) pedido = vozMs
                        if (fase == 2) {            // sigues hablando: se descarta el envio anterior
                            idPet++
                            fase = 1
                            principal.post { IslaService.activo?.mostrar(Estado.ESCUCHA) }
                        }
                    } else {
                        silencio += 100
                        if (silencio >= 200) hueco = true
                    }
                    if (fase == 1) {
                        val nivel = (pico / 3000f).coerceIn(0f, 1f)
                        principal.post { IslaService.activo?.nivel(nivel) }
                        if (ahora - ultimoInfo > 400) {
                            ultimoInfo = ahora
                            oido = "Escuchando tu petición… voz ${vozMs} ms, válido ${pedido} ms, " +
                                "silencio ${silencio} ms, Vosk [${ultVisto}], rms ${rms.toInt()} (mínimo ${umbral.toInt()}, tu Destino ${nivelDestino.toInt()}, pausa ${pausaMs} ms)"
                        }
                        val forzar = ahora - inicioPet > 20000
                        if (pedido >= 350 && (silencio >= maxOf(pausaMs, 700) || forzar)) {
                            fase = 2
                            val miId = idPet
                            val partes = audioPet.toList()
                            principal.post { IslaService.activo?.mostrar(Estado.PIENSA) }
                            val pausa = pausaMs
                            thread { transcribir(partes, miId, pausa) }
                        } else if (!respaldo && pedido < 300 && ahora - inicioPet > 4000) {
                            respaldo = true            // Vosk no vio voz: que Groq decida si hubo algo
                            fase = 2
                            val miId = idPet
                            val partes = audioPet.toList()
                            principal.post { IslaService.activo?.mostrar(Estado.PIENSA) }
                            val pausa = pausaMs
                            thread { transcribir(partes, miId, pausa) }
                        } else if (pedido < 300 && ahora - inicioPet > 8000) {
                            fase = 0
                            idPet++
                            oido = "No te oí nada después de Destino (volumen mínimo ${umbral.toInt()}, ruido ${ruido.toInt()}, tu voz llegó a ${maxVoz.toInt()}, tu Destino sonó a ${nivelDestino.toInt()}) [v26] Vosk oyó: ${ultVisto} | cambios: ${cambios}"
                            principal.post { IslaService.activo?.mostrar(Estado.ESPERA) }
                        }
                    }
                }
            }
        } finally {
            fase = 0
            mic.release()
            voz.close()
            voz2.close()
            modeloVosk = null
            modelo.close()
            activo = false
        }
    }

    /** Texto del audio con el modelo de Vosk que ya está cargado (sin internet ni clave). */
    private fun vosk(pcm: ShortArray): String {
        val m = modeloVosk ?: return ""
        val r = Recognizer(m, 16000f)
        try {
            var i = 0
            while (i < pcm.size) {
                val n = minOf(4000, pcm.size - i)
                r.acceptWaveForm(pcm.copyOfRange(i, i + n), n)
                i += n
            }
            return JSONObject(r.finalResult).optString("text")
        } finally {
            r.close()
        }
    }

    /** Groq si hay clave guardada (entiende mucho mejor); si no, Vosk en el teléfono. */
    private fun transcribir(partes: List<ShortArray>, miId: Int, pausa: Int) {
        val clave = getSharedPreferences("isla", MODE_PRIVATE).getString("groq", "") ?: ""
        val t0 = SystemClock.elapsedRealtime()
        var crudo = ""
        var fallo: String? = null
        try {
            var total = 0
            partes.forEach { total += it.size }
            val pcm = ShortArray(total)
            var pos = 0
            partes.forEach { it.copyInto(pcm, pos); pos += it.size }
            crudo = if (clave.isNotBlank()) Groq.transcribir(clave, Groq.wav(pcm)) else vosk(pcm)
        } catch (e: Exception) {
            fallo = e.message ?: e.javaClass.simpleName
        }
        val ms = SystemClock.elapsedRealtime() - t0
        val err = fallo
        val texto = Groq.quitarClave(crudo)
        val oyo = crudo.trim()
        principal.post {
            if (miId != idPet || fase != 2) return@post
            if (err != null) {
                fase = 0
                oido = "No pude transcribir: $err"
                IslaService.activo?.mostrar(Estado.ERROR)
                principal.postDelayed({
                    if (miId == idPet && fase == 0) IslaService.activo?.mostrar(Estado.ESPERA)
                }, 1500)
            } else if (texto.isEmpty()) {
                oido = if (oyo.isEmpty()) "No oí voz; sigo escuchando…"
                       else "Solo oí “$oyo”; sigo escuchando…"
                reabrir = true
                fase = 1
                IslaService.activo?.mostrar(Estado.ESCUCHA)
            } else {
                fase = 0
                peticion = texto
                oido = "Petición: $texto (${if (clave.isNotBlank()) "Groq" else "Vosk"} $ms ms) → Destino…"
                IslaService.activo?.mostrar(Estado.PIENSA)
                preguntarDestino(texto, miId)
            }
        }
    }

    /** Manda la frase al agente de Destino (el OpenCode de la propia app) y dice lo que responda. */
    private fun preguntarDestino(texto: String, miId: Int) {
        ocActivo = true
        val t0 = SystemClock.elapsedRealtime()
        Graph.scope.launch {
            val r = runCatching { Asistente.preguntar(this@EscuchaService, texto) }
            ocActivo = false
            if (miId != idPet) return@launch
            val seg = String.format(Locale.US, "%.1f", (SystemClock.elapsedRealtime() - t0) / 1000.0)
            r.onSuccess { resp ->
                if (resp.isBlank()) {
                    oido = "El agente no dijo nada ($seg s)"
                    IslaService.activo?.mostrar(Estado.ESPERA)
                } else {
                    respuesta = resp
                    oido = "Respuesta: $resp ($seg s)"
                    hablar(resp, miId)
                }
            }.onFailure { e ->
                oido = "El agente falló: ${e.message ?: e.javaClass.simpleName}"
                IslaService.activo?.mostrar(Estado.ERROR)
                principal.postDelayed({
                    if (miId == idPet && fase == 0) IslaService.activo?.mostrar(Estado.ESPERA)
                }, 1500)
            }
        }
    }

    /** Fish Audio (el de Ajustes → Voz de Destino) si está activo para llamadas; si no, la voz de Android. */
    private fun hablar(texto: String, miId: Int) {
        val limpio = limpiarParaVoz(texto)
        if (!FishTts.enabledCall) { hablarAndroid(limpio); return }
        hablandoFish = true
        IslaService.activo?.mostrar(Estado.HABLA)
        FishTts.speak(applicationContext, limpio, {
            hablandoFish = false
            if (miId == idPet && fase == 0) IslaService.activo?.mostrar(Estado.ESPERA)
        }) { msg ->
            hablandoFish = false
            oido = "$oido | Fish Audio falló: $msg (uso la voz de Android)"
            if (miId == idPet) hablarAndroid(limpio)
        }
    }

    private fun pararVoz() {
        tts?.stop()
        FishTts.stop()
        hablandoFish = false
    }

    private fun hablarAndroid(texto: String) {
        val m = tts
        if (m == null || !ttsListo) {
            IslaService.activo?.mostrar(Estado.ESPERA)
            return
        }
        IslaService.activo?.mostrar(Estado.HABLA)
        m.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "resp")
    }

    private fun limpiarParaVoz(t: String): String =
        t.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "\$1")
            .replace(Regex("[*_`#>|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim().take(900)

    private fun vibrar() {
        getSystemService(Vibrator::class.java)
            .vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    override fun onDestroy() {
        activo = false
        fase = 0
        pararVoz()
        tts?.shutdown()
        hilo?.join(500)
        lock?.release()
        IslaService.activo?.mostrar(Estado.ESPERA)
        super.onDestroy()
    }
}
