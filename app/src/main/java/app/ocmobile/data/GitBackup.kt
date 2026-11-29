package app.ocmobile.data

import android.content.Context
import app.ocmobile.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Respaldo en un repositorio PRIVADO de GitHub (opencode-respaldo), cifrado con una contraseña del usuario
 * (AES-256 con openssl, dentro de Ubuntu). Es el mismo archivo que «Respaldar todo»; cada subida reemplaza
 * la anterior (un solo commit), así el repositorio no crece. La contraseña no se guarda: vive un momento
 * en un archivo temporal que se borra al terminar.
 */
object GitBackup {
    private const val REPO = "opencode-respaldo"
    private const val PW = "/tmp/ocm-pw"
    private const val WORK = "/tmp/ocm-gb"
    private const val TMPF = "/tmp/ocmobile-backup.tgz"

    /** En los scripts, § hace de signo de dólar de bash (en Kotlin el dólar se interpolaría). */
    private fun sh(s: String) = s.replace('§', '$')

    private val UP = sh("""
        set -e
        gh auth status >/dev/null 2>&1 || exit 2
        gh auth setup-git >/dev/null 2>&1 || true
        U=§(gh api user -q .login)
        gh repo view "§U/$REPO" >/dev/null 2>&1 || gh repo create "§U/$REPO" --private -d "Respaldo cifrado de OpenCode mobile (no borrar)" >/dev/null
        rm -rf $WORK; mkdir -p $WORK; cd $WORK
        openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass file:$PW -in $TMPF -out respaldo.tgz.enc
        [ "§(stat -c%s respaldo.tgz.enc)" -lt 95000000 ] || exit 3
        echo "Respaldo cifrado de OpenCode mobile. Sin la contraseña no se puede abrir." > LEEME.txt
        git init -q -b main
        git add -A
        git -c user.name=respaldo -c user.email=respaldo@localhost commit -qm "respaldo §(date -u +%Y-%m-%d_%H%M)"
        git push -f -q "https://github.com/§U/$REPO.git" main
    """.trimIndent())

    private val DOWN = sh("""
        set -e
        gh auth status >/dev/null 2>&1 || exit 2
        gh auth setup-git >/dev/null 2>&1 || true
        U=§(gh api user -q .login)
        rm -rf $WORK
        git clone -q --depth 1 "https://github.com/§U/$REPO.git" $WORK || exit 5
        openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:$PW -in $WORK/respaldo.tgz.enc -out $TMPF || exit 4
        tar -tzf $TMPF >/dev/null 2>&1 || exit 4
    """.trimIndent())

    private fun msg(rc: Int, tail: String) = when (rc) {
        2 -> "Primero inicia sesión en GitHub desde la app."
        3 -> "El respaldo pesa más de 95 MB y GitHub no lo acepta."
        4 -> "Contraseña incorrecta."
        5 -> "No pude bajar el repositorio «opencode-respaldo»: no existe en tu cuenta o no hay internet."
        else -> "Falló (código $rc): $tail"
    }

    private suspend fun run(script: String) {
        val log = StringBuilder()
        val rc = Graph.runtime.runGuest(listOf("/bin/bash", "-lc", script), timeoutSec = 1800) { log.appendLine(it) }
        if (rc != 0) throw IllegalStateException(msg(rc, log.lines().filter { it.isNotBlank() }.takeLast(3).joinToString(" ")))
    }

    private fun cleanup() {
        runCatching { Graph.paths.host(PW).delete() }
        runCatching { Graph.paths.host(WORK).deleteRecursively() }
        runCatching { Graph.paths.host(TMPF).delete() }
    }

    private fun writePassword(password: String) {
        Graph.paths.host(PW).apply { parentFile?.mkdirs(); writeText(password); setReadable(false, false); setReadable(true, true) }
    }

    suspend fun upload(ctx: Context, password: String) = withContext(Dispatchers.IO) {
        try {
            require(Graph.paths.rootfsReady) { "Primero prepara el entorno." }
            writePassword(password)
            val packed = Backup.packToTmp(ctx)
            val size = packed.length()
            Backup.state.value = Backup.State.Working("Cifrando y subiendo a GitHub")
            run(UP)
            Backup.state.value = Backup.State.Saved("GitHub: $REPO (privado)", size)
        } catch (e: Exception) {
            Backup.state.value = Backup.State.Failed(e.message ?: "Falló la subida")
        } finally {
            cleanup()
        }
    }

    suspend fun restore(ctx: Context, password: String) = withContext(Dispatchers.IO) {
        try {
            require(Graph.paths.rootfsReady) { "Primero prepara el entorno y luego restaura." }
            writePassword(password)
            Backup.state.value = Backup.State.Working("Bajando de GitHub y descifrando")
            run(DOWN)
            // restoreFromTmp reinicia la app y el finally no llega a correr: se borran ya la contraseña y la copia bajada
            runCatching { Graph.paths.host(PW).delete() }
            runCatching { Graph.paths.host(WORK).deleteRecursively() }
            Backup.restoreFromTmp(ctx)
        } catch (e: Exception) {
            Backup.state.value = Backup.State.Failed(e.message ?: "Falló la restauración")
        } finally {
            cleanup()
        }
    }
}
