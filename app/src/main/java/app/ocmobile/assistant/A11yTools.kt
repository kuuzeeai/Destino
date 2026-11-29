package app.ocmobile.assistant

import app.ocmobile.data.PhoneBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Herramientas del agente para usar el telefono como una persona (necesitan el servicio de accesibilidad). */
object A11yTools {
    private fun schema(required: List<String> = emptyList(), vararg props: Pair<String, Pair<String, String>>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> putJsonObject(k) { put("type", v.first); put("description", v.second) } } }
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }

    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.intOrNull ?: it.content.toDoubleOrNull()?.toInt() }
    private fun JsonObject.b(k: String): Boolean = (this[k] as? JsonPrimitive)?.content == "true"

    /** Espera un poco a que la pantalla cambie antes de devolver el resultado. */
    private suspend fun settle(result: String): String { delay(700); return result }

    val tools: List<PhoneBridge.Tool> by lazy {
        listOf(
            PhoneBridge.Tool("screen_read", "Leer pantalla",
                "Read what is on the phone's screen right now: every visible element with an index [n], its text, its center position (x,y) and whether it is clickable, editable or scrollable. Call this before acting and again after to check the result.",
                schema()) { A11y.readScreen() },

            PhoneBridge.Tool("screen_tap", "Tocar",
                "Tap something on the screen. Give index (from screen_read), or text (visible text or description), or x and y in pixels. Set long=true for a long press.",
                schema(emptyList(),
                    "index" to ("integer" to "Element number from screen_read"),
                    "text" to ("string" to "Visible text or description of the element"),
                    "x" to ("integer" to "X in pixels"), "y" to ("integer" to "Y in pixels"),
                    "long" to ("boolean" to "Long press"))) { a ->
                val long = a.b("long")
                val idx = a.i("index"); val txt = a.s("text"); val x = a.i("x"); val y = a.i("y")
                settle(when {
                    idx != null -> A11y.tapNode(idx, long)
                    txt != null -> A11y.tapText(txt, long)
                    x != null && y != null -> if (A11y.tap(x, y, if (long) 700L else 60L)) "Hecho." else "El toque fue cancelado."
                    else -> error("Give index, text, or x and y")
                })
            },

            PhoneBridge.Tool("screen_type", "Escribir",
                "Type text into the focused text field (or the first visible one), replacing what is there. Tap the field first if needed. Set enter=true to send/search afterwards.",
                schema(listOf("text"), "text" to ("string" to "Text to type"), "enter" to ("boolean" to "Press enter after typing"))) { a ->
                settle(A11y.typeText(a.s("text") ?: error("text is required"), a.b("enter")))
            },

            PhoneBridge.Tool("screen_swipe", "Deslizar",
                "Swipe or scroll. Give direction (up, down, left, right = where you want to see more content) or the coordinates x1,y1 to x2,y2 in pixels.",
                schema(emptyList(),
                    "direction" to ("string" to "up, down, left or right"),
                    "x1" to ("integer" to "Start X"), "y1" to ("integer" to "Start Y"),
                    "x2" to ("integer" to "End X"), "y2" to ("integer" to "End Y"),
                    "duration_ms" to ("integer" to "Swipe time, default 350"))) { a ->
                val dir = a.s("direction")
                val ok = if (dir != null) A11y.scroll(dir) else {
                    A11y.swipe(a.i("x1") ?: error("x1"), a.i("y1") ?: error("y1"), a.i("x2") ?: error("x2"), a.i("y2") ?: error("y2"), (a.i("duration_ms") ?: 350).toLong())
                }
                settle(if (ok) "Hecho." else "El gesto fue cancelado.")
            },

            PhoneBridge.Tool("phone_press", "Teclas del sistema",
                "Press a system button: back, home, recents, notifications, quick_settings, power_menu, lock or screenshot.",
                schema(listOf("key"), "key" to ("string" to "back, home, recents, notifications, quick_settings, power_menu, lock, screenshot"))) { a ->
                settle(A11y.press(a.s("key") ?: error("key is required")))
            },

            PhoneBridge.Tool("open_app", "Abrir app",
                "Open an installed app by its name (e.g. WhatsApp, Chrome) or its package name.",
                schema(listOf("app"), "app" to ("string" to "App name or package"))) { a ->
                val name = a.s("app") ?: error("app is required")
                settle(withContext(Dispatchers.Main) { A11y.openApp(name) })
            },

            PhoneBridge.Tool("screenshot", "Captura",
                "Take a screenshot of the phone and save it as a PNG you can read (Android 11+). Use it when screen_read shows nothing useful (games, images, some web views).",
                schema(emptyList(), "save_to" to ("string" to "Path to save, default /root/outbox/pantalla.png"))) { a ->
                A11y.screenshot(a.s("save_to") ?: "/root/outbox/pantalla.png")
            },

            PhoneBridge.Tool("wake_screen", "Encender pantalla",
                "Turn the phone's screen on if it is off and say whether it is locked. Call it first when the screen may be off. It cannot enter a PIN, pattern or fingerprint.",
                schema()) { A11y.wake() },

            PhoneBridge.Tool("wait", "Esperar",
                "Wait some milliseconds (max 10000), for example while an app loads.",
                schema(listOf("ms"), "ms" to ("integer" to "Milliseconds"))) { a ->
                delay((a.i("ms") ?: 1000).coerceIn(100, 10000).toLong())
                "Listo."
            },
        )
    }
}
