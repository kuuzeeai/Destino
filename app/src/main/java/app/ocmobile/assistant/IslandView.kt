package app.ocmobile.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Isla negra pegada a la camara. Dormida no se ve; al activarse se abre desde la camara hacia los lados
 * y aparecen dos ojos redondeados (capsulas) que cambian segun lo que hace el asistente.
 */
class IslandView(ctx: Context) : View(ctx) {
    @Volatile var face: Face = Face.Sleep
    @Volatile var level: Float = 0f
    @Volatile var eyeScale: Float = 1f
    @Volatile var strokeScale: Float = 1f
    @Volatile var spread: Float = 0.6f
    /** Tamano de la camara en px (0 si no se sabe). La isla cerrada la rodea justo. */
    @Volatile var camW: Float = 0f
    @Volatile var camH: Float = 0f

    private val dp = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val path = Path()
    private var open = 0f

    /** Avisa a la vista de que cambio la cara para que arranque (o termine) la animacion. */
    fun poke() { postInvalidateOnAnimation() }

    override fun onDraw(c: Canvas) {
        val target = if (face == Face.Sleep) 0f else 1f
        open += (target - open) * 0.22f
        if (abs(target - open) < 0.01f) open = target

        if (open > 0.01f) {
            val w = width.toFloat(); val h = height.toFloat()
            val minW = maxOf(camW + 10f * dp, 26f * dp).coerceAtMost(w)
            val minH = maxOf(camH + 10f * dp, 26f * dp).coerceAtMost(h)
            val pw = minW + (w - minW) * open
            val ph = minH + (h - minH) * open
            val left = (w - pw) / 2f
            val top = (h - ph) / 2f
            rect.set(left, top, left + pw, top + ph)
            c.drawRoundRect(rect, ph / 2f, ph / 2f, bg)

            val a = ((open - 0.55f) / 0.45f).coerceIn(0f, 1f)
            if (a > 0f) {
                val t = SystemClock.uptimeMillis() / 1000f
                val off = pw * spread / 2f
                val cy = h / 2f
                eye(c, w / 2f - off, cy, t, a)
                eye(c, w / 2f + off, cy, t, a)
            }
        }
        if (open > 0f || target > 0f) postInvalidateOnAnimation()
    }

    private fun capsule(c: Canvas, cx: Float, cy: Float, hw: Float, hh: Float, p: Paint) {
        rect.set(cx - hw, cy - hh, cx + hw, cy + hh)
        val r = minOf(hw, hh)
        c.drawRoundRect(rect, r, r, p)
    }

    private fun eye(c: Canvas, cx: Float, cy: Float, t: Float, a: Float) {
        val s = eyeScale * dp
        val blink = if (t % 3.6f < 0.12f) 0.15f else 1f
        fill.alpha = (255 * a).toInt()
        line.alpha = (255 * a).toInt()
        when (face) {
            Face.Awake -> {
                capsule(c, cx + sin(t * 0.7f) * 1.5f * s, cy, 4.5f * s, maxOf(7f * s * blink, 1.4f * s), fill)
            }
            Face.Listening -> {
                val hh = (7.5f + level * 5f) * s
                glow.alpha = ((35 + level * 90) * a).toInt().coerceIn(0, 255)
                capsule(c, cx, cy, 7f * s, hh + 2.5f * s, glow)
                capsule(c, cx, cy, 4.8f * s, maxOf(hh * blink, 1.4f * s), fill)
            }
            Face.Thinking -> {
                capsule(c, cx + sin(t * 3f) * 3f * s, cy - 1f * s, 5.5f * s, 3.2f * s, fill)
            }
            Face.Speaking -> {
                val hh = 7f * s + sin(t * 10f) * (1.2f + level * 3f) * s
                capsule(c, cx, cy, 4.5f * s, hh, fill)
            }
            Face.Happy -> {
                line.strokeWidth = 3.4f * strokeScale * dp
                path.reset()
                path.moveTo(cx - 5.5f * s, cy + 3f * s)
                path.lineTo(cx, cy - 3.5f * s)
                path.lineTo(cx + 5.5f * s, cy + 3f * s)
                c.drawPath(path, line)
            }
            Face.Error -> {
                line.strokeWidth = 3f * strokeScale * dp
                val k = 4.5f * s
                c.drawLine(cx - k, cy - k, cx + k, cy + k, line)
                c.drawLine(cx - k, cy + k, cx + k, cy - k, line)
            }
            Face.Sleep -> {}
        }
        line.alpha = 255
    }
}
