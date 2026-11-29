package app.ocmobile.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.ocmobile.Graph
import app.ocmobile.data.CHAT_DIR
import app.ocmobile.data.FishTts
import app.ocmobile.ui.screens.assistantText
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Expresiones de los ojitos en la isla. */
enum class Face { Sleep, Awake, Listening, Thinking, Speaking, Happy, Error }

object VoiceAssistant {
    val face = MutableStateFlow(Face.Sleep)
    val level = MutableStateFlow(0f)
    private var session: String? = null

    /** Manda la frase al agente, espera la respuesta y la dice en voz alta (Fish Audio; si falla, la voz del telefono). */
    suspend fun ask(ctx: Context, text: String) {
        face.value = Face.Thinking
        val answer = try {
            val id = session ?: Graph.chats.createSession(CHAT_DIR.also { if (!Graph.devices.isRemote) Graph.paths.host(it).mkdirs() }).id.also { session = it }
            val chat = Graph.chats.chat(id)
            if (chat.directory == null) chat.directory = Graph.chats.session(id)?.directory
            runCatching { chat.load() }
            val before = chat.messages.size
            Graph.chats.send(ctx, id, text, emptyList())
            withTimeoutOrNull(15_000L) { Graph.chats.statuses.first { it[id] != null } }
            withTimeoutOrNull(600_000L) { Graph.chats.statuses.first { it[id] == null } }
            delay(300)
            val reply = chat.messages.drop(before).lastOrNull { !it.info.isUser }
            reply?.let { assistantText(it) }.orEmpty().ifBlank { reply?.info?.errorMessage.orEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AssistantStatus.set { it.copy(error = "El agente no respondió: " + (e.message ?: e.javaClass.simpleName) + ". ¿Está encendido el servidor de Destino?") }
            face.value = Face.Error; delay(2000); return
        }
        if (answer.isBlank()) {
            AssistantStatus.set { it.copy(error = "El agente contestó vacío. Prueba escribirle en un chat para ver si funciona.") }
            face.value = Face.Error; delay(1500); return
        }
        face.value = Face.Speaking
        speak(ctx.applicationContext, answer)
        face.value = Face.Happy
        delay(1500)
    }

    private fun clean(t: String) = t
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("[`*#>_|\\[\\]]"), "")
        .replace(Regex("\\((/|https?://)[^)]*\\)"), "")
        .trim().take(1200)

    private suspend fun speak(ctx: Context, raw: String) {
        val text = clean(raw)
        if (text.isBlank()) return
        if (FishTts.enabled) {
            val ok = suspendCancellableCoroutine<Boolean> { c ->
                FishTts.speak(ctx, text, { if (c.isActive) c.resume(true) }, { _ -> if (c.isActive) c.resume(false) })
                c.invokeOnCancellation { FishTts.stop() }
            }
            if (ok) return
        }
        localSpeak(ctx, text)
    }

    private suspend fun localSpeak(ctx: Context, text: String) = suspendCancellableCoroutine<Unit> { c ->
        var engine: TextToSpeech? = null
        engine = TextToSpeech(ctx) { st ->
            val e = engine
            if (st != TextToSpeech.SUCCESS || e == null) {
                if (c.isActive) c.resume(Unit)
                return@TextToSpeech
            }
            e.language = Locale.forLanguageTag("es")
            e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { e.shutdown(); if (c.isActive) c.resume(Unit) }
                override fun onError(utteranceId: String?) { e.shutdown(); if (c.isActive) c.resume(Unit) }
            })
            e.speak(text, TextToSpeech.QUEUE_FLUSH, null, "asst")
        }
        c.invokeOnCancellation { engine?.shutdown() }
    }
}
