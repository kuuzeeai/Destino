package app.ocmobile.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import app.ocmobile.Graph
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Depuracion inalambrica del propio telefono, usando el adb de Ubuntu (proot).
 * - Vincular: aparece una notificacion con casilla; escribes el codigo de 6 digitos sin salir de Ajustes.
 * - Reconectar: se detecta solo el puerto (mDNS) cada vez que cambia y se guarda en /root/.adb_port.
 * - El agente usa el comando `phone` (reconecta solo): phone shell input tap 500 900
 */
object AdbWireless {
    data class State(val text: String, val connected: Boolean = false, val busy: Boolean = false)

    val state = MutableStateFlow(State("Sin conectar"))

    private const val PAIR = "_adb-tls-pairing._tcp"
    private const val CONN = "_adb-tls-connect._tcp"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appCtx: Context? = null
    private var nsd: NsdManager? = null
    private var pairL: NsdManager.DiscoveryListener? = null
    private var connL: NsdManager.DiscoveryListener? = null
    private var refs = 0
    private val busy = AtomicBoolean(false)
    @Volatile var pairPort = 0
    @Volatile var connectPort = 0
    @Volatile var waitingPair = false

    private val HELPER = """#!/bin/bash
# phone: usa el adb de este telefono (depuracion inalambrica) y reconecta solo.
# Ejemplos: phone shell input tap 500 900 | phone shell am start -n com.whatsapp/.Main | phone exec-out screencap -p > /root/pantalla.png
P=§(cat /root/.adb_port 2>/dev/null)
if [ -z "§P" ]; then echo "Depuracion inalambrica sin conectar. Abre Ajustes > Asistente > Conectar." >&2; exit 1; fi
adb connect 127.0.0.1:§P >/dev/null 2>&1
exec adb -s 127.0.0.1:§P "§@"
""".replace('§', '$')

    @Synchronized
    fun start(ctx: Context) {
        val c = ctx.applicationContext
        appCtx = c; AssistantPrefs.init(c)
        if (refs++ > 0) return
        val n = c.getSystemService(Context.NSD_SERVICE) as NsdManager
        nsd = n
        pairL = listener(PAIR); connL = listener(CONN)
        runCatching { n.discoverServices(PAIR, NsdManager.PROTOCOL_DNS_SD, pairL) }
        runCatching { n.discoverServices(CONN, NsdManager.PROTOCOL_DNS_SD, connL) }
    }

    @Synchronized
    fun stop() {
        if (refs == 0) return
        if (--refs > 0) return
        runCatching { nsd?.stopServiceDiscovery(pairL) }
        runCatching { nsd?.stopServiceDiscovery(connL) }
    }

