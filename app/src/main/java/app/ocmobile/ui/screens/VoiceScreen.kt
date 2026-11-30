package app.ocmobile.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ocmobile.Graph
import app.ocmobile.data.FishTts
import app.ocmobile.data.Speech
import app.ocmobile.ui.Nav
import app.ocmobile.ui.components.IconBtn
import app.ocmobile.ui.components.OcSwitch
import app.ocmobile.ui.components.SectionLabel
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.screenBackdrop

/** Todo lo de la voz en un solo lugar: idioma, voz de lectura del teléfono y Fish Audio. */
@Composable
fun VoiceScreen(nav: Nav) {
    val prefs = Graph.prefs
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().screenBackdrop("VoiceScreen1")) {
        TopBar("Voice", left = { IconBtn(Ic.Back, { nav.pop() }) }, serif = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                SettingsRow("Speech language", subtitle = Speech.label(), icon = Ic.Waveform, onClick = { dialog = "lang" })
                SettingsRow("Reading voice", subtitle = if (prefs.ttsVoice.isBlank()) "The most natural one" else "Picked by you", icon = Ic.Volume, onClick = { dialog = "ttsVoice" })
            }
            SectionLabel("Micrófono")
            SettingsGroup {
                SettingsRow("Sensibilidad", subtitle = when (prefs.micSens) { "1" -> "Normal"; "3" -> "Máxima: oye más lejos, capta más ruido"; else -> "Alta" }, icon = Ic.Mic, onClick = { dialog = "mic" })
            }
            SectionLabel("Activación")
            SettingsGroup {
                SettingsRow("Nombres", subtitle = app.ocmobile.data.Wake.phrases().joinToString(" · "), icon = Ic.Key, onClick = { dialog = "names" })
                SettingsRow("Pedir «Oye»", subtitle = "Apagado: basta con decir el nombre", icon = Ic.Waveform, trailing = {
                    OcSwitch(prefs.wakeOye) { prefs.wakeOye = it; BubbleService.running?.rearm() }
                })
                SettingsRow("Activar por voz", subtitle = "La primera vez descarga unos 40 MB", icon = Ic.Waveform, trailing = {
                    OcSwitch(prefs.wakeWord) { on ->
                        val mic = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (!on) {
                            prefs.wakeWord = false
                            ctx.stopService(android.content.Intent(ctx, BubbleService::class.java))
                        } else if (!mic) {
                            android.widget.Toast.makeText(ctx, "Abre una llamada y permite el micrófono", android.widget.Toast.LENGTH_LONG).show()
                        } else if (!android.provider.Settings.canDrawOverlays(ctx)) {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)))
                        } else {
                            prefs.wakeWord = true
                            prefs.wakeReady = false
                            BubbleService.wake(ctx.applicationContext)
                        }
                    }
                })
            }
            SectionLabel("Groq")
            SettingsGroup {
                SettingsRow("Clave de Groq", subtitle = if (prefs.groqKey.isNotBlank()) "Lista" else "Sin configurar", icon = Ic.Key, onClick = { dialog = "groq" })
            }
            SectionLabel("Fish Audio")
            SettingsGroup {
                SettingsRow("Clave y voz", subtitle = if (FishTts.enabled) "Lista" else "Sin configurar", icon = Ic.Key, onClick = { dialog = "fish" })
                SettingsRow("Leer respuestas", subtitle = "Botón de leer en voz alta", icon = Ic.Volume, trailing = { OcSwitch(prefs.fishRead) { prefs.fishRead = it } })
                SettingsRow("Llamadas", subtitle = "Modo de voz", icon = Ic.Waveform, trailing = { OcSwitch(prefs.fishCall) { prefs.fishCall = it } })
            }
        }
    }
    when (dialog) {
        "lang" -> ChoiceDialog("Speech language", Speech.languages.map { Triple(it.first, it.second, null) }, prefs.speechLang, { prefs.speechLang = it }) { dialog = null }
        "ttsVoice" -> VoicePickerDialog { dialog = null }
        "fish" -> FishDialog { dialog = null }
        "groq" -> GroqDialog { dialog = null }
        "names" -> WakeNamesDialog { dialog = null }
        "mic" -> ChoiceDialog("Sensibilidad", listOf(Triple("1", "Normal", null), Triple("2", "Alta", null), Triple("3", "Máxima", null)), prefs.micSens, { prefs.micSens = it }) { dialog = null }
    }
}
