package app.ocmobile.assistant

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** La ventana con los ojitos. La usan el servicio (al hablar) y la vista previa de Ajustes (en vivo). */
object IslandOverlay {
    private var view: IslandView? = null
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var appCtx: Context? = null
    private var scope: CoroutineScope? = null
    private var cycle: Job? = null
    @Volatile private var forced: Face? = null
    @Volatile private var current: Face = Face.Sleep

    fun show(ctx: Context): Boolean {
        val c = ctx.applicationContext
        appCtx = c; AssistantPrefs.init(c)
        if (view != null) { refresh(); return true }
        if (!Settings.canDrawOverlays(c)) return false
        val v = IslandView(c)
        val p = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        v.visibility = View.GONE
        val w = c.getSystemService(WindowManager::class.java)
        if (runCatching { w.addView(v, p) }.isFailure) return false
        wm = w; view = v; lp = p
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        s.launch { VoiceAssistant.face.collect { f -> current = f; update() } }
        s.launch { VoiceAssistant.level.collect { l -> view?.level = l } }
        refresh()
        return true
    }

    /** Aplica los ajustes de tamano y posicion al momento. */
    fun refresh() {
        val c = appCtx ?: return
        val v = view ?: return
        val p = lp ?: return
        val d = c.resources.displayMetrics.density
        p.width = (AssistantPrefs.w * d).toInt()
        p.height = (AssistantPrefs.h * d).toInt()
        p.x = (AssistantPrefs.x * d).toInt()
        p.y = (AssistantPrefs.y * d).toInt()
        v.eyeScale = AssistantPrefs.eye / 100f
        v.strokeScale = AssistantPrefs.stroke / 100f
        v.spread = AssistantPrefs.spread / 100f
        runCatching { wm?.updateViewLayout(v, p) }
        v.invalidate()
    }

    private fun update() {
        val v = view ?: return
        val f = forced ?: current
        v.face = f
        v.visibility = if (f == Face.Sleep) View.GONE else View.VISIBLE
    }

    fun previewOn(ctx: Context): Boolean {
        if (!show(ctx)) return false
        view?.level = 0.6f
        cycle?.cancel()
        cycle = scope?.launch {
            val seq = listOf(Face.Awake, Face.Listening, Face.Thinking, Face.Speaking, Face.Happy, Face.Error)
            var i = 0
            while (true) { forced = seq[i % seq.size]; update(); delay(2000); i++ }
        }
        return true
    }

    fun previewOff() {
        cycle?.cancel(); cycle = null
        forced = null
        update()
        if (!AssistantService.running) hide()
    }

    fun hide() {
        cycle?.cancel(); cycle = null
        scope?.cancel(); scope = null
        forced = null
        runCatching { view?.let { wm?.removeView(it) } }
        view = null
    }
}