    private fun listener(type: String) = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String?) {}
        override fun onDiscoveryStopped(serviceType: String?) {}
        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        override fun onServiceFound(serviceInfo: NsdServiceInfo) { resolve(serviceInfo, type, 0) }
        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            if (type == PAIR) { pairPort = 0; appCtx?.let { AdbNotice.cancel(it) } }
            else {
                // la Depuracion inalambrica se apago o se perdio el Wi-Fi: ya no esta conectada
                connectPort = 0
                state.value = State("La Depuración inalámbrica se apagó o se perdió el Wi-Fi. Actívala y toca Probar conexión")
            }
        }
    }

    private fun resolve(s: NsdServiceInfo, type: String, tries: Int) {
        val n = nsd ?: return
        runCatching {
            n.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    if (tries < 6) scope.launch { delay(700); resolve(s, type, tries + 1) }
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) { found(type, serviceInfo.port) }
            })
        }
    }

    private fun found(type: String, port: Int) {
        val c = appCtx ?: return
        if (type == PAIR) {
            pairPort = port
            if (waitingPair) AdbNotice.ask(c)
        } else {
            connectPort = port
            writePort(port)
            if (AssistantPrefs.adbAuto && helperInstalled()) scope.launch { connect() }
        }
    }

    private fun helperFile() = Graph.paths.host("/usr/local/bin/phone")
    private fun helperInstalled() = helperFile().exists()

    private fun writePort(p: Int) {
        runCatching { Graph.paths.host("/root").mkdirs(); Graph.paths.host("/root/.adb_port").writeText(p.toString()) }
    }

    private fun writeHelper() {
        val f = helperFile()
        f.parentFile?.mkdirs()
        f.writeText(HELPER)
        f.setExecutable(true, false)
    }

    private suspend fun ensureAdb(): Boolean {
        state.value = State("Instalando adb (solo la primera vez)...", busy = true)
        val cmd = "command -v adb >/dev/null || (apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends adb || DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends android-tools-adb); command -v adb"
        val rc = Graph.runtime.runGuest(listOf("/bin/bash", "-lc", cmd), timeoutSec = 1500) { line ->
            state.value = State("Instalando adb: " + line.take(60), busy = true)
        }
        return rc == 0
    }

    /** Paso unico para el usuario: toca "Conectar". */
    suspend fun begin(ctx: Context) {
        val c = ctx.applicationContext
        start(c); refsKeep()
        if (!ensureAdb()) { state.value = State("No pude instalar adb. Revisa internet y que el servidor de Destino este encendido."); return }
        writeHelper()
        state.value = State("Probando si ya esta vinculado...", busy = true)
        if (connect()) return
        waitingPair = true
        state.value = State("En Opciones de desarrollador abre Depuracion inalambrica y toca Vincular dispositivo con codigo", busy = true)
        runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (pairPort != 0) AdbNotice.ask(c)
    }

    private fun refsKeep() {}

    /** Acepta los 6 digitos solos, o "puerto codigo" (ej. 42311 123456) si no se vio la ventana de vinculacion. */
    suspend fun pair(raw: String) {
        val digits = raw.filter { it.isDigit() }
        val nums = Regex("\\d+").findAll(raw).map { it.value }.toList()
        var port = pairPort
        val code: String
        if (digits.length == 6) code = digits
        else if (nums.size >= 2) { port = nums[0].toIntOrNull() ?: 0; code = nums[1].take(6) }
        else code = digits.take(6)
        if (code.length != 6) { state.value = State("El codigo tiene 6 digitos. Si no conecta, escribe: puerto codigo (ej. 42311 123456)"); return }
        if (port == 0) { state.value = State("No veo la ventana de vinculacion. Escribe: puerto codigo (ej. 42311 123456)"); return }
        state.value = State("Vinculando...", busy = true)
        val out = StringBuilder()
        Graph.runtime.runGuest(listOf("/bin/bash", "-lc", "adb pair 127.0.0.1:$port $code"), timeoutSec = 60) { out.appendLine(it) }
        if (!out.contains("Successfully paired")) {
            state.value = State("No se pudo vincular: " + out.lines().lastOrNull { it.isNotBlank() }.orEmpty().take(80))
            return
        }
        waitingPair = false
        // el puerto de CONEXION es otro distinto al de vinculacion: se espera a que aparezca o se busca solo
        state.value = State("Vinculado. Buscando el puerto de conexion...", busy = true)
        repeat(10) { if (connectPort == 0) delay(500) }
        connect()
    }

    /** Conecta. Si no se sabe el puerto (o ya cambio) lo busca solo; tambien se puede dar a mano (manualPort). */
    suspend fun connect(manualPort: Int = 0): Boolean {
        if (!busy.compareAndSet(false, true)) return state.value.connected
        try {
            val known = if (manualPort != 0) manualPort else connectPort
            state.value = State("Conectando...", busy = true)
            if (known != 0 && tryConnect(known)) return true
            if (manualPort != 0) { state.value = State(failText()); return false }
            state.value = State("Buscando el puerto de la Depuracion inalambrica...", busy = true)
            val found = scanConnectPort()
            if (found != 0 && found != known && tryConnect(found)) return true
            state.value = if (found == 0 && known == 0)
                State("No encuentro la Depuracion inalambrica. Activala en Opciones de desarrollador o usa Conectar a mano")
            else State(failText())
            return false
        } finally { busy.set(false) }
    }

    @Volatile private var lastOut = ""

    private fun failText(): String = when {
        lastOut.contains("not found") -> "Falta instalar adb: toca Conectar"
        lastOut.contains("unauthorized") || lastOut.contains("failed to authenticate") -> "El telefono no confia: vuelve a vincular con el codigo"
        else -> "No conecta. Si es la primera vez, vincula con el codigo; si ya lo hiciste, usa Conectar a mano con el puerto de la pantalla"
    }

    private suspend fun tryConnect(p: Int): Boolean {
        writePort(p)
        val out = StringBuilder()
        Graph.runtime.runGuest(
            listOf("/bin/bash", "-lc", "adb connect 127.0.0.1:$p >/dev/null 2>&1; adb -s 127.0.0.1:$p shell echo adb_ok"),
            timeoutSec = 40
        ) { out.appendLine(it) }
        lastOut = out.toString()
        val ok = lastOut.contains("adb_ok")
        if (ok) { connectPort = p; state.value = State("Conectado (puerto $p)", connected = true) }
        return ok
    }

    /** true/false segun este encendida la Depuracion inalambrica en el telefono; null si Android no deja saberlo. */
    fun wifiDebugOn(ctx: Context): Boolean? =
        runCatching { Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled") == 1 }.getOrNull()

    /** Mira (sin proot, es instantaneo) si el puerto sigue contestando; si ya no, lo marca como desconectado. */
    suspend fun watch() {
        val p = connectPort
        if (p == 0 || !state.value.connected) return
        val alive = withContext(Dispatchers.IO) { probe(p) }
        if (!alive && state.value.connected) state.value = State("Se perdió la conexión (la Depuración inalámbrica se apagó o cambió de puerto). Toca Probar conexión")
    }

    /** Un puerto con adb "TLS" responde STLS cuando le mandas el saludo de adb (CNXN). Asi se distingue de otras apps. */
    private fun probe(port: Int): Boolean {
        return try {
            java.net.Socket().use { sock ->
                sock.connect(java.net.InetSocketAddress("127.0.0.1", port), 200)
                sock.soTimeout = 700
                val data = "host::\u0000".toByteArray()
                val cmd = 0x4e584e43 // "CNXN"
                val h = java.nio.ByteBuffer.allocate(24).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                h.putInt(cmd); h.putInt(0x01000001); h.putInt(4096); h.putInt(data.size); h.putInt(0); h.putInt(cmd.inv())
                val o = sock.getOutputStream()
                o.write(h.array()); o.write(data); o.flush()
                val r = ByteArray(4)
                var n = 0
                while (n < 4) { val k = sock.getInputStream().read(r, n, 4 - n); if (k < 0) break; n += k }
                n == 4 && String(r) == "STLS"
            }
        } catch (e: Exception) { false }
    }

    private suspend fun scanRange(range: IntRange): Int = withContext(Dispatchers.IO) {
        val found = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(48)
        try {
            val tasks = range.map { port ->
                java.util.concurrent.Callable<Unit> {
                    if (found.get() == 0 && port != pairPort && probe(port)) { found.compareAndSet(0, port) }
                    Unit
                }
            }
            pool.invokeAll(tasks)
        } finally { pool.shutdownNow() }
        found.get()
    }

    /** Busca en este mismo telefono el puerto de conexion de la Depuracion inalambrica (cambia cada vez que se activa). */
    suspend fun scanConnectPort(): Int {
        val a = scanRange(30000..50000)
        if (a != 0) return a
        return scanRange(1025..29999).takeIf { it != 0 } ?: scanRange(50001..65535)
    }

    fun pairAsync(code: String) { scope.launch { pair(code) } }
    fun connectManualAsync(port: Int) { scope.launch { connect(port) } }
}

