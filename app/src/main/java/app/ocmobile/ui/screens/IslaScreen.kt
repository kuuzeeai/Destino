package app.ocmobile.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.ocmobile.isla.Asistente
import app.ocmobile.isla.EscuchaService
import app.ocmobile.isla.IslaService
import app.ocmobile.ui.Nav
import app.ocmobile.ui.components.IconBtn
import app.ocmobile.ui.components.OcSwitch
import app.ocmobile.ui.components.OcTextField
import app.ocmobile.ui.components.SectionLabel
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.components.tap
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.Oc
import app.ocmobile.ui.theme.screenBackdrop
import kotlinx.coroutines.delay

private fun prefs(ctx: Context) = ctx.getSharedPreferences("isla", Context.MODE_PRIVATE)

/** La isla de Destino: ojos animados junto a la cámara y escucha por voz ("Destino, …") que habla con el agente. */
@Composable
fun IslaScreen(nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }

    var micOk by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val pedirMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micOk = it }

    var groq by remember { mutableStateOf(prefs(ctx).getString("groq", "") ?: "") }
    // los valores de tamaño se guardan al momento; "ver" fuerza el redibujo de los números
    var ver by remember { mutableIntStateOf(0) }

    @Suppress("UNUSED_VARIABLE") val leido = tick   // se relee cada medio segundo para mostrar el estado en vivo
    val isla = IslaService.activo != null
    val escuchando = EscuchaService.activo

    Column(Modifier.fillMaxSize().screenBackdrop("IslaScreen1")) {
        TopBar("Isla de Destino", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "Una isla con ojos junto a la cámara. Di «Destino» y lo que necesitas: el agente de esta app te responde en voz alta y la isla muestra si te escucha, piensa o habla.",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 14.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp,
            )
            SettingsGroup {
                SettingsRow(
                    "Isla en pantalla", icon = Ic.Phone, chevron = !isla,
                    subtitle = if (isla) "Activa" else "Apagada. Toca para activarla en Accesibilidad",
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                )
                if (!micOk) SettingsRow("Permitir el micrófono", subtitle = "Hace falta para oír «Destino»", icon = Ic.Mic, chevron = true,
                    onClick = { pedirMic.launch(Manifest.permission.RECORD_AUDIO) })
                SettingsRow(
                    "Escuchar «Destino»", icon = Ic.Mic,
                    subtitle = if (escuchando) EscuchaService.oido.take(110) else "Apagado",
                    trailing = {
                        OcSwitch(escuchando) { on ->
                            if (on) {
                                if (!micOk) pedirMic.launch(Manifest.permission.RECORD_AUDIO)
                                else ContextCompat.startForegroundService(ctx, Intent(ctx, EscuchaService::class.java))
                            } else ctx.stopService(Intent(ctx, EscuchaService::class.java))
                        }
                    },
                )
            }
            if (!isla) Txt(
                "En Android 13 o más, si no te deja activarla: Ajustes → Apps → Destino → ⋮ → «Permitir ajustes restringidos», y vuelve a Accesibilidad.",
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )

            if (escuchando && EscuchaService.respuesta.isNotBlank()) {
                SectionLabel("Última respuesta")
                Txt(EscuchaService.respuesta.take(400), Modifier.padding(horizontal = 20.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp)
            }

            SectionLabel("Tamaño y posición")
            SettingsGroup {
                Paso("Ancho", "ancho", 120, 70, 260, 10, ver) { ver++ }
                Paso("Alto", "alto", 32, 20, 60, 2, ver) { ver++ }
                Paso("Arriba o abajo", "y", 6, 0, 60, 2, ver) { ver++ }
                Paso("A los lados", "x", 0, -150, 150, 5, ver) { ver++ }
            }
            Txt(
                "Ajusta hasta que cubra el recorte de la cámara.",
                Modifier.padding(horizontal = 20.dp, vertical = 10.dp), size = 13.sp, color = c.textDim,
            )

            SectionLabel("Voz a texto")
            Txt(
                "Sin clave, tu voz se entiende en el teléfono, sin internet pero con más errores. Con una clave gratuita de Groq entiende mucho mejor.",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )
            Box(Modifier.padding(horizontal = 16.dp)) {
                OcTextField(groq, { groq = it.trim(); prefs(ctx).edit().putString("groq", groq).apply() }, placeholder = "Clave de Groq (opcional)", password = true, mono = true)
            }

            SectionLabel("Conversación")
            SettingsGroup {
                SettingsRow(
                    "Empezar una conversación nueva", icon = Ic.Plus, chevron = true,
                    subtitle = "Lo que digas se guarda en un chat de Destino",
                    onClick = { Asistente.olvidar(ctx) },
                )
            }
            Txt(
                "La voz de respuesta es la de Ajustes → Voz: con Fish Audio si lo tienes activado para llamadas, si no la voz de Android.",
                Modifier.padding(20.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )
        }
    }
}

/** Un valor numérico con botones − y +; se guarda al tocar y la isla se redibuja al instante. */
@Composable
private fun Paso(titulo: String, clave: String, def: Int, min: Int, max: Int, paso: Int, @Suppress("UNUSED_PARAMETER") ver: Int, cambio: () -> Unit) {
    val ctx = LocalContext.current
    val valor = prefs(ctx).getInt(clave, def)
    fun poner(v: Int) {
        prefs(ctx).edit().putInt(clave, v.coerceIn(min, max)).apply()
        IslaService.activo?.ajustar()
        cambio()
    }
    SettingsRow(titulo, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Boton("−") { poner(valor - paso) }
            Txt("$valor", Modifier.width(52.dp), size = 16.sp, align = androidx.compose.ui.text.style.TextAlign.Center)
            Boton("+") { poner(valor + paso) }
        }
    })
}

@Composable
private fun Boton(texto: String, onClick: () -> Unit) {
    val c = Oc.c
    Box(Modifier.size(40.dp).clip(CircleShape).background(c.surfaceHigh).tap(onClick = onClick), contentAlignment = Alignment.Center) {
        Txt(texto, size = 22.sp)
    }
}
