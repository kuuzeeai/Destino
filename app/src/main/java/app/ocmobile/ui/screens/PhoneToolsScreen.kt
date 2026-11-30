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
        TopBar("Phone tools", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "OpenCode runs on this phone, so it can also act on it: remind you, set an alarm, read or fill the clipboard, take a photo, find where you are, put files into Downloads and show the sites it builds.",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 14.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp,
            )
            SettingsGroup {
                SettingsRow(
                    "Let OpenCode use this phone", icon = Ic.Phone,
                    subtitle = when {
                        Graph.devices.isRemote -> "Only for the server on this phone"
                        !prefs.phoneTools -> "Off"
                        status == "connected" -> "Connected · ${PhoneBridge.enabledTools().size} tools"
                        status == null -> "Starts with the server"
                        else -> "Status: $status"
                    },
                    trailing = { OcSwitch(prefs.phoneTools) { prefs.phoneTools = it; scope.launch { PhoneBridge.register(); rev++ } } },
                )
                SettingsRow(
                    "Screen control", icon = Ic.Phone, chevron = true,
                    subtitle = if (screenOn) "On · the agent can read the screen, tap, type and swipe" else "Off · turn it on in Android's Accessibility settings",
                    onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) },
                )
                SettingsRow(
                    "Wireless debugging", icon = Ic.Phone, chevron = true,
                    subtitle = if (prefs.adbPaired) adbStatus else "Not set up · tap to pair",
                    onClick = { WirelessAdb.onTap(ctx) },
                )
                if (prefs.adbPaired) SettingsRow(
                    "Pair again", icon = Ic.Phone, chevron = true,
                    subtitle = "Use a new code, for example on another phone or Wi-Fi",
                    onClick = { WirelessAdb.startPairing(ctx) },
                )
                SettingsRow("Action log", icon = Ic.Phone, chevron = true, subtitle = "What the agent did on the screen", onClick = { showLog = true })
                if (!located) SettingsRow("Allow location", subtitle = "Needed for the location tool", icon = Ic.Pin, chevron = true, onClick = {
                    askLocation.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                })
            }
            if (prefs.phoneTools) {
                SectionLabel("Tools")
                SettingsGroup {
                    PhoneBridge.all.forEach { t ->
                        SettingsRow(t.title, subtitle = t.desc.substringBefore(". ").removeSuffix("."), trailing = {
                            OcSwitch(t.name !in off) { on -> prefs.phoneToolsOff = (if (on) off - t.name else off + t.name).joinToString(",") }
                        })
                    }
                }
                Txt(
                    "Try: “remind me in 20 minutes to stretch”, “take a photo of the board and turn it into notes”, “save the report to Downloads”.\n\nCamera, alarm, clipboard and links work while the app is open: Android doesn't let apps do that from the background.",
                    Modifier.padding(20.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
                )
            }
        }
    }

    if (showLog) {
        val lines = remember { ActionLog.recent(40) }
        OcDialog("Action log", { showLog = false }, confirmText = "Clear", onConfirm = { ActionLog.clear(); showLog = false }, dismissText = "Close") {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Txt(
                    if (lines.isEmpty()) "Nothing yet." else lines.joinToString("\n"),
                    size = 12.sp, color = c.textDim, lineHeight = 17.sp, raw = true,
                )
            }
        }
    }
}
