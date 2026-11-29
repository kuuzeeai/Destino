package app.ocmobile.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** Pastilla negra con dos ojitos, uno a cada lado de la camara. Cambia de cara segun el estado. */
class IslandView(ctx: Context) : View(ctx) {
    @Volatile var face: Face = Face.Sleep
    @Volatile var level: Float = 0f

    private val dp = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 3f * dp
    }
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, bg)
        val t = SystemClock.uptimeMillis() / 1000f
        eye(c, w * 0.2f, h / 2, t)
        eye(c, w * 0.8f, h / 2, t)
        postInvalidateOnAnimation()
    }

    private fun oval(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, p: Paint) {
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry); c.drawOval(rect, p)
    }

    private fun eye(c: Canvas, cx: Float, cy: Float, t: Float) {
        val blink = if (t % 3.4f < 0.12f) 0.1f else 1f
        when (face) {
            Face.Awake -> {
                oval(c, cx, cy, 6f * dp, 7f * dp * blink, white)
                oval(c, cx + sin(t * 0.7f) * 1.5f * dp, cy, 2.6f * dp, 2.6f * dp * blink, dark)
            }
            Face.Listening -> {
                val lv = level
                oval(c, cx, cy, 7.5f * dp, 8.5f * dp * blink, white)
                val r = (3.2f + lv * 2.5f) * dp
                oval(c, cx, cy, r, r * blink, dark)
            }
            Face.Thinking -> {
                oval(c, cx, cy, 6.5f * dp, 4.5f * dp, white)
                oval(c, cx + sin(t * 3f) * 3f * dp, cy - 1.5f * dp, 2.4f * dp, 2.4f * dp, dark)
            }
            Face.Speaking, Face.Happy -> {
                val bounce = if (face == Face.Speaking) sin(t * 10f) * (1f + level * 2f) * dp else 0f
                line.strokeWidth = (if (face == Face.Happy) 3.6f else 3f) * dp
                rect.set(cx - 6f * dp, cy - 3f * dp + bounce, cx + 6f * dp, cy + 9f * dp + bounce)
                c.drawArc(rect, 200f, 140f, false, line)
            }
            Face.Error -> {
                line.strokeWidth = 2.6f * dp
                val s = 4.5f * dp
                c.drawLine(cx - s, cy - s, cx + s, cy + s, line)
                c.drawLine(cx - s, cy + s, cx + s, cy - s, line)
            }
            Face.Sleep -> {}
        }
    }
}
