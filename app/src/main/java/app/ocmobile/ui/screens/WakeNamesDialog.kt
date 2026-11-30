package app.ocmobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.Graph
import app.ocmobile.ui.components.OcDialog
import app.ocmobile.ui.components.OcTextField
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Oc

/** Los dos nombres a los que responde la activación por voz. */
@Composable
fun WakeNamesDialog(onDismiss: () -> Unit) {
    val p = Graph.prefs
    var one by remember { mutableStateOf(p.wakeName1) }
    var two by remember { mutableStateOf(p.wakeName2) }
    OcDialog("Nombres", onDismiss, confirmText = "Guardar", onConfirm = {
        p.wakeName1 = one.trim(); p.wakeName2 = two.trim()
        BubbleService.running?.rearm()
        onDismiss()
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("Di el nombre (o «Oye» y el nombre, si activas esa opción). Si uno no responde, escríbelo como una palabra parecida en español (Masha → macha).", size = 14.sp, color = Oc.c.textDim, lineHeight = 20.sp, raw = true)
            OcTextField(one, { one = it }, placeholder = "Primer nombre")
            OcTextField(two, { two = it }, placeholder = "Segundo nombre (opcional)")
        }
    }
}
