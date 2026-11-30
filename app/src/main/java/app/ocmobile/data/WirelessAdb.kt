package app.ocmobile.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import app.ocmobile.Graph
import app.ocmobile.MainActivity
import app.ocmobile.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Wireless debugging (adb) for the agent, set up from the app.
 *
 * adb runs inside the Ubuntu of the app. Android announces the pairing port and the connection port on the
 * local network (mDNS), so the app finds them by itself: the user only types the 6-digit code, in a
 * notification, without leaving the pairing dialog. The adb server is kept running by the app (a separate
 * process inside proot would be killed when its proot ends), and it listens on localhost:5037, so the agent's
 * own `adb` finds the same connection.
 */
object WirelessAdb {
    private const val CHANNEL = "adb"
    private const val NOTE_ID = 4107
    private const val PAIR_TYPE = "_adb-tls-pairing._tcp"
    private const val CONNECT_TYPE = "_adb-tls-connect._tcp"
    private const val ACTION_CODE = "app.ocmobile.ADB_CODE"
    private const val HOST = "127.0.0.1"
    private const val ADB = "/usr/bin/adb"

    /** One line for the Phone tools row. */
    val status = MutableStateFlow("Not connected")
    val connected = MutableStateFlow(false)

    private val ctx get() = Graph.app
    private val lock = Mutex()
    private var server: Process? = null
    private var pairing: Job? = null
    @Volatile private var lastTry = 0L

    private fun adbInstalled() = Graph.paths.host(ADB).exists()

    // ---------- called from the UI ----------

    /** Tap on the row: pair the first time, reconnect afterwards. */
    fun onTap(from: Context) {
        if (Graph.prefs.adbPaired) reconnect(from) else startPairing(from)
    }

    /** Opens Developer options and waits for the pairing dialog; the code is then asked in a notification. */
    fun startPairing(from: Context) {
        pairing?.cancel()
        openDeveloperSettings(from)
        pairing = Graph.scope.launch(Dispatchers.IO) {
            if (!ensureAdb()) return@launch
            status.value = "Open “Pair device with pairing code”"
            note("Wireless debugging", "Turn on Wireless debugging, then tap “Pair device with pairing code”.", ongoing = true)
            val port = discover(PAIR_TYPE, 180_000)
            if (port == null) {
                status.value = "Pairing dialog not found. Try again"
                note("Wireless debugging", "I did not see the pairing dialog. Tap the row in Phone tools to try again.")
                return@launch
            }
            status.value = "Type the code in the notification"
            askCode(port)
        }
    }

    fun reconnect(from: Context? = null) {
        Graph.scope.launch(Dispatchers.IO) {
            lock.withLock {
                if (!ensureAdb()) return@withLock
                if (!connect() && from != null) openDeveloperSettings(from)
            }
        }
    }

    /** When the screen opens: shows the real state without starting anything if it was never paired. */
    fun check() {
        if (!Graph.prefs.adbPaired) return
        Graph.scope.launch(Dispatchers.IO) { lock.withLock { if (adbInstalled()) refresh() } }
    }

    /** When the app opens: if it was paired before, connect again by itself. Android changes the port often. */
    fun onAppOpen() {
        if (!Graph.isPrefsReady() || !Graph.prefs.adbPaired || !Graph.paths.rootfsReady || !adbInstalled()) return
        val now = System.currentTimeMillis()
        if (now - lastTry < 20_000) return
        lastTry = now
        Graph.scope.launch(Dispatchers.IO) { lock.withLock { if (!refresh()) connect() } }
    }

    // ---------- the notification with the code ----------

    private fun askCode(port: Int, hint: String = "Type the 6-digit code shown in the dialog.") {
        val input = RemoteInput.Builder("code").setLabel("6-digit code").build()
        val intent = Intent(ctx, Receiver::class.java).setAction(ACTION_CODE).putExtra("port", port)
        val pi = PendingIntent.getBroadcast(ctx, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val action = Notification.Action.Builder(null, "Type code", pi).addRemoteInput(input).build()
        note("Pairing code", hint, ongoing = true, action = action)
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val port = i.getIntExtra("port", 0)
            val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence("code")?.toString().orEmpty().filter { it.isDigit() }
            if (port == 0) return
            if (code.length != 6) { askCode(port, "The code has 6 digits. Try again."); return }
            note("Wireless debugging", "Pairing…", ongoing = true)
            Graph.scope.launch(Dispatchers.IO) { lock.withLock { pairWith(port, code) } }
        }
    }

