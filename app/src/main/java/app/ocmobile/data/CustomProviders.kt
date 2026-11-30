package app.ocmobile.data

import app.ocmobile.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Your own model server (issue #8): anything that speaks the OpenAI or Anthropic API (vLLM, Ollama,
 * LM Studio, llama.cpp, a proxy), plus Pollinations with a key. It is written to OpenCode's global config
 * as a provider of its own, so its models show in the model menu like any other. The same on both apps.
 */
object CustomProviders {
    /** openai: /v1/chat/completions, the key as a Bearer token. anthropic: /v1/messages, the key as x-api-key. */
    enum class Kind(val title: String, val npm: String, val hint: String) {
        OpenAI("OpenAI-compatible", "@ai-sdk/openai-compatible", "vLLM, LM Studio, llama.cpp, OpenRouter-like proxies"),
        Ollama("Ollama", "@ai-sdk/openai-compatible", "Ollama on this or another computer"),
        Anthropic("Anthropic-compatible", "@ai-sdk/anthropic", "Servers that speak the Messages API"),
    }

    const val POLLINATIONS_KEY_ID = "pollinations-key"
    const val POLLINATIONS_BASE = "https://gen.pollinations.ai/v1"
    private const val MARK = "cl0udly-custom"

    class Model(val id: String, val name: String)

    /** "http://host:11434" for Ollama becomes ".../v1"; a trailing slash goes. */
    fun normalize(kind: Kind, url: String): String {
        var u = url.trim().trimEnd('/')
        if (u.isNotEmpty() && !u.startsWith("http")) u = "http://$u"
        if (kind == Kind.Ollama && !u.endsWith("/v1")) u += "/v1"
        return u
    }

    fun slug(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "custom" }.take(32)

    /** Asks the server which models it has (GET /models); an empty list when it doesn't say. */
    suspend fun fetchModels(kind: Kind, base: String, key: String): List<Model> = withContext(Dispatchers.IO) {
        val c = java.net.URL("$base/models").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 15000
        if (key.isNotBlank()) {
            if (kind == Kind.Anthropic) { c.setRequestProperty("x-api-key", key); c.setRequestProperty("anthropic-version", "2023-06-01") }
            else c.setRequestProperty("Authorization", "Bearer $key")
        }
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        if (code !in 200..299) error("The server answered $code: " + body.take(200))
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull()
        val arr = (root as? JsonObject)?.get("data") as? JsonArray ?: (root as? JsonObject)?.get("models") as? JsonArray ?: root as? JsonArray ?: JsonArray(emptyList())
        arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] ?: o["name"] ?: o["model"])?.let { (it as? JsonPrimitive)?.content } ?: return@mapNotNull null
            Model(id, (o["display_name"] as? JsonPrimitive)?.content ?: id)
        }.distinctBy { it.id }.sortedBy { it.id }
    }

    /** Writes the provider to the global config and makes it visible right away. */
    suspend fun save(id: String, name: String, kind: Kind, base: String, key: String, models: List<Model>, priced: Boolean = false) {
        val disabled = disabledList().filter { it != id }
        Graph.api.patchGlobalConfig(buildJsonObject {
            putJsonArray("disabled_providers") { disabled.forEach { add(JsonPrimitive(it)) } }
            putJsonObject("provider") {
                putJsonObject(id) {
                    put("name", name)
                    put("npm", kind.npm)
                    putJsonObject("options") {
                        put("baseURL", base)
                        // Ollama and most local servers take any key; OpenCode wants one set
                        put("apiKey", key.ifBlank { "none" })
                        put(MARK, kind.name)
                    }
                    putJsonObject("models") {
                        models.forEach { m ->
                            putJsonObject(m.id) {
                                put("name", m.name); put("tool_call", true)
                                // a paid service shouldn't be counted as free when a free model is looked for
                                if (priced) putJsonObject("cost") { put("input", 0.15); put("output", 0.6) }
                            }
                        }
                    }
                }
            }
        })
        runCatching { Graph.api.disposeAll() }
        runCatching { Graph.catalog.refresh() }
    }

    /** OpenCode merges config patches, so a provider can't be deleted from it: it is switched off instead. */
    suspend fun remove(id: String) {
        val off = (disabledList() + id).distinct()
        Graph.api.patchGlobalConfig(buildJsonObject { putJsonArray("disabled_providers") { off.forEach { add(JsonPrimitive(it)) } } })
        runCatching { Graph.api.disposeAll() }
        runCatching { Graph.catalog.refresh() }
    }

    /** The providers added here (they carry our mark), switched-off ones left out. */
    suspend fun list(): List<Pair<String, String>> {
        val cfg = runCatching { Graph.api.config() }.getOrNull() ?: return emptyList()
        val off = disabledList(cfg)
        val prov = cfg["provider"] as? JsonObject ?: return emptyList()
        return prov.mapNotNull { (id, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val opts = o["options"] as? JsonObject ?: return@mapNotNull null
            if (opts[MARK] == null || id in off) null else id to ((o["name"] as? JsonPrimitive)?.content ?: id)
        }
    }

    fun isCustom(id: String, cfg: JsonObject?): Boolean =
        ((cfg?.get("provider") as? JsonObject)?.get(id) as? JsonObject)?.get("options")?.let { (it as? JsonObject)?.get(MARK) } != null

    private suspend fun disabledList(cfg: JsonObject? = null): List<String> =
        ((cfg ?: runCatching { Graph.api.config() }.getOrNull())?.get("disabled_providers") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()

    private val Json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
}
