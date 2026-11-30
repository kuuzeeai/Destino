package app.ocmobile.data

import app.ocmobile.Graph
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A look you can pass on: the interface, dark mode, AMOLED, accent, reply font, spacing and density as a
 * short text ("cl0udly-theme:{…}") to copy and paste. The chat picture stays on the device. Same on both apps.
 */
object ThemeShare {
    private const val PREFIX = "cl0udly-theme:"

    fun export(): String {
        val p = Graph.prefs
        return PREFIX + buildJsonObject {
            put("edition", p.edition); put("colorMode", p.colorMode); put("amoled", p.amoled); put("accent", p.accentColor)
            put("replyFont", p.replyFont); put("lineSpacing", p.lineSpacing); put("density", p.chatDensity)
        }.toString()
    }

    /** Applies a pasted theme; false when the text isn't one. */
    fun import(text: String): Boolean {
        val raw = text.trim().removePrefix(PREFIX)
        val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: return false
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content
        val p = Graph.prefs
        s("edition")?.takeIf { it.isNotBlank() }?.let { p.edition = it }
        s("colorMode")?.takeIf { it in setOf("system", "light", "dark") }?.let { p.colorMode = it }
        s("amoled")?.let { p.amoled = it == "true" }
        s("accent")?.takeIf { it.isEmpty() || Regex("#[0-9A-Fa-f]{6}").matches(it) }?.let { p.accentColor = it }
        s("replyFont")?.takeIf { it in setOf("", "sans", "serif", "mono") }?.let { p.replyFont = it }
        s("lineSpacing")?.takeIf { it in setOf("", "tight", "loose") }?.let { p.lineSpacing = it }
        s("density")?.takeIf { it in setOf("", "compact", "roomy") }?.let { p.chatDensity = it }
        return true
    }
}
