package app.ocmobile.isla

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

class IslaService : AccessibilityService() {
    companion object { var activo: IslaService? = null }

    private var ojos: OjosView? = null

    override fun onServiceConnected() {
        val v = OjosView(this)
        getSystemService(WindowManager::class.java).addView(v, medidas())
        ojos = v
        activo = this
    }

    private fun medidas(): WindowManager.LayoutParams {
        val pref = getSharedPreferences("isla", Context.MODE_PRIVATE)
        val d = resources.displayMetrics.density
        fun px(k: String, def: Int) = (pref.getInt(k, def) * d).toInt()
        return WindowManager.LayoutParams(
            px("ancho", 120), px("alto", 32),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = px("x", 0)
            y = px("y", 6)
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    fun ajustar() {
        ojos?.let { getSystemService(WindowManager::class.java).updateViewLayout(it, medidas()) }
    }

    fun mostrar(e: Estado) { ojos?.estado = e }
    fun nivel(v: Float) { ojos?.nivel = v }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        ojos?.let { getSystemService(WindowManager::class.java).removeView(it) }
        ojos = null
        activo = null
        super.onDestroy()
    }
}
