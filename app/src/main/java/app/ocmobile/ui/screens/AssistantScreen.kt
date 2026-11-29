package app.ocmobile.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.Graph
import app.ocmobile.assistant.AdbWireless
import app.ocmobile.assistant.AssistantLive
import app.ocmobile.assistant.AssistantPrefs
import app.ocmobile.assistant.AssistantService
import app.ocmobile.assistant.AssistantStatus
import app.ocmobile.assistant.DestinoAccessibility
import app.ocmobile.assistant.IslandOverlay
import app.ocmobile.runtime.RuntimeState
import app.ocmobile.ui.Nav
import app.ocmobile.ui.components.IconBtn
import app.ocmobile.ui.components.OcSwitch
import app.ocmobile.ui.components.SectionLabel
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.Oc
import app.ocmobile.ui.theme.screenBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Ajustes del asistente: voz, permisos, ojitos de la isla (en vivo) y depuracion inalambrica. */
@Composable
fun AssistantScreen(nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    AssistantPrefs.init(ctx)

    var rev by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1500); rev++ } }

    // el interruptor sigue al servicio de verdad (si se cae solo, se apaga); al tocarlo muestra lo pedido unos segundos
    var pendingOn by remember { mutableStateOf<Boolean?>(null) }
    val runningNow = remember(rev) { AssistantService.running }
    val on = pendingOn ?: runningNow
    var liveOn by remember { mutableStateOf(AssistantPrefs.live) }
    var eyes by remember { mutableStateOf(AssistantPrefs.eyes) }
    var wake by remember { mutableStateOf(AssistantPrefs.wake) }
    var groq by remember { mutableStateOf(AssistantPrefs.groq) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(false) }
    var y by remember { mutableIntStateOf(AssistantPrefs.y) }
    var x by remember { mutableIntStateOf(AssistantPrefs.x) }
    var w by remember { mutableIntStateOf(AssistantPrefs.w) }
    var h by remember { mutableIntStateOf(AssistantPrefs.h) }
    var eye by remember { mutableIntStateOf(AssistantPrefs.eye) }
    var stroke by remember { mutableIntStateOf(AssistantPrefs.stroke) }
    var spread by remember { mutableIntStateOf(AssistantPrefs.spread) }
    var auto by remember { mutableStateOf(AssistantPrefs.adbAuto) }
    var camAuto by remember { mutableStateOf(AssistantPrefs.auto) }
    var fx by remember { mutableIntStateOf(AssistantPrefs.fx) }
    var fy by remember { mutableIntStateOf(AssistantPrefs.fy) }
    val adb by AdbWireless.state.collectAsState()

    DisposableEffect(Unit) {
        AdbWireless.start(ctx)
        onDispose { AdbWireless.stop(); IslandOverlay.previewOff() }
    }

    val micOk = remember(rev) { ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val overlayOk = remember(rev) { Settings.canDrawOverlays(ctx) }
    val a11yOk = remember(rev) { DestinoAccessibility.instance != null }
    val battOk = remember(rev) { runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(false) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { rev++ }
    fun openOverlayPerm() { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))) }
    fun live() { IslandOverlay.refresh() }
    fun hold(v: Boolean) { pendingOn = v; scope.launch { delay(2500); pendingOn = null } }

    // mientras la depuracion figura como conectada, se vigila que siga contestando
    LaunchedEffect(adb.connected) {
        while (AdbWireless.state.value.connected) { delay(6000); AdbWireless.watch() }
    }

    Column(Modifier.fillMaxSize().screenBackdrop("AssistantScreen1")) {
        TopBar("Asistente", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {

            SectionLabel("Estado en vivo")
            AssistantLiveStatus(running = runningNow)

            SectionLabel("Voz")
            SettingsGroup {
                SettingsRow(
                    "Activar asistente", icon = Ic.Waveform,
                    subtitle = if (on) "Escuchando: di “$wake”" else "Apagado",
                    trailing = {
                        OcSwitch(on) { want ->
                            if (want) {
                                if (!micOk) askMic.launch(Manifest.permission.RECORD_AUDIO)
                                else { ctx.startForegroundService(Intent(ctx, AssistantService::class.java)); hold(true) }
                            } else { ctx.stopService(Intent(ctx, AssistantService::class.java)); hold(false) }
                        }
                    },
                )
                SettingsRow("Palabra de activación", subtitle = wake, icon = Ic.Sliders, chevron = true, onClick = { dialog = "wake" })
                SettingsRow(
                    "Clave de Groq", icon = Ic.Terminal, chevron = true, onClick = { dialog = "groq" },
                    subtitle = if (groq.isBlank()) "Sin clave: solo voz sin internet" else "Guardada · voz a texto con Whisper",
                )
            }

            SectionLabel("Control del teléfono")
            SettingsGroup {
                SettingsRow(
                    "Accesibilidad", icon = Ic.Shield, chevron = !a11yOk,
                    subtitle = if (a11yOk) "Activa: el asistente puede abrir apps, tocar, deslizar y escribir, y la isla sale de la cámara"
                    else "Toca para activarla: busca Destino en Apps instaladas y enciéndela",
                    onClick = { if (!a11yOk) runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                )
            }
            if (!a11yOk) Txt(
                "Si Android dice “Ajuste restringido”: Ajustes > Apps > Destino > menú de tres puntos > Permitir ajustes restringidos, y vuelve a intentarlo.",
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )

            SectionLabel("Permisos")
            SettingsGroup {
                SettingsRow("Micrófono", subtitle = if (micOk) "Listo" else "Toca para permitir", icon = Ic.Shield, chevron = !micOk, onClick = { if (!micOk) askMic.launch(Manifest.permission.RECORD_AUDIO) })
                SettingsRow("Mostrar sobre otras apps", subtitle = if (overlayOk) "Listo" else if (a11yOk) "No hace falta: la isla usa Accesibilidad" else "Toca para permitir (los ojitos)", icon = Ic.Shield, chevron = !overlayOk && !a11yOk, onClick = { if (!overlayOk && !a11yOk) openOverlayPerm() })
                SettingsRow("Sin ahorro de batería", subtitle = if (battOk) "Listo" else "Toca para permitir (que no se duerma)", icon = Ic.Shield, chevron = !battOk, onClick = {
                    if (!battOk) runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))) }
                })
            }

            SectionLabel("Isla del sistema")
            val liveAllowed = remember(rev) { AssistantLive.allowed(ctx) }
            SettingsGroup {
                SettingsRow(
                    "Mostrar en la isla del sistema", icon = Ic.Phone,
                    subtitle = if (AssistantLive.supported) "Como el reproductor de música: sale mientras escucha, piensa y habla"
                    else "Este teléfono tiene Android ${Build.VERSION.RELEASE}: hace falta Android 16 o más nuevo",
                    trailing = { OcSwitch(liveOn) { liveOn = it; AssistantPrefs.live = it; if (!it) AssistantLive.hide(ctx) } },
                )
                SettingsRow(
                    "Permiso de Actualizaciones en vivo", icon = Ic.Shield,
                    subtitle = when {
                        !AssistantLive.supported -> "No disponible en este Android"
                        liveAllowed == true -> "Listo ✓"
                        liveAllowed == false -> "Falta: toca y activa las Actualizaciones en vivo de Destino"
                        else -> "No pude comprobarlo: toca para abrir los ajustes de notificaciones"
                    },
                    chevron = AssistantLive.supported && liveAllowed != true,
                    onClick = { if (AssistantLive.supported && liveAllowed != true) AssistantLive.openSettings(ctx) },
                )
                SettingsRow(
                    "Probar la isla del sistema", icon = Ic.Waveform, chevron = true,
                    subtitle = "Muestra Escuchando, Pensando y Hablando unos segundos",
                    onClick = { if (AssistantLive.supported) scope.launch { AssistantLive.demo(ctx) } },
                )
            }
            Txt(
                "En Xiaomi, la Super Isla muestra las Actualizaciones en vivo de otras apps según la versión de HyperOS (por lo que leí, desde la 3.0.300 o la 3.1). Si no sale dentro de la isla, igual aparece como un chip en la barra de estado y arriba en las notificaciones.",
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )

            SectionLabel("Ojitos sobre la cámara")
            SettingsGroup {
                SettingsRow(
                    "Dibujar los ojitos", icon = Ic.Phone,
                    subtitle = "Es un dibujo propio encima de la cámara, no la isla del sistema",
                    trailing = {
                        OcSwitch(eyes) { v ->
                            eyes = v; AssistantPrefs.eyes = v
                            if (v) { if (AssistantService.running) IslandOverlay.show(ctx) }
                            else if (!preview) { IslandOverlay.hide() }
                        }
                    },
                )
                SettingsRow(
                    "Vista previa en vivo", icon = Ic.Phone,
                    subtitle = "Muestra los ojitos cambiando de cara mientras ajustas",
                    trailing = {
                        OcSwitch(preview) { want ->
                            if (want) { if (IslandOverlay.previewOn(ctx)) preview = true else openOverlayPerm() }
                            else { IslandOverlay.previewOff(); preview = false }
                        }
                    },
                )
                SettingsRow(
                    "Alinear con la cámara", icon = Ic.Phone,
                    subtitle = "La isla se abre justo desde el hueco de la cámara frontal",
                    trailing = { OcSwitch(camAuto) { camAuto = it; AssistantPrefs.auto = it; live() } },
                )
                if (camAuto) {
                    AsstSlider("Ajuste fino vertical", fy, -30..30, " dp") { fy = it; AssistantPrefs.fy = it; live() }
                    AsstSlider("Ajuste fino horizontal", fx, -60..60, " dp") { fx = it; AssistantPrefs.fx = it; live() }
                } else {
                    AsstSlider("Altura (distancia desde arriba)", y, 0..80, " dp") { y = it; AssistantPrefs.y = it; live() }
                    AsstSlider("Posición horizontal", x, -120..120, " dp") { x = it; AssistantPrefs.x = it; live() }
                }
                AsstSlider("Ancho", w, 80..320, " dp") { w = it; AssistantPrefs.w = it; live() }
                AsstSlider("Alto (largo)", h, 20..90, " dp") { h = it; AssistantPrefs.h = it; live() }
                AsstSlider("Tamaño de los ojos", eye, 50..180, " %") { eye = it; AssistantPrefs.eye = it; live() }
                AsstSlider("Grosor de las líneas", stroke, 50..220, " %") { stroke = it; AssistantPrefs.stroke = it; live() }
                AsstSlider("Separación entre ojos", spread, 20..95, " %") { spread = it; AssistantPrefs.spread = it; live() }
                SettingsRow("Restablecer ajustes de la isla", icon = Ic.Sliders, chevron = true, onClick = {
                    AssistantPrefs.resetIsland()
                    y = AssistantPrefs.y; x = AssistantPrefs.x; w = AssistantPrefs.w; h = AssistantPrefs.h
                    eye = AssistantPrefs.eye; stroke = AssistantPrefs.stroke; spread = AssistantPrefs.spread
                    camAuto = AssistantPrefs.auto; fx = AssistantPrefs.fx; fy = AssistantPrefs.fy
                    live()
                })
            }

            SectionLabel("Depuración inalámbrica")
            val dbgOn = remember(rev) { AdbWireless.wifiDebugOn(ctx) }
            val dbgPort = remember(rev) { AdbWireless.connectPort }
            SettingsGroup {
                SettingsRow(
                    "1. Depuración inalámbrica", icon = Ic.Terminal,
                    subtitle = when (dbgOn) {
                        true -> "Encendida en el teléfono ✓"
                        false -> "Apagada: enciéndela en Opciones de desarrollador"
                        null -> "No pude comprobarlo"
                    },
                )
                SettingsRow(
                    "2. Puerto de conexión", icon = Ic.Terminal,
                    subtitle = if (dbgPort != 0) "Detectado: $dbgPort ✓" else "Todavía no lo veo (¿Wi-Fi o depuración apagados?)",
                )
                SettingsRow(
                    "3. Conexión de adb", icon = Ic.Terminal,
                    subtitle = (if (adb.connected) "Conectada ✓ · " else "Sin conectar · ") + adb.text,
                )
                SettingsRow(
                    "Conectar", icon = Ic.Phone, chevron = true,
                    subtitle = "Te lleva a Opciones de desarrollador; el código lo escribes en la notificación",
                    onClick = { scope.launch { AdbWireless.begin(ctx) } },
                )
                SettingsRow(
                    "Conectar a mano (puerto)", icon = Ic.Terminal, chevron = true,
                    subtitle = "Después de vincular, escribe el puerto que sale en Depuración inalámbrica junto a la dirección IP",
                    onClick = { dialog = "port" },
                )
                SettingsRow("Probar conexión", icon = Ic.Terminal, chevron = true, onClick = { scope.launch { AdbWireless.connect() } })
                SettingsRow(
                    "Reconectar solo", icon = Ic.Shield,
                    subtitle = "Detecta el puerto nuevo cada vez que se reinicia",
                    trailing = { OcSwitch(auto) { auto = it; AssistantPrefs.adbAuto = it } },
                )
            }
            Txt(
                "El agente la usa con el comando phone, por ejemplo: phone shell input tap 500 900. Dile “usa el comando phone para controlar el teléfono”. En Xiaomi activa también Depuración USB (ajustes de seguridad) en Opciones de desarrollador.",
                Modifier.padding(20.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )
        }
    }

    when (dialog) {
        "wake" -> AsstTextDialog("Palabra de activación", wake, "oye destino") { r -> if (r != null) { AssistantPrefs.wake = r; wake = AssistantPrefs.wake }; dialog = null }
        "groq" -> AsstTextDialog("Clave de Groq", groq, "gsk_...") { r -> if (r != null) { AssistantPrefs.groq = r; groq = AssistantPrefs.groq }; dialog = null }
        "port" -> AsstTextDialog("Puerto de conexión", "", "ej. 38245") { r ->
            val p = r?.filter { it.isDigit() }?.toIntOrNull()
            if (p != null) AdbWireless.connectManualAsync(p)
            dialog = null
        }
    }
}