/** Notificacion con casilla para escribir el codigo de vinculacion. */
object AdbNotice {
    const val CH = "adb_pair"
    const val ID = 4418
    const val ACTION = "app.ocmobile.assistant.ADB_PAIR"
    const val KEY = "code"

    fun ask(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Vincular depuracion inalambrica", NotificationManager.IMPORTANCE_HIGH))
        val ri = RemoteInput.Builder(KEY).setLabel("Codigo de 6 digitos").build()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(c, 2, Intent(c, AdbReceiver::class.java).setAction(ACTION), flags)
        val act = Notification.Action.Builder(Icon.createWithResource(c, android.R.drawable.ic_menu_edit), "Escribir codigo", pi).addRemoteInput(ri).build()
        nm.notify(
            ID,
            Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Vincular depuracion inalambrica")
                .setContentText("Toca Escribir codigo y pon los 6 digitos. Si falla: puerto y codigo, ej. 42311 123456")
                .addAction(act)
                .build()
        )
    }

    fun info(c: Context, text: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.notify(
            ID,
            Notification.Builder(c, CH).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Depuracion inalambrica").setContentText(text).setAutoCancel(true).build()
        )
    }

    fun cancel(c: Context) { c.getSystemService(NotificationManager::class.java).cancel(ID) }
}

class AdbReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence(AdbNotice.KEY)?.toString().orEmpty()
        AdbNotice.info(c, "Vinculando...")
        val app = c.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            AdbWireless.pair(code)
            AdbNotice.info(app, AdbWireless.state.value.text)
        }
    }
}