    private suspend fun pairWith(port: Int, code: String) {
        status.value = "Pairing…"
        startServer()
        val out = guest("$ADB pair $HOST:$port $code", 40).second
        if (!out.contains("Successfully paired", ignoreCase = true)) {
            status.value = "Pairing failed. Try again"
            note("Pairing failed", out.lines().lastOrNull { it.isNotBlank() }?.take(120) ?: "No answer from adb.")
            return
        }
        Graph.prefs.adbPaired = true
        // the pairing dialog closes by itself; the connection port shows up a moment later
        delay(1500)
        connect()
    }

    // ---------- adb ----------

    /** Looks for the connection port and runs `adb connect`. */
    private suspend fun connect(): Boolean {
        status.value = "Connecting…"
        startServer()
        val port = discover(CONNECT_TYPE, 8_000)
        if (port == null) {
            setConnected(false, "Turn on Wireless debugging (needs Wi-Fi)")
            note("Wireless debugging", "Not connected. Turn on Wireless debugging in Developer options, with Wi-Fi on.", timeoutMs = 15_000)
            return false
        }
        guest("$ADB disconnect >/dev/null 2>&1; $ADB connect $HOST:$port", 30)
        val ok = refresh()
        if (ok) note("Wireless debugging connected", "The agent can use adb now.", timeoutMs = 6_000)
        else note("Wireless debugging", "Could not connect. Pair again from Phone tools.", timeoutMs = 15_000)
        return ok
    }

    private suspend fun refresh(): Boolean {
        startServer()
        val out = guest("$ADB devices", 20).second
        val ok = out.lines().any { !it.startsWith("List") && Regex("\\sdevice\\s*$").containsMatchIn(it) }
        setConnected(ok, if (ok) "Connected" else "Not connected")
        return ok
    }

    private fun setConnected(ok: Boolean, text: String) { connected.value = ok; status.value = text }

    private suspend fun ensureAdb(): Boolean {
        if (!Graph.paths.rootfsReady) { status.value = "Install the local runtime first"; return false }
        if (adbInstalled()) return true
        status.value = "Installing adb…"
        guest("apt-get update && apt-get install -y --no-install-recommends android-tools-adb", 900)
        if (adbInstalled()) return true
        status.value = "Could not install adb (needs internet)"
        return false
    }

    /** The adb server stays alive as a process of the app; the agent's `adb` talks to it on localhost:5037. */
    private suspend fun startServer() {
        if (server?.isAlive == true) return
        server = runCatching {
            Graph.runtime.startGuest(listOf(ADB, "nodaemon", "server"), "/root", emptyMap(), File(Graph.paths.tmp, "adb-server.log"))
        }.getOrNull()
        delay(1500)
    }

    private suspend fun guest(script: String, timeoutSec: Long): Pair<Int, String> {
        val sb = StringBuffer()
        val rc = Graph.runtime.runGuest(listOf("/bin/bash", "-lc", script), timeoutSec = timeoutSec) { sb.append(it).append('\n') }
        return rc to sb.toString()
    }

    private fun openDeveloperSettings(from: Context) {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK
        runCatching { from.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(flags)) }
            .onFailure { runCatching { from.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(flags)) } }
    }

    // ---------- finding the ports on the local network ----------

    /** Port of the first service of [type] announced by this phone, or null. The host is always localhost. */
    @Suppress("DEPRECATION")
    private suspend fun discover(type: String, timeoutMs: Long): Int? = withContext(Dispatchers.Main) {
        val nsd = ctx.getSystemService(NsdManager::class.java)
        val found = CompletableDeferred<Int?>()
        val handler = Handler(Looper.getMainLooper())
        val resolver = object : NsdManager.ResolveListener {
            override fun onResolveFailed(s: NsdServiceInfo, code: Int) {
                // two services found at once: Android resolves one at a time
                if (code == NsdManager.FAILURE_ALREADY_ACTIVE && !found.isCompleted) {
                    handler.postDelayed({ runCatching { nsd.resolveService(s, this) } }, 300)
                }
            }
            override fun onServiceResolved(s: NsdServiceInfo) { if (s.port > 0) found.complete(s.port) }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(t: String, code: Int) { found.complete(null) }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceFound(s: NsdServiceInfo) { runCatching { nsd.resolveService(s, resolver) } }
            override fun onServiceLost(s: NsdServiceInfo) {}
        }
        val started = runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess
        if (!started) return@withContext null
        try { withTimeoutOrNull(timeoutMs) { found.await() } } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    // ---------- notifications ----------

    private fun note(title: String, text: String, ongoing: Boolean = false, action: Notification.Action? = null, timeoutMs: Long = 0) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wireless debugging", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
        if (timeoutMs > 0) b.setTimeoutAfter(timeoutMs)
        if (action != null) b.addAction(action)
        nm.notify(NOTE_ID, b.build())
    }
}
