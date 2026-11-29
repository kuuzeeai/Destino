package app.ocmobile.assistant

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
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

    val isShown: Boolean get() = view != null

    fun show(ctx: Context): Boolean {
        val c = ctx.applicationContext
        appCtx = c; AssistantPrefs.init(c)
        if (view != null) { refresh(); return true }
        // Con el servicio de accesibilidad la isla es una ventana del sistema por encima de la barra de estado,
        // sin pedir "mostrar sobre otras apps". Sin el servicio se usa la ventana flotante normal.
        val svc = DestinoAccessibility.instance
        if (svc == null && !Settings.canDrawOverlays(c)) return false
        val v = IslandView(svc ?: c)
        val p = WindowManager.LayoutParams(
            1, 1,
            if (svc != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        // dibujar tambien sobre la muesca de la camara (si no, Android empuja la ventana hacia abajo)
        if (Build.VERSION.SDK_INT >= 30) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        v.visibility = View.VISIBLE
        val w = (svc ?: c).getSystemService(WindowManager::class.java)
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
        if (AssistantPrefs.auto) {
            // centrada justo sobre la camara; los ajustes finos solo mueven un poquito
            val k = cameraBox(c)
            p.x = (k[0] - c.resources.displayMetrics.widthPixels / 2f + AssistantPrefs.fx * d).toInt()
            p.y = (k[1] - p.height / 2f + AssistantPrefs.fy * d).toInt()
            v.camW = k[2]; v.camH = k[3]
        } else {
            p.x = (AssistantPrefs.x * d).toInt()
            p.y = (AssistantPrefs.y * d).toInt()
            v.camW = 0f; v.camH = 0f
        }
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
        v.poke()
    }

    /** Centro X, centro Y, ancho y alto (px) de la camara frontal. Sin muesca: arriba al centro. */
    private fun cameraBox(c: Context): FloatArray {
        val dm = c.resources.displayMetrics
        var cx = dm.widthPixels / 2f
        var cy = 22f * dm.density
        var cw = 0f
        var ch = 0f
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                val disp = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
                val rects = disp?.cutout?.boundingRects.orEmpty()
                val r = rects.filter { it.top <= 2 }.minByOrNull { abs(it.exactCenterX() - dm.widthPixels / 2f) } ?: rects.firstOrNull()
                if (r != null) { cx = r.exactCenterX(); cy = r.exactCenterY(); cw = r.width().toFloat(); ch = r.height().toFloat() }
            }
        }
        return floatArrayOf(cx, cy, cw, ch)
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
