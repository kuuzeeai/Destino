package app.ocmobile.isla

import android.content.Context
import app.ocmobile.Graph
import app.ocmobile.data.CHAT_DIR
import app.ocmobile.ui.screens.assistantText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Puente entre la voz y el agente de Destino: lo que dices llega al mismo OpenCode que tiene la app
 * adentro, en un chat propio ("Destino por voz") que sigue entre una frase y otra y que también ves en la lista de chats.
 */
object Asistente {
    private const val INSTRUCCION =
        "(Respuesta hablada: responde en español, en una o dos frases cortas, sin listas, sin markdown ni emojis.) "

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("isla", Context.MODE_PRIVATE)

    @Volatile private var actual: String? = null

    private suspend fun sesion(ctx: Context): String {
        val guardada = prefs(ctx).getString("sesion", null)
        if (guardada != null && Graph.chats.session(guardada) != null) return guardada.also { actual = it }
        if (!Graph.devices.isRemote) Graph.paths.host(CHAT_DIR).mkdirs()
        val id = Graph.chats.createSession(CHAT_DIR).id
        prefs(ctx).edit().putString("sesion", id).apply()
        actual = id
        return id
    }

    /** Empieza una conversación nueva la próxima vez que hables. */
    fun olvidar(ctx: Context) {
        prefs(ctx).edit().remove("sesion").apply()
        actual = null
    }

    /** Manda [texto] al agente y devuelve su respuesta. Se llama desde una corrutina. */
    suspend fun preguntar(ctx: Context, texto: String): String {
        val id = sesion(ctx)
        val chat = Graph.chats.chat(id)
        if (chat.directory == null) chat.directory = Graph.chats.session(id)?.directory
        runCatching { chat.load() }
        val antes = chat.messages.size
        Graph.chats.send(ctx, id, INSTRUCCION + texto, emptyList())
        // espera a que el agente arranque y termine (el estado de la sesión desaparece cuando queda libre)
        withTimeoutOrNull(15_000) { Graph.chats.statuses.first { it[id] != null } }
        withTimeoutOrNull(10 * 60_000) { Graph.chats.statuses.first { it[id] == null } }
        delay(300)
        val resp = chat.messages.drop(antes).lastOrNull { !it.info.isUser }
        return resp?.let { assistantText(it) }.orEmpty().ifBlank { resp?.info?.errorMessage.orEmpty() }
    }

    /** Dices «Destino» otra vez mientras el agente trabaja: se corta lo que estaba haciendo. */
    fun interrumpir() {
        val id = actual ?: return
        Graph.scope.launch { runCatching { Graph.api.abort(id, Graph.chats.session(id)?.directory) } }
    }
}
