package app.ocmobile.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocmobile.api.Part
import app.ocmobile.api.arr
import app.ocmobile.api.long
import app.ocmobile.api.obj
import app.ocmobile.api.str
import app.ocmobile.ui.components.CodeBlock
import app.ocmobile.ui.components.DiffView
import app.ocmobile.ui.components.Ico
import app.ocmobile.ui.components.ImageThumb
import app.ocmobile.ui.components.InfinityLoader
import app.ocmobile.ui.components.OcSheet
import app.ocmobile.ui.components.Spinner
import app.ocmobile.ui.components.Txt
import app.ocmobile.ui.theme.Ic
import app.ocmobile.ui.theme.Oc
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * El trabajo del agente, estilo Destiny:
 *  - afuera, en el chat: una sola línea limpia con el infinito (∞) que dice lo que está haciendo
 *    ("Ejecutando un comando ›"); lo que el agente va diciendo se ve como texto normal del chat.
 *  - al tocarla: hoja «Resumen» con la línea de tiempo (lo que dijo y cada paso).
 *  - al tocar un paso: su detalle, «Solicitud» y «Respuesta» (aquí sí está el código).
 * El código nunca se muestra afuera.
 */

@Composable
internal fun StepsTimeline(parts: List<Part>, running: Boolean, onImage: (String) -> Unit, all: List<Part> = parts) {
    val c = Oc.c
    var sheet by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Part?>(null) }
    // como en la app de Claude: la línea dice en qué tarea va (la última), no «Pensando»
    val shown = parts.lastOrNull { isWorkItem(it) && it.isLive() } ?: parts.lastOrNull { isWorkItem(it) }
    val label = if (shown != null) stepTitle(shown) else app.ocmobile.data.I18n.t("Working")

    Row(
        Modifier.heightIn(min = 48.dp).clip(Oc.round(10.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Summary") { sheet = true }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InfinityLoader(width = 30.dp, color = c.text, animate = running)
        Spacer(Modifier.width(12.dp))
        // mientras trabaja el texto «respira» suavemente
        val alpha = if (running) {
            val t = rememberInfiniteTransition(label = "pulse")
            val a by t.animateFloat(0.5f, 0.9f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "pulseA")
            a
        } else 0.72f
        AnimatedContent(label, label = "sum", modifier = Modifier.weight(1f, fill = false), transitionSpec = {
            (fadeIn(tween(96)) + androidx.compose.animation.slideInVertically(tween(120)) { it / 2 }) togetherWith
                (fadeOut(tween(60)) + androidx.compose.animation.slideOutVertically(tween(84)) { -it / 2 })
        }) { t -> Text(t, color = c.text.copy(alpha = alpha), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.width(6.dp))
        Ico(Ic.ChevronRight, tint = c.text.copy(alpha = 0.72f), size = 18.dp)
    }

    if (sheet) {
        val d = detail
        OcSheet(
            onDismiss = { sheet = false; detail = null },
            title = if (d == null) "Summary" else stepTitle(d),
            onBack = if (d == null) null else ({ detail = null }),
            skipHalf = false,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                if (d == null) SummaryList(all) { detail = it } else StepDetail(d, onImage)
            }
        }
    }
}

internal fun Part.statusOf(): String =
    if (type == "reasoning") (if (raw.obj("time")?.long("end") != null) "completed" else "running")
    else raw.obj("state")?.str("status") ?: "pending"

private val EDITS = setOf("edit", "multiedit", "patch", "apply_patch")

private fun Part.isLive(): Boolean = type != "text" && statusOf().let { it == "running" || it == "pending" }

/** Lo que aparece en la línea de tiempo: lo que dijo el agente y cada paso (pensar o usar una herramienta). */
private fun isWorkItem(p: Part): Boolean = when (p.type) {
    "text", "reasoning" -> p.text.isNotBlank()
    "tool" -> p.raw.str("tool") !in setOf("question", "todowrite", "todoread", "remember")
    else -> false
}

private fun fileOf(p: Part): String? = p.raw.obj("state")?.obj("input")?.firstStr("filePath", "path")?.substringAfterLast('/')

/** Primera línea de un texto, sin los ** de los títulos. */
private fun firstLine(t: String): String =
    t.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().removePrefix("**").removeSuffix("**").trim().take(90)

/**
 * Título de un paso como lo muestra Claude: la tarea que el agente describió («Listar contenido de los zips»),
 * o la primera línea de lo que pensó o dijo. Sin descripción, cae en el nombre corto de siempre.
 */
internal fun stepTitle(p: Part): String {
    val tr = app.ocmobile.data.I18n
    return when (p.type) {
        "text" -> firstLine(p.text).ifBlank { tr.t("Message") }
        "reasoning" -> firstLine(p.text).ifBlank { tr.t(stepLabel(p)) }
        else -> p.raw.obj("state")?.obj("input")?.firstStr("description")?.let { firstLine(it) }?.takeIf { it.isNotBlank() } ?: tr.t(stepLabel(p))
    }
}

/** Lo que dijo o pensó, en una sola frase corrida para la hoja. */
private fun sayingOf(p: Part): String =
    p.text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").replace("**", "").take(220)

/** Nombre corto de un paso, en inglés (la capa de traducción lo pasa a español). Sin código. */
internal fun stepLabel(p: Part): String {
    if (p.type == "text") return "Message"
    val live = p.isLive()
    if (p.type == "reasoning") return if (live) "Thinking" else "Thought"
    val name = p.raw.str("tool").orEmpty()
    val input = p.raw.obj("state")?.obj("input")
    return when {
        name == "bash" -> if (live) "Running a command" else "Ran a command"
        name in EDITS -> (if (live) "Editing " else "Edited ") + (fileOf(p) ?: toolSummary(input))
        name == "write" -> (if (live) "Writing " else "Wrote ") + fileOf(p).orEmpty()
        name == "read" -> (if (live) "Reading " else "Read ") + fileOf(p).orEmpty()
        name in setOf("grep", "glob", "list", "codesearch") -> (if (live) "Searching" else "Searched " + toolSummary(input).take(60))
        name.startsWith("web") -> "Opened " + (input?.firstStr("url")?.substringAfter("://")?.substringBefore('/') ?: toolSummary(input))
        name == "task" -> "Helper: " + input?.firstStr("description").orEmpty()
        else -> name.replaceFirstChar { it.uppercase() } + toolSummary(input).let { if (it.isBlank()) "" else " $it" }
    }
}

/**
 * «Resumen», como en Claude: una línea de tiempo vertical. Lo que se pensó o dijo es un punto con su texto
 * completo; cada herramienta es un cuadrito con su icono y la tarea en negrita.
 */
@Composable
private fun SummaryList(all: List<Part>, onOpen: (Part) -> Unit) {
    val c = Oc.c
    val items = all.filter { isWorkItem(it) }
    items.forEachIndexed { i, p ->
        key(p.id.ifEmpty { "i$i" }) {
            val first = i == 0
            val last = i == items.lastIndex
            val live = p.isLive()
            val bad = p.type == "tool" && p.statusOf() == "error"
            val isTool = p.type == "tool"
            val text = if (isTool) stepTitle(p) else sayingOf(p)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable { onOpen(p) }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(40.dp).fillMaxHeight()) {
                    if (items.size > 1) Box(
                        Modifier.align(if (first) Alignment.BottomCenter else if (last) Alignment.TopCenter else Alignment.Center)
                            .width(1.dp).fillMaxHeight(if (first || last) 0.5f else 1f).background(c.border),
                    )
                    if (isTool) Box(
                        Modifier.align(Alignment.Center).size(28.dp).clip(Oc.round(8.dp)).background(c.bg).border(1.dp, c.border, Oc.round(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Ico(toolIcon(p.raw.str("tool").orEmpty()), tint = c.text, size = 16.dp) }
                    else Box(Modifier.align(Alignment.Center).size(9.dp).clip(CircleShape).background(c.textDim))
                }
                Row(Modifier.weight(1f).padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text, color = c.text, fontSize = 17.sp, lineHeight = 24.sp,
                        fontWeight = if (isTool) FontWeight.Medium else FontWeight.Normal,
                        maxLines = if (isTool) 2 else 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    if (live) { Spinner(12.dp, color = c.accent, stroke = 1.5.dp); Spacer(Modifier.width(8.dp)) }
                    if (bad) { Ico(Ic.Warning, tint = c.danger, size = 14.dp); Spacer(Modifier.width(8.dp)) }
                    if (isTool) { Ico(Ic.ChevronRight, tint = c.textDim, size = 16.dp); Spacer(Modifier.width(4.dp)) }
                }
            }
        }
    }
}

/** Detalle de un paso: «Solicitud» (lo que pidió) y «Respuesta» (lo que devolvió). Aquí sí está el código. */
@Composable
private fun StepDetail(p: Part, onImage: (String) -> Unit) {
    val c = Oc.c
    val name = p.raw.str("tool").orEmpty()
    val st = p.raw.obj("state")
    val input = st?.obj("input")
    val live = p.isLive()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p.type == "text" || p.type == "reasoning") {
            Txt(p.text.trim(), size = 15.sp, color = c.text, lineHeight = 22.sp, raw = true)
            return@Column
        }
        Txt("Request", size = 16.sp, color = c.textDim)
        when {
            name == "bash" -> CodeBlock(input?.firstStr("command").orEmpty().take(20000), "shell")
            name in EDITS -> st?.obj("metadata")?.str("diff")?.takeIf { it.isNotBlank() }?.let { DiffView(it, fileOf(p)) }
                ?: OutputBox(requestText(input))
            name == "write" -> CodeBlock(input?.str("content").orEmpty().take(20000), input?.str("filePath")?.substringAfterLast('.').orEmpty(), file = input?.str("filePath"))
            else -> OutputBox(requestText(input))
        }
        Txt("Response", size = 16.sp, color = c.textDim)
        val out = (st?.str("error") ?: st?.obj("metadata")?.str("output") ?: st?.str("output")).orEmpty().trimEnd().takeUnless { it == "(no output)" }.orEmpty()
        OutputBox(out, live = live, bad = p.statusOf() == "error")
        st?.arr("attachments")?.forEach { a ->
            val o = a as? JsonObject ?: return@forEach
            if (o.str("mime")?.startsWith("image/") == true) o.str("url")?.let { u -> ImageThumb(u, 200.dp, { onImage(u) }) }
        }
    }
}

