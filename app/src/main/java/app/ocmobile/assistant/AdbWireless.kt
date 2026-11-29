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
        if (connectPort != 0 && connect()) return
        waitingPair = true
        state.value = State("En Opciones de desarrollador abre Depuracion inalambrica y toca Vincular dispositivo con codigo", busy = true)
        runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (pairPort != 0) AdbNotice.ask(c)
    }

    private fun refsKeep() {}

    suspend fun pair(rawCode: String) {
        val code = rawCode.filter { it.isDigit() }.take(6)
        val port = pairPort
        if (code.length != 6) { state.value = State("El codigo tiene 6 digitos"); return }
        if (port == 0) { state.value = State("No veo la ventana de vinculacion. Toca Vincular dispositivo con codigo y reintenta"); return }
        state.value = State("Vinculando...", busy = true)
        val out = StringBuilder()
        Graph.runtime.runGuest(listOf("/bin/bash", "-lc", "adb pair 127.0.0.1:$port $code"), timeoutSec = 60) { out.appendLine(it) }
        if (!out.contains("Successfully paired")) {
            state.value = State("No se pudo vincular: " + out.lines().lastOrNull { it.isNotBlank() }.orEmpty().take(80))
            return
        }
        waitingPair = false
        repeat(20) { if (connectPort == 0) delay(500) }
        connect()
    }

    suspend fun connect(): Boolean {
        val p = connectPort
        if (p == 0) { state.value = State("Esperando la Depuracion inalambrica (activala en Opciones de desarrollador)"); return false }
        if (!busy.compareAndSet(false, true)) return state.value.connected
        try {
            writePort(p)
            val out = StringBuilder()
            Graph.runtime.runGuest(
                listOf("/bin/bash", "-lc", "adb connect 127.0.0.1:$p >/dev/null 2>&1; adb -s 127.0.0.1:$p shell echo adb_ok"),
                timeoutSec = 40
            ) { out.appendLine(it) }
            val ok = out.contains("adb_ok")
            state.value = when {
                ok -> State("Conectado (puerto $p)", connected = true)
                out.contains("not found") -> State("Falta instalar adb: toca Conectar")
                else -> State("Sin vincular o sin permiso: toca Conectar")
            }
            return ok
        } finally { busy.set(false) }
    }

    fun pairAsync(code: String) { scope.launch { pair(code) } }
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
                .setContentText("Toca Escribir codigo y pon los 6 digitos que ves en pantalla")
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
