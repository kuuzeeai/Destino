package app.ocmobile.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.ocmobile.Graph
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Servicio de accesibilidad de Destino. Hace dos cosas:
 *  - la isla dinamica se dibuja como ventana del sistema (por encima de la barra de estado, sobre la camara);
 *  - deja que el asistente use el telefono como una persona (ver la pantalla, tocar, deslizar, escribir, abrir apps).
 */
class DestinoAccessibility : AccessibilityService() {
    companion object {
        @Volatile var instance: DestinoAccessibility? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // si la isla ya estaba puesta como ventana flotante, se vuelve a crear como ventana del sistema
        if (IslandOverlay.isShown) { IslandOverlay.hide(); IslandOverlay.show(applicationContext) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        val was = IslandOverlay.isShown
        IslandOverlay.hide()
        if (was) IslandOverlay.show(applicationContext)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}

/** Acciones sobre la pantalla del telefono. Las usan las herramientas del agente (A11yTools). */
@SuppressLint("NewApi")
object A11y {
    private val nodes = ArrayList<AccessibilityNodeInfo>()

    fun svc(): DestinoAccessibility = DestinoAccessibility.instance
        ?: error("El control de pantalla esta apagado. Pidele al usuario que active Destino en Ajustes > Accesibilidad (o en la app: Ajustes > Asistente > Control del telefono).")

    // ---------- ver la pantalla ----------

    fun readScreen(): String {
        val s = svc()
        val root = s.rootInActiveWindow
            ?: return "No pude leer la pantalla (esta bloqueada o la app no lo permite). Prueba con screenshot."
        val sb = StringBuilder()
        synchronized(nodes) {
            nodes.clear()
            val dm = s.resources.displayMetrics
            sb.append("Pantalla ").append(dm.widthPixels).append('x').append(dm.heightPixels).append(" px. App: ").append(root.packageName).append('\n')
            walk(root, sb)
            if (nodes.isEmpty()) sb.append("(sin elementos legibles)\n")
        }
        return sb.toString()
    }

    private fun walk(n: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (n == null || nodes.size >= 250) return
        if (n.isVisibleToUser) {
            val text = n.text?.toString()?.replace('\n', ' ')?.take(100).orEmpty()
            val desc = n.contentDescription?.toString()?.replace('\n', ' ')?.take(100).orEmpty()
            if (text.isNotBlank() || desc.isNotBlank() || n.isClickable || n.isEditable || n.isScrollable) {
                val r = Rect()
                n.getBoundsInScreen(r)
                sb.append('[').append(nodes.size).append("] ").append(n.className?.toString()?.substringAfterLast('.').orEmpty())
                if (text.isNotBlank()) sb.append(" \"").append(text).append('"')
                if (desc.isNotBlank() && desc != text) sb.append(" (").append(desc).append(')')
                sb.append(" @").append(r.centerX()).append(',').append(r.centerY())
                if (n.isClickable) sb.append(" click")
                if (n.isEditable) sb.append(" edit")
                if (n.isScrollable) sb.append(" scroll")
                if (n.isChecked) sb.append(" checked")
                sb.append('\n')
                nodes.add(n)
            }
        }
        for (i in 0 until n.childCount) walk(n.getChild(i), sb)
    }

    // ---------- gestos ----------

    private suspend fun gesture(path: Path, ms: Long): Boolean {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms.coerceAtLeast(1)))
            .build()
        return suspendCancellableCoroutine { c ->
            val ok = svc().dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { if (c.isActive) c.resume(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { if (c.isActive) c.resume(false) }
            }, null)
            if (!ok && c.isActive) c.resume(false)
        }
    }

    suspend fun tap(x: Int, y: Int, holdMs: Long = 60): Boolean {
        val p = Path()
        p.moveTo(x.toFloat(), y.toFloat())
        return gesture(p, holdMs)
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long = 350): Boolean {
        val p = Path()
        p.moveTo(x1.toFloat(), y1.toFloat())
        p.lineTo(x2.toFloat(), y2.toFloat())
        return gesture(p, ms)
    }

    /** direction = hacia donde se mueve el CONTENIDO que quieres ver: "down" muestra lo de abajo. */
    suspend fun scroll(direction: String): Boolean {
        val dm = svc().resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        return when (direction.lowercase()) {
            "down", "abajo" -> swipe(w / 2, (h * 0.72f).toInt(), w / 2, (h * 0.28f).toInt())
            "up", "arriba" -> swipe(w / 2, (h * 0.28f).toInt(), w / 2, (h * 0.72f).toInt())
            "right", "derecha" -> swipe((w * 0.8f).toInt(), h / 2, (w * 0.2f).toInt(), h / 2)
            "left", "izquierda" -> swipe((w * 0.2f).toInt(), h / 2, (w * 0.8f).toInt(), h / 2)
            else -> error("direction: up, down, left o right")
        }
    }

