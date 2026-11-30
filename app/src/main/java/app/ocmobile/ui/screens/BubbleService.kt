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
import app.ocmobile.data.FishTts
import app.ocmobile.data.GroqListener
import app.ocmobile.data.Sounds
import app.ocmobile.data.Speech
import app.ocmobile.data.Wake
import kotlinx.coroutines.Job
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bubble", "Burbuja de voz", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        startForeground(
            7311,
            Notification.Builder(this, "bubble").setSmallIcon(app.ocmobile.R.drawable.ic_stat)
                .setContentTitle("Voz de Destino activa").setContentText("Toca para apagarla")
                .setContentIntent(stop).setOngoing(true).build(),
        )
        running = this
        tts = TextToSpeech(applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { scope.launch { spoken() } }
                @Deprecated("api") override fun onError(id: String?) { scope.launch { spoken() } }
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
        scope.cancel()
        listener.cancel()
        FishTts.stop()
        tts?.stop(); tts?.shutdown()
        removeRing()
        super.onDestroy()
    }

    private fun stage(s: Stage) { ring?.stage = s }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()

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
                val id = session ?: Graph.chats.createSession(CHAT_DIR.also { if (!Graph.devices.isRemote) Graph.paths.host(it).mkdirs() }).id.also { session = it }
                val chat = Graph.chats.chat(id)
                if (chat.directory == null) chat.directory = Graph.chats.session(id)?.directory
                runCatching { chat.load() }
                val before = chat.messages.size
                Graph.chats.send(applicationContext, id, text, emptyList())
                withTimeoutOrNull(15_000) { Graph.chats.statuses.first { it[id] != null } }
                withTimeoutOrNull(10 * 60_000) { Graph.chats.statuses.first { it[id] == null } }
                delay(300)
                val reply = chat.messages.drop(before).lastOrNull { !it.info.isUser }
                speak(reply?.let { assistantText(it) }.orEmpty().ifBlank { reply?.info?.errorMessage.orEmpty() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Algo salió mal")
            }
        }
    }

    private fun speak(text: String, fish: Boolean = true) {
        if (text.isBlank()) { listen(); return }
        stage(Stage.Speaking)
        if (fish && FishTts.enabledCall) {
            FishTts.speak(applicationContext, text, { spoken() }) { msg -> toast(msg); speak(text, fish = false) }
            return
        }
        val t = tts ?: run { stage(Stage.Idle); return }
        val clean = text.replace(Regex("```[\\s\\S]*?```"), " Código omitido. ").replace(Regex("[`*#>_|]"), "").take(2500)
        Speech.applyVoice(t, clean)
        t.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "bubble")
    }

    /** Terminó de hablar: vuelve a escuchar. */
    private fun spoken() { if (ring?.stage == Stage.Speaking) listen() }

    private fun tapped() {
        when (ring?.stage) {
            Stage.Idle, Stage.Error -> listen()
            Stage.Listening -> listener.finish()
            Stage.Speaking -> { stage(Stage.Idle); FishTts.stop(); tts?.stop(); listen() }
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
