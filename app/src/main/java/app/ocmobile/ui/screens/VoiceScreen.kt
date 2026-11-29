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
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.screenBackdrop

/** Todo lo de la voz en un solo lugar: idioma, voz de lectura del teléfono y Fish Audio. */
@Composable
fun VoiceScreen(nav: Nav) {
    val prefs = Graph.prefs
    var dialog by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().screenBackdrop("VoiceScreen1")) {
        TopBar("Voice", left = { IconBtn(Ic.Back, { nav.pop() }) }, serif = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                SettingsRow("Speech language", subtitle = Speech.label(), icon = Ic.Waveform, onClick = { dialog = "lang" })
                SettingsRow("Reading voice", subtitle = if (prefs.ttsVoice.isBlank()) "The most natural one" else "Picked by you", icon = Ic.Volume, onClick = { dialog = "ttsVoice" })
                SettingsRow("Fish Audio", subtitle = if (FishTts.enabled) "Voz propia activa" else "Desactivado", icon = Ic.Volume, onClick = { dialog = "fish" })
            }
        }
    }
    when (dialog) {
        "lang" -> ChoiceDialog("Speech language", Speech.languages.map { Triple(it.first, it.second, null) }, prefs.speechLang, { prefs.speechLang = it }) { dialog = null }
        "ttsVoice" -> VoicePickerDialog { dialog = null }
        "fish" -> FishDialog { dialog = null }
    }
}
