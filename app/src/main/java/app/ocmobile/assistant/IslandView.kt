package app.ocmobile.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** Pastilla negra con dos ojitos, uno a cada lado de la camara. Tamano, grosor y separacion ajustables. */
class IslandView(ctx: Context) : View(ctx) {
    @Volatile var face: Face = Face.Sleep
    @Volatile var level: Float = 0f
    @Volatile var eyeScale: Float = 1f
    @Volatile var strokeScale: Float = 1f
    @Volatile var spread: Float = 0.6f

    private val dp = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, bg)
        val t = SystemClock.uptimeMillis() / 1000f
        val off = w * spread / 2f
        eye(c, w / 2f - off, h / 2, t)
        eye(c, w / 2f + off, h / 2, t)
        postInvalidateOnAnimation()
    }

    private fun oval(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, p: Paint) {
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry); c.drawOval(rect, p)
    }

    private fun eye(c: Canvas, cx: Float, cy: Float, t: Float) {
        val s = eyeScale * dp
        val blink = if (t % 3.4f < 0.12f) 0.1f else 1f
        when (face) {
            Face.Awake -> {
                oval(c, cx, cy, 6f * s, 7f * s * blink, white)
                oval(c, cx + sin(t * 0.7f) * 1.5f * s, cy, 2.6f * s, 2.6f * s * blink, dark)
            }
            Face.Listening -> {
                oval(c, cx, cy, 7.5f * s, 8.5f * s * blink, white)
                val r = (3.2f + level * 2.5f) * s
                oval(c, cx, cy, r, r * blink, dark)
                line.strokeWidth = 1.2f * strokeScale * dp
                line.alpha = (80 + level * 150).toInt().coerceIn(0, 255)
                rect.set(cx - 10.5f * s, cy - 11.5f * s, cx + 10.5f * s, cy + 11.5f * s)
                c.drawOval(rect, line)
                line.alpha = 255
            }
            Face.Thinking -> {
                oval(c, cx, cy, 6.5f * s, 4.5f * s, white)
                oval(c, cx + sin(t * 3f) * 3f * s, cy - 1.5f * s, 2.4f * s, 2.4f * s, dark)
            }
            Face.Speaking, Face.Happy -> {
                val bounce = if (face == Face.Speaking) sin(t * 10f) * (1f + level * 2f) * s else 0f
                line.strokeWidth = (if (face == Face.Happy) 3.6f else 3f) * strokeScale * dp
                rect.set(cx - 6f * s, cy - 3f * s + bounce, cx + 6f * s, cy + 9f * s + bounce)
                c.drawArc(rect, 200f, 140f, false, line)
            }
            Face.Error -> {
                line.strokeWidth = 2.6f * strokeScale * dp
                val k = 4.5f * s
                c.drawLine(cx - k, cy - k, cx + k, cy + k, line)
                c.drawLine(cx - k, cy + k, cx + k, cy - k, line)
            }
            Face.Sleep -> {}
        }
    }
}
