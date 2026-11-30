package app.ocmobile.ui.screens

import app.ocmobile.ui.theme.screenBackdrop
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.ocmobile.Graph
import app.ocmobile.runtime.RuntimeState
import app.ocmobile.ui.Nav
import app.ocmobile.ui.Route
import app.ocmobile.ui.components.ChoiceRow
import app.ocmobile.ui.components.Chip
import app.ocmobile.ui.components.Ico
import app.ocmobile.ui.components.IconBtn
import app.ocmobile.ui.components.ModelSheet
import app.ocmobile.ui.components.OcSwitch
import app.ocmobile.ui.components.OcTextField
import app.ocmobile.ui.components.OcDialog
import app.ocmobile.ui.components.Pill
import app.ocmobile.ui.components.SectionLabel
import app.ocmobile.ui.components.SettingsGroup
import app.ocmobile.ui.components.SettingsRow
import app.ocmobile.ui.components.TopBar
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.AppIcons
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.Oc

@Composable
fun ChoiceDialog(title: String, options: List<Triple<String, String, ImageVector?>>, selected: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Oc.c
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.clip(Oc.round(32.dp)).background(c.bg).border(1.dp, c.border, Oc.round(32.dp)).heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Txt(title, Modifier.padding(start = 24.dp, top = 16.dp, bottom = 10.dp), size = 22.sp)
            options.forEach { (k, l, ic) -> ChoiceRow(l, k == selected, { onSelect(k); onDismiss() }, icon = ic) }
        }
    }
}