/** Lo que se le pidió a una herramienta, una línea por dato: «clave  valor». */
private fun requestText(input: JsonObject?): String =
    input?.entries?.joinToString("\n") { (k, v) -> "$k  " + ((v as? JsonPrimitive)?.content ?: v.toString()) }.orEmpty().take(6000)

/**
 * Salida con marco: se desplaza sola (hasta ~14 líneas de alto). Mientras el comando corre se queda
 * en las últimas líneas y el cursor parpadea.
 */
@Composable
private fun OutputBox(text: String, live: Boolean = false, bad: Boolean = false) {
    val c = Oc.c
    val v = rememberScrollState()
    val shown = remember(text) { text.take(20_000).let { if (text.length > 20_000) "$it\n… (${text.length - 20_000} more chars)" else it } }
    LaunchedEffect(shown, live) { if (live) v.animateScrollTo(v.maxValue) }
    Box(
        Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(Oc.round(10.dp)).border(1.dp, c.border, Oc.round(10.dp)).background(c.bg)
            .verticalScroll(v).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column {
            if (shown.isNotEmpty()) Text(shown, color = if (bad) c.danger else c.text, fontFamily = Oc.mono, fontSize = 12.sp, lineHeight = 17.sp, softWrap = false)
            if (live) Cursor()
        }
    }
}

@Composable
private fun Cursor() {
    val c = Oc.c
    val t = rememberInfiniteTransition(label = "cursor")
    val blink by t.animateFloat(1f, 0f, infiniteRepeatable(tween(530, easing = LinearEasing), RepeatMode.Reverse), label = "blink")
    Box(Modifier.padding(top = 2.dp).size(width = 7.dp, height = 13.dp).background(c.text.copy(alpha = if (blink > 0.5f) 0.85f else 0f)))
}