@Composable
private fun AsstSlider(title: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    val c = Oc.c
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Txt(title, size = 16.sp, color = c.text)
            Txt("$value$unit", size = 15.sp, color = c.textDim)
        }
        Slider(value = value.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = range.first.toFloat()..range.last.toFloat())
    }
}

@Composable
private fun AsstTextDialog(title: String, initial: String, hint: String, onDone: (String?) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = { OutlinedTextField(value = v, onValueChange = { v = it }, singleLine = true, placeholder = { Text(hint) }) },
        confirmButton = { TextButton(onClick = { onDone(v.trim()) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancelar") } },
    )
}

/** Panel en vivo: si el asistente corre, si te oye, que entendio y que fallo. Va aparte para que solo se redibuje el. */
@Composable
private fun AssistantLiveStatus(running: Boolean) {
    val c = Oc.c
    val st by AssistantStatus.info.collectAsState()
    val rt by Graph.runtime.state.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    val soundText = if (st.soundAt == 0L) "Todavía no capto nada" else {
        val sec = ((now - st.soundAt) / 1000).coerceAtLeast(0)
        if (sec < 2) "Ahora mismo" else "Hace $sec s"
    }
    val server = if (Graph.devices.isRemote) "Usando una computadora conectada" else when (val r = rt) {
        is RuntimeState.Running -> "Encendido ✓ (v${r.version})"
        RuntimeState.Starting -> "Arrancando..."
        RuntimeState.Stopped -> "Apagado: enciéndelo desde la pantalla de inicio"
        RuntimeState.NotInstalled -> "Sin instalar"
        is RuntimeState.Installing -> "Instalando..."
        is RuntimeState.InstallFailed -> "Falló la instalación: " + r.message.take(80)
        is RuntimeState.Crashed -> "Se cayó: " + r.message.take(80)
    }
    SettingsGroup {
        SettingsRow("Asistente", icon = Ic.Waveform, subtitle = if (running) st.stage else "Apagado. Enciéndelo en “Activar asistente”")
        if (running) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                Txt("Micrófono: habla y la barra debe moverse", size = 14.sp, color = c.textDim)
                Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(c.surfaceHigh)) {
                    Box(Modifier.fillMaxWidth(st.mic.coerceIn(0.02f, 1f)).height(10.dp).background(if (st.mic > 0.05f) c.ok else c.textDim))
                }
            }
            SettingsRow("Último sonido que oí", icon = Ic.Waveform, subtitle = soundText)
            SettingsRow(
                "Palabra de activación", icon = Ic.Sliders,
                subtitle = "La oí ${st.wakeCount} " + (if (st.wakeCount == 1) "vez" else "veces") +
                    (if (st.heard.isNotBlank()) ". Última frase: “" + st.heard.take(60) + "”" else ""),
            )
        }
        SettingsRow("Servidor de Destino (el agente)", icon = Ic.Terminal, subtitle = server)
        SettingsRow("Último problema", icon = Ic.Shield, subtitle = st.error.ifBlank { "Ninguno ✓" })
    }
}
