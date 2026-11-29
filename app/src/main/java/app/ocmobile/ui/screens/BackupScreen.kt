package app.ocmobile.ui.screens

import app.ocmobile.ui.theme.screenBackdrop
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.Graph
import app.ocmobile.data.Backup
import app.ocmobile.data.GitBackup
import app.ocmobile.ui.components.OcTextField
import app.ocmobile.ui.Nav
import app.ocmobile.ui.components.IconBtn
import app.ocmobile.ui.components.OcDialog
import app.ocmobile.ui.components.SectionLabel
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.Spinner
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.Oc
import kotlinx.coroutines.launch

/** Backup and moving to another build or phone. */
@Composable
fun BackupScreen(nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Backup.state.collectAsState()
    var pending by remember { mutableStateOf<android.net.Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    val busy = st is Backup.State.Working
    var gitDialog by remember { mutableStateOf<String?>(null) }
    var pw1 by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var pwErr by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().screenBackdrop("BackupScreen1")) {
        TopBar("Backup & move", left = { IconBtn(Ic.Back, { if (!busy) nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "One file with everything: chats, sign-ins, memory, skills, projects, GitHub and your settings. Restore it on another phone or after reinstalling.",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 14.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp,
            )
            SettingsGroup {
                SettingsRow("Back up everything", subtitle = "Saved to Downloads/OpenCode", icon = Ic.Download,
                    onClick = { if (!busy && !Graph.devices.isRemote) scope.launch { Backup.export(ctx) } })
                SettingsRow("Restore from a backup", subtitle = "Replaces what is here now", icon = Ic.Undo,
                    onClick = { if (!busy) picker.launch(arrayOf("*/*")) })
            }
            SectionLabel("GitHub (cifrado)")
            SettingsGroup {
                SettingsRow("Subir respaldo a GitHub", subtitle = "Repositorio privado, cifrado con tu contraseña", icon = Ic.GitHub,
                    onClick = { if (!busy && !Graph.devices.isRemote) gitDialog = "up" })
                SettingsRow("Restaurar desde GitHub", subtitle = "Reemplaza lo que hay aquí", icon = Ic.Undo,
                    onClick = { if (!busy && !Graph.devices.isRemote) gitDialog = "down" })
            }
            if (Graph.devices.isRemote) Txt("Backups cover the server on this phone. Switch to it first.", Modifier.padding(20.dp), size = 14.sp, color = c.textDim)
            when (val s = st) {
                is Backup.State.Working -> Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(18.dp); Spacer(Modifier.width(12.dp)); Txt(s.step + "…", size = 15.sp)
                }
                is Backup.State.Saved -> {
                    SectionLabel("Done")
                    Txt("${s.where} · ${"%.1f".format(java.util.Locale.US, s.bytes / 1048576.0)} MB", Modifier.padding(horizontal = 20.dp), size = 15.sp, family = Oc.mono)
                    Spacer(Modifier.height(6.dp))
                    Txt("Keep it private: it holds your sign-ins.", Modifier.padding(horizontal = 20.dp), size = 14.sp, color = c.textDim)
                }
                is Backup.State.Restored -> Txt("Restored. Restarting…", Modifier.padding(20.dp), size = 15.sp)
                is Backup.State.Failed -> Txt(s.message, Modifier.padding(20.dp), size = 14.sp, color = c.danger, lineHeight = 19.sp)
                else -> {}
            }
        }
    }
    gitDialog?.let { mode ->
        val up = mode == "up"
        OcDialog(
            if (up) "Subir respaldo a GitHub" else "Restaurar desde GitHub",
            { gitDialog = null; pw1 = ""; pw2 = ""; pwErr = null },
            confirmText = if (up) "Subir" else "Restaurar", danger = !up,
            onConfirm = {
                if (pw1.length < 8) pwErr = "Usa al menos 8 caracteres."
                else if (up && pw1 != pw2) pwErr = "Las contraseñas no coinciden."
                else {
                    val p = pw1
                    gitDialog = null; pw1 = ""; pw2 = ""; pwErr = null
                    scope.launch { if (up) GitBackup.upload(ctx, p) else GitBackup.restore(ctx, p) }
                }
            },
        ) {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                Txt(
                    if (up) "Todo se cifra con esta contraseña antes de subirse a un repositorio privado. Si la olvidas, no se puede recuperar. El servidor se detiene unos segundos."
                    else "Escribe la contraseña que usaste al subir el respaldo. Chats, memoria y ajustes de aquí serán reemplazados y la app se reiniciará.",
                    size = 15.sp, color = c.textDim, lineHeight = 21.sp, raw = true,
                )
                OcTextField(pw1, { pw1 = it; pwErr = null }, placeholder = "Contraseña de respaldo", password = true)
                if (up) OcTextField(pw2, { pw2 = it; pwErr = null }, placeholder = "Repite la contraseña", password = true)
                pwErr?.let { Txt(it, size = 14.sp, color = c.danger, raw = true) }
            }
        }
    }
    pending?.let { uri ->
        OcDialog("Restore this backup?", { pending = null }, confirmText = "Restore", danger = true, onConfirm = {
            pending = null; scope.launch { Backup.restore(ctx, uri) }
        }) { Txt("Chats, memory, skills and settings from the file replace the ones here. The app restarts when it is done.", size = 15.sp, color = c.textDim, lineHeight = 21.sp) }
    }
}