    // ---------- tocar elementos ----------

    suspend fun tapNode(index: Int, long: Boolean): String {
        val n = synchronized(nodes) { nodes.getOrNull(index) }
            ?: error("No existe el elemento $index. Llama a screen_read otra vez.")
        return clickNode(n, long)
    }

    suspend fun tapText(text: String, long: Boolean): String {
        val root = svc().rootInActiveWindow ?: error("No pude leer la pantalla.")
        val found = root.findAccessibilityNodeInfosByText(text).orEmpty().firstOrNull { it.isVisibleToUser }
            ?: error("No veo \"$text\" en la pantalla. Usa screen_read.")
        return clickNode(found, long)
    }

    private suspend fun clickNode(n: AccessibilityNodeInfo, long: Boolean): String {
        var p: AccessibilityNodeInfo? = n
        var hops = 0
        while (p != null && hops < 6) {
            val can = if (long) p.isLongClickable else p.isClickable
            if (can) {
                val act = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                if (p.performAction(act)) return "Hecho."
                break
            }
            p = p.parent
            hops++
        }
        val r = Rect()
        n.getBoundsInScreen(r)
        return if (tap(r.centerX(), r.centerY(), if (long) 700L else 60L)) "Toque en ${r.centerX()},${r.centerY()}." else "El toque fue cancelado."
    }

    // ---------- escribir ----------

    fun typeText(text: String, enter: Boolean): String {
        val root = svc().rootInActiveWindow ?: error("No pude leer la pantalla.")
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root)
            ?: error("No hay un campo de texto. Toca el campo primero.")
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (!target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) error("El campo no deja escribir.")
        if (enter && Build.VERSION.SDK_INT >= 30) target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return "Escrito."
    }

    private fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) {
            val r = findEditable(n.getChild(i))
            if (r != null) return r
        }
        return null
    }

    // ---------- teclas del sistema y apps ----------

    fun press(key: String): String {
        val act = when (key.lowercase()) {
            "back", "atras" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home", "inicio" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "recientes" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications", "notificaciones" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "ajustes_rapidos" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "power_menu" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
            "lock" -> if (Build.VERSION.SDK_INT >= 28) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN else error("Necesita Android 9 o mas")
            "screenshot" -> if (Build.VERSION.SDK_INT >= 28) AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT else error("Necesita Android 9 o mas")
            else -> error("key: back, home, recents, notifications, quick_settings, power_menu, lock, screenshot")
        }
        return if (svc().performGlobalAction(act)) "Hecho." else "Android no dejo hacerlo."
    }

    fun openApp(name: String): String {
        val s = svc()
        val pm = s.packageManager
        val pkg: String? = if (pm.getLaunchIntentForPackage(name) != null) name else {
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(main, 0)
            val q = name.trim().lowercase()
            val m = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
                ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            m?.activityInfo?.packageName
        }
        val i = pkg?.let { pm.getLaunchIntentForPackage(it) } ?: error("No encontre la app \"$name\".")
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        s.startActivity(i)
        return "Abriendo $pkg."
    }

    // ---------- pantalla apagada ----------

    /** Enciende la pantalla si esta apagada y avisa si sigue bloqueada (no puede meter PIN, patron ni huella). */
    @Suppress("DEPRECATION")
    suspend fun wake(): String {
        val s = svc()
        val pm = s.getSystemService(PowerManager::class.java)
        if (!pm.isInteractive) {
            val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "destino:wake")
            wl.acquire(5000L)
            delay(800)
        }
        val km = s.getSystemService(KeyguardManager::class.java)
        return if (km.isKeyguardLocked)
            "Pantalla encendida pero bloqueada. Si el bloqueo es solo deslizar, usa screen_swipe hacia arriba; con PIN, patron o huella el usuario tiene que desbloquear."
        else "Pantalla encendida y desbloqueada."
    }

    // ---------- captura de pantalla (Android 11+) ----------

    suspend fun screenshot(guestPath: String): String {
        if (Build.VERSION.SDK_INT < 30) error("La captura necesita Android 11 o mas. Usa screen_read.")
        val s = svc()
        val bmp = suspendCancellableCoroutine<Bitmap?> { c ->
            s.takeScreenshot(Display.DEFAULT_DISPLAY, s.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val hb = screenshot.hardwareBuffer
                    val b = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    hb.close()
                    if (c.isActive) c.resume(b)
                }
                override fun onFailure(errorCode: Int) { if (c.isActive) c.resume(null) }
            })
        } ?: error("Android no dejo sacar la captura (puede ser una pantalla protegida).")
        val f = Graph.paths.host(guestPath)
        f.parentFile?.mkdirs()
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "Captura guardada en $guestPath"
    }
}
