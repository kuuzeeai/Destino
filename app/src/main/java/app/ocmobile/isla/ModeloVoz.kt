package app.ocmobile.isla

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Modelo de voz en español de Vosk (el que oye la palabra «Destino»). Pesa unos 40 MB, así que no va
 * dentro del APK: se baja una sola vez la primera vez que se activa la escucha y queda en el teléfono.
 */
object ModeloVoz {
    private const val ZIP_URL = "https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip"
    private const val RAIZ = "vosk-model-small-es-0.42/"

    fun carpeta(ctx: Context) = File(ctx.filesDir, "model-es")
    private fun marca(ctx: Context) = File(ctx.filesDir, "model-es.ok")

    fun listo(ctx: Context) = marca(ctx).exists() && carpeta(ctx).isDirectory

    /** Devuelve la carpeta del modelo; si falta, lo descarga. Bloquea: llamar desde un hilo. */
    fun asegurar(ctx: Context, aviso: (String) -> Unit): File {
        val dir = carpeta(ctx)
        if (listo(ctx)) return dir
        marca(ctx).delete()
        dir.deleteRecursively()

        val zip = File(ctx.cacheDir, "vosk-es.zip")
        aviso("Descargando el modelo de voz…")
        val con = URL(ZIP_URL).openConnection() as HttpURLConnection
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        try {
            if (con.responseCode !in 200..299) throw Exception("la descarga dio error ${con.responseCode}")
            val total = con.contentLengthLong
            con.inputStream.use { entrada ->
                zip.outputStream().use { salida ->
                    val buf = ByteArray(64 * 1024)
                    var leido = 0L
                    var ultimo = 0L
                    while (true) {
                        val n = entrada.read(buf)
                        if (n < 0) break
                        salida.write(buf, 0, n)
                        leido += n
                        if (leido - ultimo > 1_000_000) {
                            ultimo = leido
                            aviso("Descargando el modelo de voz… " +
                                if (total > 0) "${leido * 100 / total} %" else "${leido / 1_000_000} MB")
                        }
                    }
                }
            }
        } finally {
            con.disconnect()
        }

        aviso("Instalando el modelo de voz…")
        val tmp = File(ctx.filesDir, "model-es.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        val base = tmp.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val rel = e.name.removePrefix(RAIZ)
                if (rel.isNotEmpty()) {
                    val destino = File(tmp, rel)
                    if (!destino.canonicalPath.startsWith(base)) throw SecurityException("ruta no válida en el zip")
                    if (e.isDirectory) destino.mkdirs()
                    else {
                        destino.parentFile?.mkdirs()
                        destino.outputStream().use { z.copyTo(it) }
                    }
                }
                e = z.nextEntry
            }
        }
        zip.delete()
        if (!tmp.renameTo(dir)) throw Exception("no pude guardar el modelo")
        marca(ctx).createNewFile()
        return dir
    }
}
