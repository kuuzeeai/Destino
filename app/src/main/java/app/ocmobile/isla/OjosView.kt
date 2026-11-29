package app.ocmobile.isla

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

enum class Estado(val nombre: String) {
    ESPERA("En espera"), ESCUCHA("Escuchando"), PIENSA("Pensando"), HABLA("Hablando"),
    FELIZ("Tarea hecha"), CONFUSO("No entendió"), CONFIRMA("Pide confirmación"), ERROR("Error")
}

class OjosView(context: Context) : View(context) {
    var estado = Estado.ESPERA
        set(v) { field = v; invalidate() }

    var nivel = 0f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var ancho = 1f
    private var altoI = 0.1f
    private var altoD = 0.1f
    private var color = Color.WHITE

    private fun hacia(a: Float, b: Float) = a + (b - a) * 0.25f

    override fun onDraw(c: Canvas) {
        val t = SystemClock.uptimeMillis()
        val s = t / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)

        var tw = 1f
        var ti = 1f
        var td = 1f
        var dx = 0f
        var tc = Color.rgb(120, 220, 255)
        when (estado) {
            Estado.ESPERA -> { ti = 0.12f; td = 0.12f; tc = Color.GRAY }
            Estado.ESCUCHA -> { tw = 1.25f; ti = 0.8f + 0.8f * nivel; td = ti }
            Estado.PIENSA -> { ti = 0.7f; td = 0.7f; dx = sin(s * 3) * h * 0.35f }
            Estado.HABLA -> { ti = 0.5f + 0.6f * abs(sin(s * 9) * sin(s * 4)); td = ti }
            Estado.FELIZ -> tc = Color.rgb(120, 255, 160)
            Estado.CONFUSO -> { ti = 1.25f; td = 0.55f }
            Estado.CONFIRMA -> { tw = 1.15f; tc = Color.rgb(255, 205, 60) }
            Estado.ERROR -> tc = Color.rgb(255, 80, 80)
        }
        val parpadea = t % 4000 < 140 &&
            estado != Estado.ESPERA && estado != Estado.FELIZ && estado != Estado.ERROR
        if (parpadea) { ti = 0.1f; td = 0.1f }

        ancho = hacia(ancho, tw)
        altoI = hacia(altoI, ti)
        altoD = hacia(altoD, td)
        color = Color.rgb(
            hacia(Color.red(color).toFloat(), Color.red(tc).toFloat()).toInt(),
            hacia(Color.green(color).toFloat(), Color.green(tc).toFloat()).toInt(),
            hacia(Color.blue(color).toFloat(), Color.blue(tc).toFloat()).toInt())

        val base = h * 0.36f
        ojo(c, w * 0.22f + dx, h / 2, base * ancho, base * altoI)
        ojo(c, w * 0.78f + dx, h / 2, base * ancho, base * altoD)

        // En espera dibuja más lento para ahorrar batería
        if (estado == Estado.ESPERA && altoI < 0.15f) postInvalidateDelayed(500)
        else postInvalidateOnAnimation()
    }

    private fun ojo(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        p.color = color
        p.strokeWidth = height * 0.09f
        p.strokeCap = Paint.Cap.ROUND
        val r = w / 2
        when (estado) {
            Estado.FELIZ -> {
                c.drawLine(x - r, y + r / 2, x, y - r / 2, p)
                c.drawLine(x, y - r / 2, x + r, y + r / 2, p)
            }
            Estado.ERROR -> {
                c.drawLine(x - r, y - r, x + r, y + r, p)
                c.drawLine(x - r, y + r, x + r, y - r, p)
            }
            else -> {
                val a = min(h, height * 0.7f)
                c.drawRoundRect(x - r, y - a / 2, x + r, y + a / 2, r, r, p)
            }
        }
    }
}
