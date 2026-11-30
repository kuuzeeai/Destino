package app.ocmobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.Graph
import app.ocmobile.data.FishTts
import app.ocmobile.ui.components.OcDialog
import app.ocmobile.ui.components.OcTextField
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Oc

/** Clave de API e ID de voz de Fish Audio para «Leer en voz alta». */
@Composable
fun FishDialog(onDismiss: () -> Unit) {
    val c = Oc.c
    val ctx = LocalContext.current
    val p = Graph.prefs
    var key by remember { mutableStateOf(p.fishKey) }
    var voice by remember { mutableStateOf(p.fishVoice) }
    var model by remember { mutableStateOf(p.fishModel) }
    OcDialog("Fish Audio", onDismiss, confirmText = "Guardar y probar", onConfirm = {
        p.fishKey = key.trim(); p.fishVoice = voice.trim(); p.fishModel = model.trim()
        onDismiss()
        if (FishTts.enabled) {
            FishTts.speak(ctx.applicationContext, "Hola, así sonaré al leer tus respuestas.", {}) { msg ->
                android.widget.Toast.makeText(ctx.applicationContext, app.ocmobile.data.I18n.t(msg), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt(
                "Con tu clave y el ID de una voz, Fish Audio puede leer respuestas y hablar en las llamadas (elige dónde con los interruptores de la pantalla Voice). Deja la clave o la voz vacías para volver a la voz del teléfono. Gasta créditos de Fish Audio, no tokens del modelo.",
                size = 14.sp, color = c.textDim, lineHeight = 20.sp, raw = true,
            )
            OcTextField(key, { key = it }, placeholder = "Clave de API", password = true)
            OcTextField(voice, { voice = it }, placeholder = "ID de la voz")
            OcTextField(model, { model = it }, placeholder = "Modelo (opcional, p. ej. s2.1-pro-free)")
        }
    }
}
