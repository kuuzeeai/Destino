package app.ocmobile.ui.screens

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import app.ocmobile.Graph
import app.ocmobile.data.CHAT_DIR
import app.ocmobile.data.Chat
import app.ocmobile.data.FishTts
import app.ocmobile.data.ActionLog
import app.ocmobile.data.GroqListener
import app.ocmobile.data.ScreenControl
import app.ocmobile.data.Sounds
import app.ocmobile.data.Speech
import app.ocmobile.data.Wake
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private enum class Stage { Idle, Listening, Thinking, Speaking, Error }

/** La llamada como bola flotante sobre otras apps: el mismo anillo de rayas del modo de voz. */
class BubbleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val listener = GroqListener()
    private var ring: RingView? = null
    private var tts: TextToSpeech? = null
    private var session: String? = null
    private var wake: Job? = null
    private var talk: Job? = null
    /** Lo que está sonando ahora; se completa cuando termina de hablar. */
    private var saying: CompletableDeferred<Boolean>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bubble", app.ocmobile.data.I18n.t("Burbuja de voz"), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        startForeground(
            7311,
            Notification.Builder(this, "bubble").setSmallIcon(app.ocmobile.R.drawable.ic_stat)
                .setContentTitle(app.ocmobile.data.I18n.t("Voz de Destino activa")).setContentText(app.ocmobile.data.I18n.t("Toca para apagarla"))
                .setContentIntent(stop).setOngoing(true).build(),
        )
        running = this
        tts = TextToSpeech(applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { scope.launch { saying?.complete(true) } }
                @Deprecated("api") override fun onError(id: String?) { scope.launch { saying?.complete(true) } }
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP || !android.provider.Settings.canDrawOverlays(this)) {
            if (intent?.action == STOP) Graph.prefs.wakeWord = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent.action == WAKE) {
            if (ring == null && wake?.isActive != true) waitWake()
        } else if (ring == null) {
            show(intent.getStringExtra("session"))
        }
        return START_NOT_STICKY
    }

    private fun waitWake() {
        wake = scope.launch {
            try {
                Wake.await { if (!Graph.prefs.wakeReady) { Graph.prefs.wakeReady = true; toast("Listo: di " + Wake.phrases().first()) } }
                show(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.message ?: "Falló la palabra de activación")
                Graph.prefs.wakeWord = false
                stopSelf()
            }
        }
    }

    /** Vuelve a esperar la frase con los nombres nuevos. */
    fun rearm() {
        val old = wake ?: return
        if (ring != null) return
        wake = scope.launch { old.cancelAndJoin(); waitWake() }
    }

    private fun show(id: String?) {
        val old = wake
        wake = null
        session = id
        Sounds.inBubble = true
        addRing()
        talk = scope.launch { old?.cancelAndJoin(); listen() }
    }

    /** Quita la bola; si la activación está encendida, vuelve a esperar la frase. */
    fun hide() {
        if (ring == null) return
        app.ocmobile.data.VoiceDay.end()
        talk?.cancel()
        listener.cancel()
        FishTts.stop()
        tts?.stop()
        removeRing()
        if (Graph.prefs.wakeWord) waitWake() else stopSelf()
    }

    private fun removeRing() {
        ring?.let { getSystemService(WindowManager::class.java).removeView(it) }
        ring = null
        Sounds.inBubble = false
    }

    override fun onDestroy() {
        running = null
        app.ocmobile.data.VoiceDay.end()
        scope.cancel()
        listener.cancel()
        FishTts.stop()
        tts?.stop(); tts?.shutdown()
        removeRing()
        super.onDestroy()
    }

    private fun stage(s: Stage) { ring?.stage = s }

    private fun toast(msg: String) = Toast.makeText(applicationContext, app.ocmobile.data.I18n.t(msg), Toast.LENGTH_LONG).show()

    private fun fail(msg: String) { stage(Stage.Error); toast(msg) }

    private fun listen() {
        if (Graph.prefs.groqKey.isBlank()) { fail("Falta la clave de Groq en Voice"); return }
        stage(Stage.Listening)
        listener.start(
            scope,
            onLevel = { v -> ring?.level = v },
            onTranscribing = { stage(Stage.Thinking) },
            onText = { t -> if (t.isNotBlank()) ask(t) else if (Graph.prefs.wakeWord) hide() else stage(Stage.Idle) },
            onError = { fail(it) },
        )
    }

    private fun ask(text: String) {
        stage(Stage.Thinking)
        talk = scope.launch {
            try {
                val id = session ?: app.ocmobile.data.VoiceDay.chat()
                app.ocmobile.data.VoiceDay.begin()
                val chat = Graph.chats.chat(id)
                if (chat.directory == null) chat.directory = Graph.chats.session(id)?.directory
                runCatching { chat.load() }
                val before = chat.messages.size
                Graph.chats.send(applicationContext, id, text, emptyList(), voice = VOICE_NOTE, agent = "build")
                // mientras el agente trabaja, va leyendo en voz alta sus avances; al terminar, lee la respuesta final
                var finished = false
                val narrator = async { narrate(chat, before) { finished } }
                withTimeoutOrNull(15_000) { Graph.chats.statuses.first { it[id] != null } }
                withTimeoutOrNull(10 * 60_000) { Graph.chats.statuses.first { it[id] == null } }
                delay(300)
                finished = true
                if (!narrator.await()) {
                    val err = chat.messages.drop(before).lastOrNull { !it.info.isUser }?.info?.errorMessage.orEmpty()
                    if (err.isNotBlank()) say(err)
                }
                listen()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Algo salió mal")
            }
        }
    }

    /**
     * Lee en voz alta, una tras otra, las frases que el agente va escribiendo entre paso y paso (los avances).
     * Un texto se lee cuando ya hay algo después (otra herramienta u otro texto); el último, cuando [finished].
     * Los avances se acortan; la respuesta final se lee entera. Devuelve si leyó algo.
     */
    private suspend fun narrate(chat: Chat, before: Int, finished: () -> Boolean): Boolean {
        val spoken = HashSet<String>()
        while (true) {
            val done = finished()
            val parts = chat.messages.drop(before).filter { !it.info.isUser }.flatMap { it.parts.toList() }
            val ready = if (done) parts else parts.dropLast(1)
            val next = ready.firstOrNull { it.type == "text" && it.id !in spoken && it.text.isNotBlank() }
            if (next != null) {
                spoken += next.id
                // la respuesta final (el último texto, ya terminada la tarea) se lee entera; los avances, acortados
                say(if (done && next === parts.lastOrNull { it.type == "text" }) next.text else brief(next.text))
                if (!finished()) stage(Stage.Thinking)
            } else if (done) {
                return spoken.isNotEmpty()
            } else delay(500)
        }
    }

    /** Las primeras frases de un avance, para que no se vuelva un discurso. */
    private fun brief(t: String, max: Int = 260): String {
        val s = t.trim()
        if (s.length <= max) return s
        val cut = s.take(max)
        val end = maxOf(cut.lastIndexOf('.'), cut.lastIndexOf('!'), cut.lastIndexOf('?'), cut.lastIndexOf('\n'))
        return if (end > 60) cut.take(end + 1) else cut
    }

    /** Habla y vuelve cuando termina. Mientras habla, decir el nombre la interrumpe (si la activación ya está lista). */
    private suspend fun say(text: String) {
        if (text.isBlank()) return
        stage(Stage.Speaking)
        val watch = if (Graph.prefs.wakeReady) scope.launch {
            try {
                Wake.await(interrupt = true)
                interrupt()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // sin interrupción por voz; sigue pudiéndose tocar la bola
            }
        } else null
        try {
            if (FishTts.enabledCall) {
                val ok = CompletableDeferred<Boolean>().also { saying = it }
                FishTts.speak(applicationContext, text, { ok.complete(true) }) { msg -> toast(msg); ok.complete(false) }
                if (ok.await()) return
            }
            val t = tts ?: return
            val clean = text.replace(Regex("```[\\s\\S]*?```"), " Código omitido. ").replace(Regex("[`*#>_|]"), "").take(2500)
            val done = CompletableDeferred<Boolean>().also { saying = it }
            Speech.applyVoice(t, clean)
            t.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "bubble")
            done.await()
        } finally {
            watch?.cancel()
            saying = null
        }
    }

    /** Corta lo que está diciendo y se pone a escuchar; la tarea del agente sigue en segundo plano. */
    private fun interrupt() {
        talk?.cancel(); talk = null
        FishTts.stop()
        tts?.stop()
        listen()
    }

    /** Stop: aborts what the agent is doing and blocks the screen tools until the user's next message. */
    private fun stopAgent() {
        ScreenControl.halted = true
        ActionLog.add("STOP: the user stopped the agent from the bubble")
        val id = session ?: Graph.prefs.voiceChatId.ifBlank { null }
        talk?.cancel(); talk = null
        FishTts.stop()
        tts?.stop()
        toast("Detenido")
        if (id != null) scope.launch { runCatching { Graph.api.abort(id, Graph.chats.chat(id).directory) } }
        listen()
    }

    private fun tapped() {
        when (ring?.stage) {
            Stage.Idle, Stage.Error -> listen()
            Stage.Listening -> listener.finish()
            Stage.Speaking -> interrupt()
            // mientras el agente trabaja, tocar la bola lo detiene todo
            Stage.Thinking -> if (talk?.isActive == true) stopAgent()
            else -> {}
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addRing() {
        val wm = getSystemService(WindowManager::class.java)
        val size = (68 * resources.displayMetrics.density).toInt()
        val lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val screen = resources.displayMetrics
            x = (screen.widthPixels * 0.887f).toInt() - size / 2
            y = (screen.heightPixels * 0.287f).toInt() - size / 2
        }
        val view = RingView(this)
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moved = false
        val close = Runnable { toast("Burbuja cerrada"); hide() }
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false
                    v.postDelayed(close, 800)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (moved || abs(dx) > slop || abs(dy) > slop) {
                        moved = true; v.removeCallbacks(close)
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        wm.updateViewLayout(v, lp)
                    }
                }
                MotionEvent.ACTION_UP -> { v.removeCallbacks(close); if (!moved) tapped() }
                MotionEvent.ACTION_CANCEL -> v.removeCallbacks(close)
            }
            true
        }
        wm.addView(view, lp)
        ring = view
    }

    companion object {
        private const val STOP = "app.ocmobile.bubble.STOP"
        private const val WAKE = "app.ocmobile.bubble.WAKE"
        /** Instrucción oculta para el agente cuando le hablas por la burbuja: frases cortas y avances habladas. */
        private const val VOICE_NOTE = "The user is talking to you by voice and your text is read aloud. " +
            "Reply in short, natural spoken sentences, with no markdown, lists, tables or code. " +
            "During a task that takes several steps, write one short sentence before each step or group of steps " +
            "saying what you are about to do or what you just found; each one is read aloud as a progress update. " +
            "Keep the final answer brief."
        var running: BubbleService? = null
            private set
        fun wake(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, BubbleService::class.java).setAction(WAKE))
        }
        fun start(ctx: Context, session: String?) {
            ctx.startForegroundService(Intent(ctx, BubbleService::class.java).putExtra("session", session))
        }
    }
}

