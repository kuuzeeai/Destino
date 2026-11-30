package app.ocmobile.ui.screens

import app.ocmobile.ui.theme.screenBackdrop
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.Graph
import app.ocmobile.api.obj
import app.ocmobile.api.str
import app.ocmobile.data.ActionLog
import app.ocmobile.data.PhoneBridge
import app.ocmobile.data.ScreenControl
import app.ocmobile.data.WirelessAdb
import app.ocmobile.ui.Nav
import app.ocmobile.ui.components.IconBtn
import app.ocmobile.ui.components.OcDialog
import app.ocmobile.ui.components.OcSwitch
import app.ocmobile.ui.components.SectionLabel
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.Oc
import kotlinx.coroutines.launch

/** Spanish title and one-line description of each phone tool (the English ones in PhoneBridge are for the model). */
private val toolEs = mapOf(
    "notify" to ("Notificación" to "Muestra una notificación en el teléfono ahora mismo"),
    "remind" to ("Recordatorios" to "Te recuerda algo más tarde con una notificación"),
    "set_alarm" to ("Alarma" to "Pone una alarma en la app Reloj"),
    "clipboard_read" to ("Leer portapapeles" to "Lee el texto que está en el portapapeles"),
    "clipboard_write" to ("Copiar al portapapeles" to "Pone texto en el portapapeles para que lo pegues donde quieras"),
    "location" to ("Ubicación" to "Obtiene dónde está el teléfono ahora mismo"),
    "take_photo" to ("Cámara" to "Abre la cámara para que tomes una foto"),
    "save_to_downloads" to ("Descargas" to "Copia un archivo a la carpeta Descargas del teléfono"),
    "open_url" to ("Enlaces" to "Abre un enlace en el navegador o en la app que lo maneja"),
    "preview" to ("Vista previa" to "Muestra en la app una página web que el agente construyó"),
    "share" to ("Compartir" to "Abre el menú de compartir de Android con un texto"),
    "ver_pantalla" to ("Leer pantalla" to "Lee lo que hay en la pantalla ahora mismo"),
    "abrir_app" to ("Abrir app" to "Abre una app por su nombre"),
    "tocar" to ("Tocar" to "Toca algo en la pantalla"),
    "escribir" to ("Escribir" to "Escribe texto en un campo"),
    "deslizar" to ("Deslizar" to "Desliza la pantalla para bajar una lista o cambiar de página"),
    "atras" to ("Atrás" to "Pulsa el botón Atrás de Android"),
    "inicio" to ("Inicio" to "Va a la pantalla de inicio"),
    "recientes" to ("Apps recientes" to "Abre la lista de apps recientes"),
    "listar_apps" to ("Listar apps" to "Muestra las apps instaladas con su categoría"),
    "device_status" to ("Estado del teléfono" to "Batería, carga, red, hora local y espacio libre"),
)

/** What the agent can do on the phone: the "phone" MCP server the app runs itself. */
@Composable
fun PhoneToolsScreen(nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    val prefs = Graph.prefs
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var rev by remember { mutableIntStateOf(0) }
    LaunchedEffect(prefs.phoneTools, rev) {
        status = runCatching { Graph.api.mcpStatus().obj(PhoneBridge.NAME)?.str("status") }.getOrNull()
    }
    val located = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { rev++ }
    var screenOn by remember { mutableStateOf(ScreenControl.isEnabled(ctx)) }
    var showLog by remember { mutableStateOf(false) }
    val adbStatus by WirelessAdb.status.collectAsState()
    LaunchedEffect(Unit) { WirelessAdb.check() }
    LaunchedEffect(Unit) { while (true) { screenOn = ScreenControl.isEnabled(ctx); kotlinx.coroutines.delay(1000) } }
    val off = prefs.phoneToolsOff.split(',').filter { it.isNotBlank() }.toSet()

    Column(Modifier.fillMaxSize().screenBackdrop("PhoneToolsScreen1")) {
        TopBar("Herramientas del teléfono", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "El agente corre en este teléfono, así que también puede actuar en él: avisarte, poner una alarma, leer o llenar el portapapeles, tomar una foto, saber dónde estás, guardar archivos en Descargas y mostrarte los sitios que construye.",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 14.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp,
            )
            SettingsGroup {
                SettingsRow(
                    "Dejar que el agente use este teléfono", icon = Ic.Phone,
                    subtitle = when {
                        Graph.devices.isRemote -> "Solo para el servidor de este teléfono"
                        !prefs.phoneTools -> "Desactivado"
                        status == "connected" -> "Conectado · ${PhoneBridge.enabledTools().size} herramientas"
                        status == null -> "Se inicia con el servidor"
                        else -> "Estado: $status"
                    },
                    trailing = { OcSwitch(prefs.phoneTools) { prefs.phoneTools = it; scope.launch { PhoneBridge.register(); rev++ } } },
                )
                SettingsRow(
                    "Control de pantalla", icon = Ic.Phone, chevron = true,
                    subtitle = if (screenOn) "Activado · el agente puede leer la pantalla, tocar, escribir y deslizar" else "Desactivado · actívalo en Accesibilidad de Android",
                    onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) },
                )
                SettingsRow(
                    "Depuración inalámbrica", icon = Ic.Phone, chevron = true,
                    subtitle = if (prefs.adbPaired) adbStatus else "Sin configurar · toca para vincular",
                    onClick = { WirelessAdb.onTap(ctx) },
                )
                if (prefs.adbPaired) SettingsRow(
                    "Vincular de nuevo", icon = Ic.Phone, chevron = true,
                    subtitle = "Usa un código nuevo, por ejemplo con otro Wi-Fi",
                    onClick = { WirelessAdb.startPairing(ctx) },
                )
                SettingsRow("Registro de acciones", icon = Ic.Phone, chevron = true, subtitle = "Lo que el agente hizo en la pantalla", onClick = { showLog = true })
                if (!located) SettingsRow("Permitir ubicación", subtitle = "Necesario para la herramienta de ubicación", icon = Ic.Pin, chevron = true, onClick = {
                    askLocation.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                })
            }
            if (prefs.phoneTools) {
                SectionLabel("Herramientas")
                SettingsGroup {
                    PhoneBridge.all.forEach { t ->
                        SettingsRow(toolEs[t.name]?.first ?: t.title, subtitle = toolEs[t.name]?.second ?: t.desc.substringBefore(". ").removeSuffix("."), trailing = {
                            OcSwitch(t.name !in off) { on -> prefs.phoneToolsOff = (if (on) off - t.name else off + t.name).joinToString(",") }
                        })
                    }
                }
                Txt(
                    "Prueba: “recuérdame en 20 minutos que estire”, “toma una foto del tablero y conviértela en notas”, “guarda el informe en Descargas”.\n\nLa cámara, la alarma, el portapapeles y los enlaces funcionan con la app abierta: Android no deja que las apps los usen en segundo plano.",
                    Modifier.padding(20.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
                )
            }
        }
    }

    if (showLog) {
        val lines = remember { ActionLog.recent(40) }
        OcDialog("Registro de acciones", { showLog = false }, confirmText = "Borrar", onConfirm = { ActionLog.clear(); showLog = false }, dismissText = "Cerrar") {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Txt(
                    if (lines.isEmpty()) "Aún no hay nada." else lines.joinToString("\n"),
                    size = 12.sp, color = c.textDim, lineHeight = 17.sp, raw = true,
                )
            }
        }
    }
}
