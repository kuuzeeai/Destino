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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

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
    private const val ACTION_PORT = "app.ocmobile.ADB_PORT"
    private const val HOST = "127.0.0.1"
    private const val ADB = "/usr/bin/adb"

    /** One line for the Phone tools row. */
    val status = MutableStateFlow("No conectada")
    val connected = MutableStateFlow(false)

    private val ctx get() = Graph.app
    private val ipPort = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3}):(\d{4,5})\b""")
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
            status.value = "Abre «Vincular dispositivo con código»"
            note("Depuración inalámbrica", "Activa la depuración inalámbrica y toca «Vincular dispositivo con código».", ongoing = true)
            val port = discover(PAIR_TYPE, 180_000).firstOrNull()
            if (port == null) {
                status.value = "No encontré el cuadro de vincular. Intenta de nuevo"
                note("Depuración inalámbrica", "No vi el cuadro de vincular. Toca la fila en Herramientas del teléfono para intentarlo otra vez.")
                return@launch
            }
            status.value = "Escribe el código en la notificación"
            askCode(port)
        }
    }

    fun reconnect(from: Context? = null) {
        Graph.scope.launch(Dispatchers.IO) {
            lock.withLock {
                if (!ensureAdb()) return@withLock
                if (!connect(user = true) && from != null) openDeveloperSettings(from)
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
        Graph.scope.launch(Dispatchers.IO) { lock.withLock { if (!refresh()) connect(user = false) } }
    }

    // ---------- the notification with the code ----------

    private fun askCode(port: Int, hint: String = "Escribe el código de 6 dígitos que sale en el cuadro.") {
        val input = RemoteInput.Builder("text").setLabel("Código de 6 dígitos").build()
        val intent = Intent(ctx, Receiver::class.java).setAction(ACTION_CODE).putExtra("port", port)
        val pi = PendingIntent.getBroadcast(ctx, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val action = Notification.Action.Builder(null, app.ocmobile.data.I18n.t("Escribir código"), pi).addRemoteInput(input).build()
        note("Código de vinculación", hint, ongoing = true, action = action)
    }

    /** Last resort: the user types the port that Android shows next to the IP address. */
    private fun askPort(hint: String = "Escribe el puerto que sale junto a la dirección IP en Depuración inalámbrica.") {
        val input = RemoteInput.Builder("text").setLabel("Puerto (5 dígitos)").build()
        val intent = Intent(ctx, Receiver::class.java).setAction(ACTION_PORT)
        val pi = PendingIntent.getBroadcast(ctx, 2, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val action = Notification.Action.Builder(null, app.ocmobile.data.I18n.t("Escribir puerto"), pi).addRemoteInput(input).build()
        status.value = "Escribe el puerto en la notificación"
        note("Puerto de conexión", hint, ongoing = true, action = action)
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val typed = RemoteInput.getResultsFromIntent(i)?.getCharSequence("text")?.toString().orEmpty().filter { it.isDigit() }
            if (i.action == ACTION_PORT) {
                val port = typed.toIntOrNull() ?: 0
                if (port !in 1024..65535) { askPort("Ese puerto no es válido. Escribe solo los números."); return }
                note("Depuración inalámbrica", "Conectando…", ongoing = true)
                Graph.scope.launch(Dispatchers.IO) { lock.withLock { if (ensureAdb()) connectTo(port, user = true) } }
                return
            }
            val port = i.getIntExtra("port", 0)
            if (port == 0) return
            if (typed.length != 6) { askCode(port, "El código tiene 6 dígitos. Inténtalo otra vez."); return }
            note("Depuración inalámbrica", "Vinculando…", ongoing = true)
            Graph.scope.launch(Dispatchers.IO) { lock.withLock { pairWith(port, typed) } }
        }
    }

    private suspend fun pairWith(port: Int, code: String) {
        status.value = "Vinculando…"
        startServer()
        val out = guest("$ADB pair $HOST:$port $code", 40).second
        if (!out.contains("Successfully paired", ignoreCase = true)) {
            status.value = "No se pudo vincular. Intenta de nuevo"
            note("No se pudo vincular", out.lines().lastOrNull { it.isNotBlank() }?.take(120) ?: "adb no respondió.")
            return
        }
        Graph.prefs.adbPaired = true
        // the pairing dialog closes by itself; the connection port shows up a moment later
        delay(1500)
        connect(user = true)
    }

    // ---------- adb ----------

    /**
     * Finds the connection port and connects. Android changes it often and sometimes announces it late, so when the
     * user asked for it there are four ways, in this order: read it from the screen they are on, look for it on the
     * network three times, open Wireless debugging and read it there (needs Screen control), and ask them to type it.
     * When the app reconnects by itself ([user] = false) it tries once, quietly.
     */
    private suspend fun connect(user: Boolean): Boolean {
        status.value = "Conectando…"
        startServer()
        val tried = HashSet<Int>()
        suspend fun attempt(ports: List<Int>): Boolean {
            for (p in ports) {
                if (p !in 1024..65535 || !tried.add(p)) continue
                if (tryPort(p)) return true
            }
            return false
        }
        // 1) el último que funcionó  2) el que publica Android  3) el que se ve en pantalla
        if (attempt(listOfNotNull(Graph.prefs.adbPort.toIntOrNull()))) return done(user)
        if (attempt(listOfNotNull(systemPort()))) return done(user)
        if (user && attempt(listOfNotNull(readPort()))) return done(user)
        // 4) anuncios en la red, solo los de este teléfono
        val tries = if (user) 3 else 1
        for (n in 1..tries) {
            if (n > 1) status.value = "Buscando el puerto… (intento $n de $tries)"
            if (attempt(discover(CONNECT_TYPE, if (user) 5_000 else 3_000))) return done(user)
        }
        // 5) escanear los puertos del propio teléfono
        status.value = "Escaneando puertos…"
        if (attempt(scanPorts())) return done(user)
        // 6) abrir Ajustes y leerlo
        if (user) {
            status.value = "Leyendo el puerto de la pantalla…"
            if (attempt(listOfNotNull(portFromSettings()))) return done(user)
        }
        setConnected(false, if (user) "No conectada" else "No conectada · activa la depuración inalámbrica")
        if (user) askPort()
        return false
    }

    /** Prueba un puerto, con un reintento, y lo guarda si conecta. */
    private suspend fun tryPort(port: Int): Boolean {
        repeat(2) {
            guest("$ADB disconnect >/dev/null 2>&1; $ADB connect $HOST:$port", 20)
            if (refresh()) { Graph.prefs.adbPort = port.toString(); return true }
            delay(300)
        }
        return false
    }

    private fun done(user: Boolean): Boolean {
        if (user) note("Depuración inalámbrica conectada", "Ya puedes pedirle al agente que use adb.", timeoutMs = 6_000)
        return true
    }

    private fun systemPort(): Int? = runCatching {
        Runtime.getRuntime().exec(arrayOf("getprop", "service.adb.tls.port")).inputStream.bufferedReader().use { it.readText().trim().toIntOrNull() }
    }.getOrNull()

    /** Puertos abiertos en 127.0.0.1 dentro del rango que usa Android. */
    private suspend fun scanPorts(): List<Int> = withContext(Dispatchers.IO) {
        val open = ArrayList<Int>()
        withTimeoutOrNull(20_000) {
            for (block in (30000..49999).chunked(64)) {
                open += coroutineScope {
                    block.map { p ->
                        async {
                            runCatching { Socket().use { it.connect(InetSocketAddress(HOST, p), 150) }; p }.getOrNull()
                        }
                    }.awaitAll().filterNotNull()
                }
            }
        }
        open.filter { it.toString() != Graph.prefs.serverPort }.take(8)
    }

    private suspend fun connectTo(port: Int, user: Boolean): Boolean {
        startServer()
        guest("$ADB disconnect >/dev/null 2>&1; $ADB connect $HOST:$port", 30)
        val ok = refresh()
        if (ok) Graph.prefs.adbPort = port.toString()
        if (user) {
            if (ok) note("Depuración inalámbrica conectada", "Ya puedes pedirle al agente que use adb.", timeoutMs = 6_000)
            else note("Depuración inalámbrica", "No pude conectar. Vincula de nuevo desde Herramientas del teléfono.", timeoutMs = 15_000)
        }
        return ok
    }

    /** The port from the screen the user is on now, if it is the Wireless debugging page. No navigation. */
    private fun readPort(): Int? {
        if (ScreenService.inst == null) return null
        return runCatching { ipPort.find(ScreenControl.screen())?.groupValues?.get(2)?.toIntOrNull() }.getOrNull()
    }

    /** Opens Developer options, goes into Wireless debugging and reads the port; then brings the app back. */
    private suspend fun portFromSettings(): Int? {
        if (ScreenService.inst == null) return null
        openDeveloperSettings(ctx)
        delay(1200)
        var port = readPort()
        if (port == null) {
            for (label in listOf("Depuración inalámbrica", "Depuración por Wi-Fi", "Wireless debugging")) {
                if (runCatching { ScreenControl.tap(label, null, null, null, 1, false) }.isFailure) continue
                delay(1200)
                port = readPort()
                if (port != null) break
            }
        }
        runCatching { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        return port
    }

    private suspend fun refresh(): Boolean {
        startServer()
        val out = guest("$ADB devices", 20).second
        val ok = out.lines().any { !it.startsWith("List") && Regex("\\sdevice\\s*$").containsMatchIn(it) }
        setConnected(ok, if (ok) "Conectada" else "No conectada")
        return ok
    }

    private fun setConnected(ok: Boolean, text: String) { connected.value = ok; status.value = text }

    private suspend fun ensureAdb(): Boolean {
        if (!Graph.paths.rootfsReady) { status.value = "Instala primero el entorno local"; return false }
        if (adbInstalled()) return true
        status.value = "Instalando adb…"
        guest("apt-get update && apt-get install -y --no-install-recommends android-tools-adb", 900)
        if (adbInstalled()) return true
        status.value = "No pude instalar adb (necesita internet)"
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
    private suspend fun discover(type: String, timeoutMs: Long): List<Int> = withContext(Dispatchers.Main) {
        val nsd = ctx.getSystemService(NsdManager::class.java)
        val ports = LinkedHashSet<Int>()
        val first = CompletableDeferred<Unit>()
        val handler = Handler(Looper.getMainLooper())
        fun resolve(info: NsdServiceInfo) {
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, code: Int) {
                        // Android resuelve de uno en uno
                        if (code == NsdManager.FAILURE_ALREADY_ACTIVE) handler.postDelayed({ resolve(s) }, 300)
                    }
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        if (s.port > 0 && isLocal(s.host)) { ports.add(s.port); first.complete(Unit) }
                    }
                })
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(t: String, code: Int) { first.complete(Unit) }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceFound(s: NsdServiceInfo) { resolve(s) }
            override fun onServiceLost(s: NsdServiceInfo) {}
        }
        val started = runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess
        if (!started) return@withContext emptyList<Int>()
        try {
            withTimeoutOrNull(timeoutMs) { first.await(); delay(400) }
        } finally {
            handler.removeCallbacksAndMessages(null)
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        ports.toList()
    }

    private fun isLocal(host: InetAddress?): Boolean {
        if (host == null) return false
        if (host.isLoopbackAddress) return true
        return runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence().any { n -> n.inetAddresses.asSequence().any { it == host } }
        }.getOrDefault(false)
    }

    // ---------- notifications ----------

    private fun note(title: String, text: String, ongoing: Boolean = false, action: Notification.Action? = null, timeoutMs: Long = 0) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        run {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, app.ocmobile.data.I18n.t("Depuración inalámbrica"), NotificationManager.IMPORTANCE_HIGH))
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