@Composable
fun SettingsScreen(nav: Nav, onMenu: () -> Unit) {
    val c = Oc.c
    val prefs = Graph.prefs
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val rt by Graph.runtime.state.collectAsState()
    val providers by Graph.catalog.providers.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    var modelSheet by remember { mutableStateOf(false) }
    var iconSheet by remember { mutableStateOf(false) }
    val hasGo = providers.any { it.id == "opencode-go" }
    val modelLabel = Graph.catalog.selectedLabel()
    val serverText = when (rt) {
        is RuntimeState.Running -> "Running · OpenCode ${(rt as RuntimeState.Running).version}"
        is RuntimeState.Starting -> "Starting…"
        is RuntimeState.Crashed -> "Crashed"
        else -> "Stopped"
    }

    Column(Modifier.fillMaxSize().screenBackdrop("SettingsScreen1")) {
        TopBar("Settings", left = { app.ocmobile.ui.components.MenuBtn(onMenu) }, right = { IconBtn(Ic.Info, { nav.push(Route.About) }) }, serif = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            // Account card (in Messenger, a profile like in Telegram)
            if (Oc.look.id == "messenger") Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(96.dp) { nav.push(Route.Profile) }
                Spacer(Modifier.height(12.dp))
                Txt(prefs.userName.ifBlank { "OpenCode" }, size = 22.sp, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Txt(if (hasGo) "OpenCode Go" else "free models", size = 14.sp, color = c.link, modifier = Modifier.padding(top = 2.dp))
            } else Row(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(Oc.round(22.dp)).border(1.dp, c.border, Oc.round(22.dp))
                    .clickable { nav.push(if (prefs.signedIn.isBlank()) Route.Login else Route.Providers) }.padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // the photo opens Profile, where it can be changed
                app.ocmobile.ui.screens.Avatar(48.dp) { nav.push(Route.Profile) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Txt(prefs.userName.ifBlank { "OpenCode" }, size = 19.sp)
                    Txt(
                        when (prefs.signedIn) { "github" -> "Signed in with GitHub"; "google" -> "Signed in with Google"; "email" -> "Signed in with email"; "key" -> "Using an API key"; else -> "Not signed in" },
                        size = 14.sp, color = c.textDim, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Box(Modifier.clip(Oc.pill).background(c.text).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Txt(if (hasGo) "Go" else "Free", size = 14.sp, color = c.bg)
                }
                Spacer(Modifier.width(10.dp)); Ico(Ic.ChevronRight, tint = c.textDim, size = 22.dp)
            }
            if (prefs.signedIn.isBlank()) {
                Column(Modifier.padding(16.dp).fillMaxWidth().clip(Oc.round(22.dp)).border(1.dp, c.border, Oc.round(22.dp)).padding(24.dp)) {
                    Txt("Sign in for more", size = 21.sp)
                    Txt("Free models share a limit per internet connection. Sign in with GitHub or Google for a free allowance of your own.", size = 17.sp, color = c.textDim, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
                    Pill("Sign in", { nav.push(Route.Login) })
                }
            } else if (!hasGo) {
                Column(Modifier.padding(16.dp).fillMaxWidth().clip(Oc.round(22.dp)).border(1.dp, c.border, Oc.round(22.dp)).padding(24.dp)) {
                    Txt("Want more models?", size = 21.sp)
                    Txt("Connect OpenCode Go, Zen or any other provider to unlock stronger models.", size = 17.sp, color = c.textDim, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
                    Pill("Connect", { nav.push(Route.Providers) })
                }
            } else Spacer(Modifier.height(16.dp))

            // Like in Claude: four short groups, the rest on nested screens.
            SettingsGroup {
                SettingsRow("Profile", icon = Ic.User, onClick = { nav.push(Route.Profile) })
                SettingsRow("Billing", icon = Ic.Dollar, onClick = { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://opencode.ai/console")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) })
                SettingsRow("Usage", icon = Ic.Chart, onClick = { nav.push(Route.Usage) })
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsRow("Capabilities", subtitle = listOfNotNull("Memory".takeIf { prefs.memoryEnabled }, modelLabel.takeIf { it.isNotBlank() }).joinToString(" · "), icon = Ic.Sliders, onClick = { nav.push(Route.Capabilities) })
                SettingsRow("OpenCode", subtitle = serverText, icon = Ic.Terminal, onClick = { nav.push(Route.OcSettings) })
                SettingsRow("Connectors", subtitle = "MCP servers", icon = Ic.Puzzle, onClick = { nav.push(Route.Connectors) })
                SettingsRow("GitHub", subtitle = if (app.ocmobile.data.GitHub.signedIn) "@" + prefs.githubLogin else "Let OpenCode work with your repos", icon = Ic.GitHub, onClick = { nav.push(Route.GitHub) })
                SettingsRow("Phone tools", subtitle = if (prefs.phoneTools) "OpenCode can act on this phone" else "Off", icon = Ic.Phone, onClick = { nav.push(Route.PhoneTools) })
                SettingsRow("Permissions", subtitle = mapOf("ask" to "Ask", "edits" to "Auto-edit", "auto" to "Auto")[prefs.permissionMode], icon = Ic.Shield, onClick = { nav.push(Route.PermissionsCfg) })
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsRow("Interface", subtitle = app.ocmobile.ui.theme.Looks.of(prefs.edition).title, icon = Ic.Palette, onClick = { nav.push(Route.Edition) })
                // the mascot tab: only in the cl0udly look
                SettingsRow("cl0udly", subtitle = "Mascot, outfits and games", icon = Ic.Cloud, onClick = { nav.push(Route.MascotSettings) })
                ColorModeCards()
                if (prefs.colorMode != "light") SettingsRow("AMOLED black", subtitle = "Pure black in the dark theme", icon = Ic.Moon, trailing = { OcSwitch(prefs.amoled) { prefs.amoled = it } })
                SettingsRow(
                    "Accent color", subtitle = app.ocmobile.ui.theme.ACCENTS.firstOrNull { it.first == prefs.accentColor }?.second ?: "Default",
                    icon = Ic.Palette, onClick = { dialog = "accent" },
                    trailing = { androidx.compose.foundation.layout.Box(Modifier.size(18.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent)) },
                )
                SettingsRow("Look and feel", subtitle = "Fonts, spacing, chat background, quick replies", icon = Ic.FontSize, onClick = { nav.push(Route.Appearance) })
                SettingsRow("Layout", subtitle = "Tabs, chat groups, the + menu, files under replies", icon = Ic.Expand, onClick = { nav.push(Route.Layout) })
                SettingsRow("Side menu", subtitle = "Sections and chats it shows", icon = Ic.Menu, onClick = { nav.push(Route.SideMenu) })
                SettingsRow("Voice", subtitle = app.ocmobile.data.Speech.label() + (if (app.ocmobile.data.FishTts.enabled) " · Fish Audio" else ""), icon = Ic.Waveform, onClick = { nav.push(Route.Voice) })
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsRow("Haptic feedback", icon = Ic.Vibrate, trailing = { OcSwitch(prefs.haptics) { prefs.haptics = it } })
                // the language opens in its own small window: three choices, the current one ticked
                var lang by remember { mutableStateOf(prefs.language) }
                var langOpen by remember { mutableStateOf(false) }
                val langName = mapOf("system" to "System", "es" to "Español", "ru" to "Русский", "en" to "English")
                SettingsRow("Language", icon = Ic.Globe, trailing = { Txt(langName[lang] ?: "System", size = 16.sp, color = c.textDim) }, chevron = true, onClick = { langOpen = true })
                if (langOpen) app.ocmobile.ui.components.PickerFrame("Language", { langOpen = false }, skipHalf = false) {
                    langName.forEach { (id, name) ->
                        app.ocmobile.ui.components.PickRow(name, { lang = id; prefs.language = id; app.ocmobile.data.I18n.lang = id; langOpen = false },
                            selected = lang == id, subtitle = if (id == "system") "Follows the phone's language" else null)
                    }
                    Txt("Language of the app's own words. The agent answers in the language you write to it.", Modifier.padding(horizontal = 24.dp, vertical = 16.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                }
                SettingsRow("Sounds", subtitle = "Sent, done, the mascot", icon = Ic.Volume, trailing = { OcSwitch(prefs.sounds) { prefs.sounds = it; if (it) app.ocmobile.data.Sounds.play(app.ocmobile.data.Sounds.S.Done) } })
                SettingsRow("Progress on lock screen", subtitle = "What the agent is doing, with Allow / Deny buttons", icon = Ic.ListCheck, trailing = { OcSwitch(prefs.liveNotify) { prefs.liveNotify = it } })
                SettingsRow("Cost before sending", subtitle = "A hint under the message field", icon = Ic.Dollar, trailing = { OcSwitch(prefs.costHint) { prefs.costHint = it } })
                SettingsRow("Notifications", icon = Ic.Bell, onClick = {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                })
                SettingsRow("App icon", subtitle = AppIcons.all.firstOrNull { it.id == prefs.appIcon }?.label, icon = Ic.Image, onClick = { iconSheet = true })
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsRow("Report a bug", subtitle = "Opens an issue on GitHub with the details filled in", icon = Ic.Warning, onClick = { dialog = "bug" })
            }
            if (prefs.signedIn.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                SettingsGroup {
                    SettingsRow("Log out", icon = Ic.External, titleColor = c.danger, onClick = {
                        scope.launch {
                            for (pid in listOf("opencode", "opencode-go", "github-copilot", "google", "groq", "openrouter")) runCatching { Graph.api.removeAuth(pid) }
                            runCatching { Graph.api.disposeAll() }
                            app.ocmobile.data.Vault.forgetAccount()
                            prefs.signedIn = ""; runCatching { Graph.catalog.refresh() }
                        }
                    })
                }
            }
        }
    }

    if (dialog == "bug") BugDialog { dialog = null }
    when (dialog) {
        "voice" -> ChoiceDialog("Speech language", app.ocmobile.data.Speech.languages.map { Triple(it.first, it.second, null) }, prefs.speechLang, { prefs.speechLang = it }) { dialog = null }
        "accent" -> ChoiceDialog("Accent color", app.ocmobile.ui.theme.ACCENTS.map { (hex, name) -> Triple(hex, name, null) }, prefs.accentColor, { prefs.accentColor = it }) { dialog = null }
        "color" -> ChoiceDialog("Color mode", listOf(Triple("system", "System", Ic.Phone), Triple("light", "Light", Ic.Sun), Triple("dark", "Dark", Ic.Moon)), prefs.colorMode, { prefs.colorMode = it }) { dialog = null }
        "font" -> ChoiceDialog("Font style", listOf(Triple("default", "Default (serif headings)", null), Triple("system", "System", Ic.Phone)), prefs.fontStyle, { prefs.fontStyle = it }) { dialog = null }
        "size" -> ChoiceDialog("Text size", listOf(Triple("small", "Small", null), Triple("medium", "Medium", null), Triple("large", "Large", null)), prefs.textSize, { prefs.textSize = it }) { dialog = null }
        "scale" -> ChoiceDialog("Display size", listOf(Triple("90", "Compact", null), Triple("100", "Default", null), Triple("110", "Large", null), Triple("120", "Extra large", null)), prefs.uiScale, { prefs.uiScale = it }) { dialog = null }
        "replyFont" -> ChoiceDialog("Reply font", listOf(Triple("", "The look's own", null), Triple("sans", "Sans", null), Triple("serif", "Serif", null), Triple("mono", "Monospace", null)), prefs.replyFont, { prefs.replyFont = it }) { dialog = null }
        "lines" -> ChoiceDialog("Line spacing", listOf(Triple("tight", "Tight", null), Triple("", "Normal", null), Triple("loose", "Loose", null)), prefs.lineSpacing, { prefs.lineSpacing = it }) { dialog = null }
        "density" -> ChoiceDialog("Space between messages", listOf(Triple("compact", "Compact", null), Triple("", "Normal", null), Triple("roomy", "Roomy", null)), prefs.chatDensity, { prefs.chatDensity = it }) { dialog = null }
        "dim" -> ChoiceDialog("How much it's covered", listOf("40", "55", "70", "85").map { Triple(it, "$it%", null) }, prefs.chatBgDim, { prefs.chatBgDim = it }) { dialog = null }
        "code" -> ChoiceDialog("Code font", listOf(Triple("mono", "Monospace", null), Triple("system", "System", null)), prefs.codeFont, { prefs.codeFont = it }) { dialog = null }
        "codeSize" -> ChoiceDialog("Code text size", CODE_SIZES.map { Triple(it.first, it.second, null) }, prefs.codeSize, { prefs.codeSize = it }) { dialog = null }
    }
    if (modelSheet) ModelSheet { modelSheet = false }
    if (iconSheet) IconPickerSheet { iconSheet = false }
}

/** "Capabilities": model, memory, agents, skills, what Claude keeps in the section of the same name. */
@Composable
fun CapabilitiesScreen(nav: Nav) {
    val c = Oc.c
    val prefs = Graph.prefs
    var modelSheet by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().screenBackdrop("SettingsScreen2")) {
        TopBar("Capabilities", left = { IconBtn(Ic.Back, { nav.pop() }) }, serif = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                SettingsRow("Model", subtitle = Graph.catalog.selectedLabel(), icon = Ic.Cpu, onClick = { modelSheet = true })
                SettingsRow("Models & small model", icon = Ic.Sparkle, onClick = { nav.push(Route.Models) })
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsRow("Memory", subtitle = if (prefs.memoryEnabled) "${app.ocmobile.data.Memory.shelves().size} shelves" else "Off", icon = Ic.Scroll, onClick = { nav.push(Route.Memory) })
                SettingsRow("Agents", subtitle = prefs.agent.replaceFirstChar { it.uppercase() }, icon = Ic.Bot, onClick = { nav.push(Route.Agents) })
                SettingsRow("Team", subtitle = when (prefs.teamMode) { "manual" -> "Your team · ${app.ocmobile.data.Team.members.size} helpers"; "auto" -> "Automatic · up to ${app.ocmobile.data.Team.max} helpers"; else -> "Off" }, icon = Ic.Users, onClick = { nav.push(Route.Team) })
                SettingsRow("Integrations", subtitle = "Telegram, Discord and other bots", icon = Ic.Bot, onClick = { nav.push(Route.Integrations) })
                SettingsRow("Mega search", subtitle = if (prefs.megaEnabled) "Beta · in the model menu" else "Beta · off", icon = Ic.Globe, onClick = { nav.push(Route.MegaSettings) })
                SettingsRow("Skills", subtitle = "${app.ocmobile.data.Skills.local().size} skills · type / in a chat", icon = Ic.Scroll, onClick = { nav.push(Route.Skills) })
            }
            // cl0udly: the empty space under the list gets a small cloud with a hint
            if (Oc.look.id == "cloud") Column(Modifier.fillMaxWidth().padding(top = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                app.ocmobile.ui.components.MiniCloudIcon(56.dp)
                Spacer(Modifier.height(14.dp))
                Txt("Start with Model: the rest can wait.", size = 15.sp, color = c.textDim)
            }
        }
    }
    if (modelSheet) ModelSheet { modelSheet = false }
}

/** "OpenCode": the server on the phone, providers, config, like the Claude Code section in Claude. */
@Composable
fun OcSettingsScreen(nav: Nav) {
    val c = Oc.c
    val rt by Graph.runtime.state.collectAsState()
    Column(Modifier.fillMaxSize().screenBackdrop("SettingsScreen3")) {
        TopBar("OpenCode", left = { IconBtn(Ic.Back, { nav.pop() }) }, serif = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                SettingsRow("Providers", subtitle = "Sign-ins and API keys", icon = Ic.Key, onClick = { nav.push(Route.Providers) })
                SettingsRow("Local server", subtitle = when (rt) {
                    is RuntimeState.Running -> "Running · OpenCode ${(rt as RuntimeState.Running).version}"
                    is RuntimeState.Starting -> "Starting…"; is RuntimeState.Crashed -> "Restarting…"; else -> "Stopped"
                }, icon = Ic.Server, onClick = { nav.push(Route.Server) })
                SettingsRow("Config (opencode.json)", icon = Ic.Code, onClick = { nav.push(Route.ConfigEditor) })
                SettingsRow("Backup & move", subtitle = "Everything in one file", icon = Ic.Archive, onClick = { nav.push(Route.Backup) })
            }
        }
    }
}

/** "Font style": font, text and interface size, code, one screen instead of five rows. */
@Composable
fun AppearanceScreen(nav: Nav) {
    val c = Oc.c
    val prefs = Graph.prefs
    var dialog by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().screenBackdrop("SettingsScreen4")) {
        TopBar("Look and feel", left = { IconBtn(Ic.Back, { nav.pop() }) }, serif = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                SettingsRow("Font", subtitle = if (prefs.fontStyle == "default") "Default (serif replies)" else "System", icon = Ic.FontSize, onClick = { dialog = "font" })
                SettingsRow("Text size", subtitle = prefs.textSize.replaceFirstChar { it.uppercase() }, icon = Ic.File, onClick = { dialog = "size" })
                SettingsRow("Display size", subtitle = when (prefs.uiScale) { "90" -> "Compact"; "110" -> "Large"; "120" -> "Extra large"; else -> "Default" }, icon = Ic.Expand, onClick = { dialog = "scale" })
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsRow("Code font", subtitle = if (prefs.codeFont == "mono") "Monospace" else "System", icon = Ic.Terminal, onClick = { dialog = "code" })
                SettingsRow("Wrap long lines", icon = Ic.Diff, trailing = { OcSwitch(prefs.wrapLines) { prefs.wrapLines = it } })
                SettingsRow("+ and − in changes", icon = Ic.Diff, trailing = { OcSwitch(prefs.diffSigns) { prefs.diffSigns = it } })
                SettingsRow("Code text size", subtitle = CODE_SIZES.first { it.first == prefs.codeSize }.second, icon = Ic.FontSize, onClick = { dialog = "codeSize" })
            }
            app.ocmobile.ui.components.SectionLabel("Replies")
            SettingsGroup {
                SettingsRow("Reply font", subtitle = mapOf("sans" to "Sans", "serif" to "Serif", "mono" to "Monospace")[prefs.replyFont] ?: "The look's own", icon = Ic.FontSize, onClick = { dialog = "replyFont" })
                SettingsRow("Line spacing", subtitle = mapOf("tight" to "Tight", "loose" to "Loose")[prefs.lineSpacing] ?: "Normal", icon = Ic.Menu, onClick = { dialog = "lines" })
                SettingsRow("Space between messages", subtitle = mapOf("compact" to "Compact", "roomy" to "Roomy")[prefs.chatDensity] ?: "Normal", icon = Ic.Expand, onClick = { dialog = "density" })
            }
            app.ocmobile.ui.components.SectionLabel("Chat background")
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) runCatching {
                    // a copy of our own: the picture may be gone from the gallery later
                    val f = java.io.File(ctx.filesDir, "chat_bg_${System.currentTimeMillis()}.img")
                    ctx.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
                    prefs.chatBackground.takeIf { it.isNotBlank() }?.let { java.io.File(it).delete() }
                    prefs.chatBackground = f.absolutePath
                }
            }
            SettingsGroup {
                SettingsRow(if (prefs.chatBackground.isBlank()) "Pick a picture" else "Change the picture", subtitle = "Shown behind the chat, covered so text stays readable", icon = Ic.Image, onClick = { pick.launch("image/*") })
                if (prefs.chatBackground.isNotBlank()) {
                    SettingsRow("How much it's covered", subtitle = prefs.chatBgDim + "%", icon = Ic.Moon, onClick = { dialog = "dim" })
                    SettingsRow("Remove the picture", icon = Ic.Trash, onClick = { java.io.File(prefs.chatBackground).delete(); prefs.chatBackground = "" })
                }
            }
            app.ocmobile.ui.components.SectionLabel("Quick replies")
            SettingsGroup {
                SettingsRow("Above the input", subtitle = "One tap sends a phrase you use often", icon = Ic.Chat, trailing = { OcSwitch(prefs.quickOn) { prefs.quickOn = it } })
            }
            if (prefs.quickOn) androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                app.ocmobile.ui.components.OcTextField(prefs.quickPhrases, { prefs.quickPhrases = it }, placeholder = "One per line", singleLine = false, minLines = 3)
            }
            app.ocmobile.ui.components.SectionLabel("Share the look")
            val clip = androidx.compose.ui.platform.LocalClipboardManager.current
            SettingsGroup {
                SettingsRow("Copy theme", subtitle = "Interface, colors, fonts and spacing as text to send", icon = Ic.Copy, onClick = {
                    clip.setText(androidx.compose.ui.text.AnnotatedString(app.ocmobile.data.ThemeShare.export())); app.ocmobile.ui.components.copiedNote()
                })
                SettingsRow("Paste theme", subtitle = "Apply a theme someone sent you", icon = Ic.Palette, onClick = {
                    val ok = app.ocmobile.data.ThemeShare.import(clip.getText()?.text.orEmpty())
                    Graph.chats.toasts.tryEmit(if (ok) "Theme applied" else "The clipboard has no cl0udly theme")
                })
            }
        }
    }
    when (dialog) {
        "font" -> ChoiceDialog("Font", listOf(Triple("default", "Default (serif replies)", null), Triple("system", "System", Ic.Phone)), prefs.fontStyle, { prefs.fontStyle = it }) { dialog = null }
        "size" -> ChoiceDialog("Text size", listOf(Triple("small", "Small", null), Triple("medium", "Medium", null), Triple("large", "Large", null)), prefs.textSize, { prefs.textSize = it }) { dialog = null }
        "scale" -> ChoiceDialog("Display size", listOf(Triple("90", "Compact", null), Triple("100", "Default", null), Triple("110", "Large", null), Triple("120", "Extra large", null)), prefs.uiScale, { prefs.uiScale = it }) { dialog = null }
        "code" -> ChoiceDialog("Code font", listOf(Triple("mono", "Monospace", null), Triple("system", "System", null)), prefs.codeFont, { prefs.codeFont = it }) { dialog = null }
        "codeSize" -> ChoiceDialog("Code text size", CODE_SIZES.map { Triple(it.first, it.second, null) }, prefs.codeSize, { prefs.codeSize = it }) { dialog = null }
    }
}

/** What happened: a couple of lines and, optionally, the tail of the server log; then GitHub opens. */
@Composable
private fun BugDialog(onDismiss: () -> Unit) {
    val c = Oc.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var what by remember { mutableStateOf("") }
    var withLog by remember { mutableStateOf(true) }
    OcDialog("Report a bug", onDismiss, confirmText = "Open GitHub", onConfirm = {
        app.ocmobile.data.BugReport.open(ctx, "Bug: " + what.trim().lineSequence().firstOrNull().orEmpty().take(70), what, withLog)
        onDismiss()
    }) {
        Column {
            Txt("What did you do, and what went wrong?", size = 15.sp, color = c.textDim)
            Spacer(Modifier.height(10.dp))
            OcTextField(what, { what = it }, Modifier.fillMaxWidth(), placeholder = "The chat froze after…", singleLine = false, minLines = 3)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt("Attach server log", size = 15.sp)
                    Txt("Last lines, passwords and keys removed", size = 13.sp, color = c.textDim)
                }
                OcSwitch(withLog) { withLog = it }
            }
            Spacer(Modifier.height(8.dp))
            Txt("You'll see everything on GitHub before you send it. Needs a GitHub account.", size = 13.sp, color = c.textDim, lineHeight = 18.sp)
        }
    }
}

