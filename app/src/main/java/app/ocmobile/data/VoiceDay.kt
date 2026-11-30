package app.ocmobile.data

import app.ocmobile.Graph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The voice assistant: one chat per day, with the full agent, screen control and wireless debugging.
 * When the call ends the two switches go back to how they were. The model is the last one used.
 */
object VoiceDay {
    private var before: Pair<Boolean, Boolean>? = null
    private var call = 0

    /** Today's voice chat; a new one the first time each day (or if it was deleted). */
    suspend fun chat(): String {
        val today = java.time.LocalDate.now().toString()
        val saved = Graph.prefs.voiceChatId
        if (saved.isNotBlank() && Graph.prefs.voiceChatDay == today) {
            if (Graph.chats.session(saved) == null) Graph.chats.refreshSessions()
            if (Graph.chats.session(saved) != null) return saved
        }
        val dir = CHAT_DIR.also { if (!Graph.devices.isRemote) Graph.paths.host(it).mkdirs() }
        val id = Graph.chats.createSession(dir).id
        Graph.prefs.voiceChatId = id
        Graph.prefs.voiceChatDay = today
        return id
    }

    /** Before each spoken request. */
    suspend fun begin() {
        call++
        if (Graph.devices.isRemote) return
        PhoneBridge.register()
        if (before == null) before = Graph.prefs.aiScreen to Graph.prefs.aiAdb
        WirelessAdb.onAppOpen()
        if (Graph.prefs.aiScreen && Graph.prefs.aiAdb) return
        Graph.prefs.aiScreen = true
        Graph.prefs.aiAdb = true
        PhoneBridge.reconnect()
    }

    /** The call ended: wait for the agent to finish, then put the switches back. */
    fun end() {
        val mine = call
        Graph.scope.launch {
            val id = Graph.prefs.voiceChatId
            kotlinx.coroutines.delay(2_000)
            withTimeoutOrNull(10 * 60_000L) { Graph.chats.statuses.first { it[id] == null } }
            val old = before ?: return@launch
            if (call != mine) return@launch
            before = null
            Graph.prefs.aiScreen = old.first
            Graph.prefs.aiAdb = old.second
            PhoneBridge.reconnect()
        }
    }
}
