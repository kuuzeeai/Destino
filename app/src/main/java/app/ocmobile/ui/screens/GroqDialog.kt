package app.ocmobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.Graph
import app.ocmobile.ui.components.OcDialog
import app.ocmobile.ui.components.OcTextField
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Oc

/** Clave de API de Groq para entender tu voz en las llamadas. */
@Composable
fun GroqDialog(onDismiss: () -> Unit) {
    val p = Graph.prefs
    var key by remember { mutableStateOf(p.groqKey) }
    OcDialog("Groq", onDismiss, confirmText = "Guardar", onConfirm = { p.groqKey = key.trim(); onDismiss() }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("En las llamadas, tu voz se envía a Groq para convertirla en texto.", size = 14.sp, color = Oc.c.textDim, lineHeight = 20.sp, raw = true)
            OcTextField(key, { key = it }, placeholder = "Clave de API", password = true)
        }
    }
}