/** The reading voices installed for the speech language: tap one to hear it, the tick marks the one in use. */
@Composable
fun VoicePickerDialog(onDismiss: () -> Unit) {
    val c = Oc.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = Graph.prefs
    var tts by remember { mutableStateOf<android.speech.tts.TextToSpeech?>(null) }
    var voices by remember { mutableStateOf<List<android.speech.tts.Voice>>(emptyList()) }
    var picked by remember { mutableStateOf(prefs.ttsVoice) }
    val sample = if (app.ocmobile.data.Speech.tag().startsWith("ru")) "Привет! Так я буду читать ответы вслух." else "Hi! This is how I'll read replies aloud."
    androidx.compose.runtime.DisposableEffect(Unit) {
        var t: android.speech.tts.TextToSpeech? = null
        t = android.speech.tts.TextToSpeech(ctx.applicationContext) { st ->
            if (st == android.speech.tts.TextToSpeech.SUCCESS) { tts = t; voices = app.ocmobile.data.Speech.voicesFor(t!!, app.ocmobile.data.Speech.ttsLocale(sample)) }
        }
        onDispose { t?.stop(); t?.shutdown() }
    }
    fun quality(v: android.speech.tts.Voice) = when {
        v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH -> "Natural"
        v.quality >= android.speech.tts.Voice.QUALITY_HIGH -> "Clear"
        else -> "Basic"
    } + if (v.isNetworkConnectionRequired) ", online" else ""
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.clip(Oc.round(32.dp)).background(c.bg).border(1.dp, c.border, Oc.round(32.dp)).heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Txt("Reading voice", Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp), size = 22.sp)
            Txt("Tap a voice to hear it.", Modifier.padding(start = 24.dp, bottom = 10.dp), size = 14.sp, color = c.textDim)
            ChoiceRow("The most natural one", picked.isBlank(), { picked = ""; prefs.ttsVoice = ""; tts?.let { app.ocmobile.data.Speech.applyVoice(it, sample); it.speak(sample, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "try") } })
            if (tts != null && voices.isEmpty()) Txt("No voices for this language. Install them in Android settings → Text-to-speech.", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), size = 14.sp, color = c.textDim)
            voices.forEachIndexed { i, v ->
                ChoiceRow("Voice ${i + 1}", picked == v.name, subtitle = quality(v), onClick = {
                    picked = v.name; prefs.ttsVoice = v.name
                    tts?.let { it.voice = v; it.setPitch(1f); it.speak(sample, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "try") }
                })
            }
        }
    }
}

