package app.ocmobile.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.assistant.AdbWireless
import app.ocmobile.assistant.AssistantPrefs
import app.ocmobile.assistant.AssistantService
import app.ocmobile.assistant.IslandOverlay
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

    var on by remember { mutableStateOf(AssistantService.running) }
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
    val adb by AdbWireless.state.collectAsState()

    DisposableEffect(Unit) {
        AdbWireless.start(ctx)
        onDispose { AdbWireless.stop(); IslandOverlay.previewOff() }
    }

    val micOk = remember(rev) { ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val overlayOk = remember(rev) { Settings.canDrawOverlays(ctx) }
    val battOk = remember(rev) { runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(false) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { rev++ }
    fun openOverlayPerm() { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))) }
    fun live() { IslandOverlay.refresh() }

    Column(Modifier.fillMaxSize().screenBackdrop("AssistantScreen1")) {
        TopBar("Asistente", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {

            SectionLabel("Voz")
            SettingsGroup {
                SettingsRow(
                    "Activar asistente", icon = Ic.Waveform,
                    subtitle = if (on) "Escuchando: di “$wake”" else "Apagado",
                    trailing = {
                        OcSwitch(on) { want ->
                            if (want) {
                                if (!micOk) askMic.launch(Manifest.permission.RECORD_AUDIO)
                                else { ctx.startForegroundService(Intent(ctx, AssistantService::class.java)); on = true }
                            } else { ctx.stopService(Intent(ctx, AssistantService::class.java)); on = false }
                        }
                    },
                )
                SettingsRow("Palabra de activación", subtitle = wake, icon = Ic.Sliders, chevron = true, onClick = { dialog = "wake" })
                SettingsRow(
                    "Clave de Groq", icon = Ic.Terminal, chevron = true, onClick = { dialog = "groq" },
                    subtitle = if (groq.isBlank()) "Sin clave: solo voz sin internet" else "Guardada · voz a texto con Whisper",
                )
            }

            SectionLabel("Permisos")
            SettingsGroup {
                SettingsRow("Micrófono", subtitle = if (micOk) "Listo" else "Toca para permitir", icon = Ic.Shield, chevron = !micOk, onClick = { if (!micOk) askMic.launch(Manifest.permission.RECORD_AUDIO) })
                SettingsRow("Mostrar sobre otras apps", subtitle = if (overlayOk) "Listo" else "Toca para permitir (los ojitos)", icon = Ic.Shield, chevron = !overlayOk, onClick = { if (!overlayOk) openOverlayPerm() })
                SettingsRow("Sin ahorro de batería", subtitle = if (battOk) "Listo" else "Toca para permitir (que no se duerma)", icon = Ic.Shield, chevron = !battOk, onClick = {
                    if (!battOk) runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))) }
                })
            }

            SectionLabel("Isla dinámica")
            SettingsGroup {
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
                AsstSlider("Altura (distancia desde arriba)", y, 0..80, " dp") { y = it; AssistantPrefs.y = it; live() }
                AsstSlider("Posición horizontal", x, -120..120, " dp") { x = it; AssistantPrefs.x = it; live() }
                AsstSlider("Ancho", w, 80..320, " dp") { w = it; AssistantPrefs.w = it; live() }
                AsstSlider("Alto (largo)", h, 20..90, " dp") { h = it; AssistantPrefs.h = it; live() }
                AsstSlider("Tamaño de los ojos", eye, 50..180, " %") { eye = it; AssistantPrefs.eye = it; live() }
                AsstSlider("Grosor de las líneas", stroke, 50..220, " %") { stroke = it; AssistantPrefs.stroke = it; live() }
                AsstSlider("Separación entre ojos", spread, 20..95, " %") { spread = it; AssistantPrefs.spread = it; live() }
                SettingsRow("Restablecer ajustes de la isla", icon = Ic.Sliders, chevron = true, onClick = {
                    AssistantPrefs.resetIsland()
                    y = AssistantPrefs.y; x = AssistantPrefs.x; w = AssistantPrefs.w; h = AssistantPrefs.h
                    eye = AssistantPrefs.eye; stroke = AssistantPrefs.stroke; spread = AssistantPrefs.spread
                    live()
                })
            }

            SectionLabel("Depuración inalámbrica")
            SettingsGroup {
                SettingsRow("Estado", subtitle = adb.text, icon = Ic.Terminal)
                SettingsRow(
                    "Conectar", icon = Ic.Phone, chevron = true,
                    subtitle = "Te lleva a Opciones de desarrollador; el código lo escribes en la notificación",
                    onClick = { scope.launch { AdbWireless.begin(ctx) } },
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