/** El anillo de VoiceMode dibujado en una vista normal; claridad y movimiento según la etapa. */
private class RingView(ctx: Context) : View(ctx) {
    var stage = Stage.Idle
    var level = 0f
    private var smooth = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        val ph = (System.currentTimeMillis() % 2400L) / 2400f
        smooth += (level - smooth) * 0.3f
        val s = minOf(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val alpha = when (stage) {
            Stage.Idle -> 0.55f
            Stage.Listening -> 0.85f
            Stage.Thinking -> 0.6f
            Stage.Speaking -> 0.95f
            Stage.Error -> 0.7f
        }
        paint.strokeWidth = s * 0.02f
        val n = 56
        val r0 = s * 0.19f // las rayas nacen más adentro; el borde exterior queda donde estaba (0,26 + largo)
        val shake = if (stage == Stage.Error) sin(ph * 24 * PI).toFloat() * s * 0.02f else 0f
        for (i in 0 until n) {
            val a = i * 2 * PI / n
            val wave = sin(a * 3 + ph * 2 * PI).toFloat()
            val glow = (cos(a - ph * 2 * PI).toFloat() + 1f) / 2f
            val k = when (stage) {
                Stage.Idle, Stage.Error -> 0.3f + 0.12f * wave
                Stage.Listening -> 0.25f + smooth * (0.5f + 0.4f * (sin(a * 5 - ph * 4 * PI).toFloat() + 1f) / 2f)
                Stage.Thinking -> 0.2f + 0.45f * glow * glow * glow
                Stage.Speaking -> 0.35f + 0.5f * ((sin(a * 4 + ph * 6 * PI).toFloat() + 1f) / 2f) * ((sin(ph * 10 * PI).toFloat() + 1.4f) / 2.4f)
            }
            paint.color = if (stage == Stage.Error) 0xE5484D else 0x1677FF
            val dim = if (stage == Stage.Thinking) 0.35f + 0.65f * glow else 1f
            paint.alpha = (alpha * dim * 255).toInt()
            val r1 = s * 0.26f + s * 0.2f * k
            val c = cos(a).toFloat()
            val q = sin(a).toFloat()
            canvas.drawLine(cx + shake + c * r0, cy + q * r0, cx + shake + c * r1, cy + q * r1, paint)
        }
        postInvalidateDelayed(33)
    }
}
