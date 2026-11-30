package app.ocmobile.data

/**
 * Español. Los textos de la app están escritos en inglés; en español cada texto que pasa por [I18n.t]
 * se busca en i18n/es.tsv (inglés, tab, español). Las frases con números o nombres pasan por los patrones
 * de abajo. Un texto sin traducción se queda en inglés. Archivo propio del fork para no chocar con el original.
 */
object I18nEs {
    private val dict: Map<String, String> by lazy {
        runCatching { app.ocmobile.Graph.app.assets.open("i18n/es.tsv").bufferedReader().readLines() }.getOrDefault(emptyList()).mapNotNull { l ->
            val i = l.indexOf('\t'); if (i <= 0) null else l.substring(0, i) to l.substring(i + 1)
        }.toMap()
    }

    /** Saludos como «Hola, {name}.»: el nombre ya viene puesto, así que cada clave con {name} se vuelve un patrón. */
    private val nameRules: List<Pair<Regex, String>> by lazy {
        dict.filterKeys { it.contains("{name}") }.map { (k, v) ->
            val re = Regex("^" + k.split("{name}").joinToString("(.+?)") { Regex.escape(it) } + "$")
            re to v.replace("{name}", "$1")
        }
    }

    private val patterns = listOf(
        "Edited (.+) · \\+(\\d+) −(\\d+)" to "Editado $1 · +$2 −$3",
        "Read (.+)" to "Leyó $1", "Edited (.+)" to "Editó $1", "Wrote (.+)" to "Escribió $1",
        "Searched for (.+)" to "Buscó $1", "Searched (.+)" to "Buscó $1", "Opened (.+)" to "Abrió $1",
        "Editing (.+)" to "Editando $1", "Writing (.+)" to "Escribiendo $1", "Rewrote (.+)" to "Reescribió $1",
        "Created (.+)" to "Creó $1", "Helper: (.+)" to "Ayudante: $1", "Subtask: (.+)" to "Subtarea: $1",
        "Imported (\\d+) notes into memory" to "Se añadieron $1 notas a la memoria", "Saved to (.+)" to "Guardado en $1",
        "Couldn't import: (.+)" to "No se pudo importar: $1", "Couldn't save: (.+)" to "No se pudo guardar: $1",
        "Updated to v(.+)" to "Actualizado a v$1", "(.+) is out" to "Ya salió $1",
        "(\\d+) helpers" to "$1 ayudantes", "(\\d+) on" to "$1 activados", "(\\d+) facts on (\\d+) shelves" to "$1 datos en $2 estantes",
        "level (\\d+)  ·  best (\\d+)" to "nivel $1  ·  récord $2", "best (\\d+)(.*)" to "récord $1$2", "rally (\\d+)" to "rally $1",
        "Working on (\\d+) chats?" to "Trabajando en $1 chats", "Yes! (\\d+) in a row" to "¡Sí! $1 seguidos",
        "Oops\\. That was (\\d+)\\. Tap to try again\\." to "Ups. Era $1. Toca para intentarlo de nuevo.",
        "(\\d+) min" to "$1 min", "(\\d+) hr (\\d+) min" to "$1 h $2 min", "(\\d+) d (\\d+) hr" to "$1 d $2 h",
        "(\\d+) minutes? ago" to "hace $1 min", "(\\d+) hours? ago" to "hace $1 h", "(\\d+) days ago" to "hace $1 días",
        "Last time (.+) ago" to "Última vez hace $1",
        "Go on with (.+)" to "Continuar en $1", "Continue with (.+)" to "Continuar con $1",
        "Version (.+)" to "Versión $1", "OpenCode (\\S+) is kept" to "Se conserva OpenCode $1", "OpenCode updated to (.+)" to "OpenCode actualizado a $1",
        "Downloading OpenCode (\\S+)…" to "Descargando OpenCode $1…", "OpenCode (\\S+) is waiting for the chats to finish" to "OpenCode $1 espera a que terminen los chats",
        "Testing OpenCode (\\S+)…" to "Probando OpenCode $1…", "Switching to OpenCode (\\S+)…" to "Cambiando a OpenCode $1…", "Going back to OpenCode (\\S+)…" to "Volviendo a OpenCode $1…",
        "OpenCode (\\S+) stays off: (.+)" to "OpenCode $1 sigue desactivado: $2",
        "OpenCode (\\S+) did not start, back on the previous one: (.+)" to "OpenCode $1 no se inició; se volvió a la anterior: $2",
        "Could not update OpenCode: (.+)" to "No se pudo actualizar OpenCode: $1", "Could not go back: (.+)" to "No se pudo volver: $1",
        "it reports version (.+)" to "informa la versión $1", "its API changed \\(the app speaks OpenCode (.+)\\)" to "su API cambió (la app funciona con OpenCode $1)",
        "the server did not answer(.*)" to "el servidor no respondió$1",
        "(\\d+)% of the 5-hour limit is used\\. Free models keep working when it runs out\\." to "Se usó el $1 % del límite de 5 horas. Los modelos gratuitos siguen funcionando cuando se agote.",
        "(\\d+)% of the weekly limit is used\\. Free models keep working when it runs out\\." to "Se usó el $1 % del límite semanal. Los modelos gratuitos siguen funcionando cuando se agote.",
        "(\\d+)% of the monthly limit is used\\. Free models keep working when it runs out\\." to "Se usó el $1 % del límite mensual. Los modelos gratuitos siguen funcionando cuando se agote.",
        "Today (.+)" to "Hoy $1", "14 days (.+)" to "14 días $1", "Last 14 days (.+)" to "Últimos 14 días $1",
        "Reconnecting to (.+)" to "Reconectando con $1", "Preview (.+)" to "Vista previa de $1", "Ask (.+) for help\\?" to "¿Pedirle ayuda a $1?",
        "(\\s*)(\\d+)s · stop to interrupt" to "$1$2 s · toca para interrumpir",
        "Team · (\\d+) working of (\\d+)" to "Equipo · $1 trabajando de $2", "Team · (\\d+) done" to "Equipo · $1 listos",
        "Can't open (.+)" to "No se puede abrir $1", "This PDF can't be opened: (.+)" to "Este PDF no se puede abrir: $1",
        "(\\d+) pages" to "$1 páginas", "Downloading… (\\d+)%" to "Descargando… $1 %",
        "No skill named /(.+)" to "No hay ninguna habilidad llamada /$1", "(\\d+) lines" to "$1 líneas", "Show all (\\d+) lines" to "Mostrar las $1 líneas",
        "Live · reloaded (\\d+)×" to "En vivo · recargado $1×", "The last (\\d+)" to "Los últimos $1",
        "Allow (.+)\\?" to "¿Permitir $1?", "Add a fact to (.+)" to "Añadir un dato a $1",
        "(\\d+) models" to "$1 modelos", "(\\d+) shelf" to "$1 estante", "(\\d+) shelves" to "$1 estantes",
        "(.+) models · pay as you go" to "$1 modelos · pago por uso", "(.+) models · with the Go plan" to "$1 modelos · con el plan Go",
        "Plus (\\d+) more files in (.+)" to "Y $1 archivos más en $2",
        "Petted (\\d+) time" to "Acariciada $1 vez", "Petted (\\d+) times" to "Acariciada $1 veces", "(\\d+) pets?" to "$1 caricias",
        "Sign in with (.+) in your browser" to "Inicia sesión con $1 en tu navegador", "Open (.+) again" to "Abrir $1 otra vez",
        "(.+) connected" to "$1 conectado", "(.+) asks" to "$1 pregunta", "Reply to (.+)" to "Responder a $1",
        "Your team · (\\d+) helpers" to "Tu equipo · $1 ayudantes", "Automatic · up to (\\d+) helpers" to "Automático · hasta $1 ayudantes",
        "(\\d+) skills · type / in a chat" to "$1 habilidades · escribe / en un chat", "Voice (\\d+)" to "Voz $1",
        "You — (.+)" to "Tú — $1", "You: (.+)" to "Tú: $1", "YOU · (.*)" to "TÚ · $1",
        "(\\d+) session" to "$1 sesión", "(\\d+) sessions" to "$1 sesiones",
        "Interrupted: (.+)" to "Interrumpido: $1", "Next attempt in (.+)" to "Próximo intento en $1",
        "Reading (.+)" to "Leyendo $1", "Run: (.+)" to "Ejecutar: $1", "Edit (.+)" to "Editar $1", "Open (.+)" to "Abrir $1",
        "Work outside the project: (.+)" to "Trabajo fuera del proyecto: $1",
        "(.+) · (\\d+) replies · (.+) tokens" to "$1 · $2 respuestas · $3 tokens", "(.+) · 1 reply · (.+) tokens" to "$1 · 1 respuesta · $2 tokens",
        "Tracked from (\\d+) repl(?:y|ies) on this device\\. Totals for the last 30 days: (.+)\\." to "Registrado a partir de $1 respuestas en este dispositivo. Totales de los últimos 30 días: $2.",
        "Starting server…" to "Iniciando el servidor…",
        "Connect to (.+)" to "Conectar con $1",
        "Connected to (.+)" to "Conectado a $1",
        "Reconnecting to (.+)" to "Reconectando con $1",
        "Preview (.+)" to "Vista previa de $1",
        "Ask (.+) for help\\?" to "¿Pedir ayuda a $1?",
        "Open (.+) again" to "Abrir $1 de nuevo",
        "Speech recognition stopped \\(error (.+)\\)" to "El reconocimiento de voz se detuvo (error $1)",
        "Team · (\\d+) working of (\\d+)" to "Equipo · $1 de $2 trabajando",
        "Team · (\\d+) done" to "Equipo · $1 terminaron",
        "Team · (\\d+) working" to "Equipo · $1 trabajando",
        "The computer sent nothing for (.+)" to "El computador no envió nada de $1",
        "Can't open (.+)" to "No se puede abrir $1",
        "This PDF can't be opened: (.+)" to "No se puede abrir este PDF: $1",
        "Page (\\d+)" to "Página $1",
        "Downloading… (\\d+)%" to "Descargando… $1%",
        "Downloading (\\d+)%" to "Descargando $1%",
        "Hi, (.+)\\." to "Hola, $1.",
        "Plan usage limits · (.+)" to "Límites de uso del plan · $1",
        "No app can open (.+)" to "Ninguna app puede abrir $1",
        "Could not save (.+)" to "No se pudo guardar $1",
        "Can't play (.+)" to "No se puede reproducir $1",
        "No skill named /(.+)" to "No hay ninguna habilidad llamada /$1",
        "Show all (\\d+) lines" to "Ver las $1 líneas",
        "Live · reloaded (\\d+)×" to "En vivo · recargado $1×",
        "The last (\\d+)" to "Los últimos $1",
        "Allow (.+)\\?" to "¿Permitir $1?",
        "Project notes · (\\d+)" to "Notas del proyecto · $1",
        "Add a fact to (.+)" to "Agregar un dato a $1",
        "Today (.+)" to "Hoy $1",
        "Tracked from (.+)" to "Registrado desde $1",
        "Disconnect (.+)\\?" to "¿Desconectar $1?",
        "Create a skill: (.+)" to "Crear una habilidad: $1",
        "Saved /(.+)" to "Se guardó /$1",
        "Delete /(.+)\\?" to "¿Borrar /$1?",
        "Plus (\\d+) more files in (.+)" to "Y $1 archivos más en $2",
        "Running · OpenCode (.+)" to "En ejecución · OpenCode $1",
        "Sign in with (.+) in your browser" to "Inicia sesión con $1 en tu navegador",
        "File not found: (.+)" to "No se encontró el archivo: $1",
        "Reply to (.+)" to "Responder a $1",
        "Undo changes to (.+)\\?" to "¿Deshacer los cambios de $1?",
        "Your team · (\\d+) helpers" to "Tu equipo · $1 ayudantes",
        "Automatic · up to (\\d+) helpers" to "Automático · hasta $1 ayudantes",
        "Voice (\\d+)" to "Voz $1",
        "Use the (.+) icon" to "Usar el icono de $1",
        "Setting up OpenCode · (.+)" to "Preparando OpenCode · $1",
        "Can't reach (.+)\\. Check that it is on and that opencode serve is running\\." to "No se puede conectar con $1. Revisa que esté encendido y que opencode serve esté en ejecución.",
        "Petted (\\d+) times?" to "Caricias: $1",
    ).map { (a, b) -> Regex("^$a$") to b }