/** Color mode as three small pictures of the app: light, dark and half of each for "system". */
@Composable
private fun ColorModeCards() {
    val c = Oc.c
    val prefs = Graph.prefs
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        listOf("light" to "Light", "dark" to "Dark", "system" to "System").forEach { (k, l) ->
            val on = prefs.colorMode == k
            Column(Modifier.weight(1f), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                val shape = Oc.round(14.dp)
                androidx.compose.foundation.layout.Box(
                    Modifier.fillMaxWidth().height(64.dp).clip(shape)
                        .border(if (on) 2.dp else 1.dp, if (on) c.text else c.border, shape)
                        .clickable { prefs.colorMode = k },
                ) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val light = androidx.compose.ui.graphics.Color(0xFFF6F5F2); val dark = androidx.compose.ui.graphics.Color(0xFF1B1B1D)
                        when (k) {
                            "light" -> drawRect(light)
                            "dark" -> drawRect(dark)
                            else -> {
                                drawRect(light)
                                val p = androidx.compose.ui.graphics.Path().apply { moveTo(size.width, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                                drawPath(p, dark)
                            }
                        }
                        // two lines of "text" and the input with its button
                        val ink = if (k == "light") androidx.compose.ui.graphics.Color(0x55000000) else androidx.compose.ui.graphics.Color(0x66FFFFFF)
                        val u = size.width / 10
                        drawRoundRect(ink, androidx.compose.ui.geometry.Offset(u, size.height * 0.2f), androidx.compose.ui.geometry.Size(u * 5, 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2f))
                        drawRoundRect(ink, androidx.compose.ui.geometry.Offset(u, size.height * 0.33f), androidx.compose.ui.geometry.Size(u * 3.5f, 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2f))
                        drawRoundRect(ink, androidx.compose.ui.geometry.Offset(u, size.height * 0.62f), androidx.compose.ui.geometry.Size(u * 8, size.height * 0.22f), androidx.compose.ui.geometry.CornerRadius(8f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        drawCircle(c.accent, size.height * 0.06f, androidx.compose.ui.geometry.Offset(u * 8.2f, size.height * 0.73f))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Txt(l, size = 14.sp, color = if (on) c.text else c.textDim)
            }
        }
    }
}