    private val days = mapOf("Mon" to "lun", "Tue" to "mar", "Wed" to "mié", "Thu" to "jue", "Fri" to "vie", "Sat" to "sáb", "Sun" to "dom")
    private val reWorking = Regex("^OpenCode is (.+)…$")
    private val reResetsDay = Regex("^Resets (Mon|Tue|Wed|Thu|Fri|Sat|Sun) (.+)$")
    private val reResetsAt = Regex("^Resets at (.+)$")
    private val reFailed = Regex(" · (\\d+) failed$")

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > 3000
    }

    /** [s] en español. */
    fun t(s: String): String {
        if (s.length < 2) return s
        dict[s]?.let { return it }
        synchronized(cache) { cache[s]?.let { return it } }
        val out = if (s.contains('\n')) s.split('\n').joinToString("\n") { line(it) } else line(s)
        synchronized(cache) { cache[s] = out }
        return out
    }

    private fun line(s: String): String {
        if (s.length < 2) return s
        dict[s]?.let { return it }
        for ((re, to) in nameRules) { if (re.matches(s)) return re.replace(s, to) }
        custom(s)?.let { return it }
        for ((re, to) in patterns) { if (re.matches(s)) return re.replace(s, to) }
        summary(s)?.let { return it }
        return s
    }

    private fun custom(s: String): String? {
        reWorking.matchEntire(s)?.let { return "OpenCode está " + line(it.groupValues[1]) + "…" }
        reResetsDay.matchEntire(s)?.let { return "Se restablece el " + (days[it.groupValues[1]] ?: it.groupValues[1]) + " " + it.groupValues[2] }
        reResetsAt.matchEntire(s)?.let { return "Se restablece a las " + it.groupValues[1] }
        if (s.startsWith("Frees up in ")) return "Se libera en " + s.removePrefix("Frees up in ").replace(" hr", " h")
        return null
    }

    /** «Thought, ran 2 commands, read a file · 1 failed»: el resumen de lo que hizo el agente. */
    private fun bit(b: String): String? {
        val l = b.lowercase()
        if (l == "thought") return "pensó"
        fun n(k: String, one: String, many: String, oneEs: String, manyEs: String): String? {
            if (!l.startsWith(k)) return null
            val rest = l.removePrefix(k)
            if (rest == one) return oneEs
            val m = Regex("^(\\d+) $many$").matchEntire(rest) ?: return null
            return manyEs.replace("#", m.groupValues[1])
        }
        return n("asked ", "a helper", "helpers", "consultó a un ayudante", "consultó a # ayudantes")
            ?: n("ran ", "a command", "commands", "ejecutó un comando", "ejecutó # comandos")
            ?: n("read ", "a file", "files", "leyó un archivo", "leyó # archivos")
            ?: n("edited ", "a file", "files", "editó un archivo", "editó # archivos")
            ?: n("searched ", "once", "times", "buscó una vez", "buscó # veces")
            ?: n("browsed ", "a page", "pages", "navegó por una página", "navegó por # páginas")
            ?: n("used ", "a tool", "tools", "usó una herramienta", "usó # herramientas")
    }

    private fun summary(s: String): String? {
        val fail = reFailed.find(s)
        val body = if (fail != null) s.removeSuffix(fail.value) else s
        val out = ArrayList<String>()
        for (p in body.split(", ")) out.add(bit(p) ?: return null)
        val joined = out.joinToString(", ").replaceFirstChar { it.uppercase() }
        return if (fail != null) joined + " · " + fail.groupValues[1] + " fallidos" else joined
    }
}
