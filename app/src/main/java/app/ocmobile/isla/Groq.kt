package app.ocmobile.isla

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Groq {
    private val clave = Regex("^[\\s\\p{P}]*(oye[\\s\\p{P}]+)?(destino|destiny)\\b[\\s\\p{P}]*", RegexOption.IGNORE_CASE)

    /** Quita "Destino" / "Oye Destino" del inicio del texto. */
    fun quitarClave(texto: String): String {
        var t = texto.trim()
        while (true) {
            val m = clave.find(t) ?: break
            if (m.value.isEmpty()) break
            t = t.substring(m.value.length)
        }
        return t.trim()
    }

    fun wav(audio: ShortArray): ByteArray {
        val datos = audio.size * 2
        val b = ByteBuffer.allocate(44 + datos).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + datos).put("WAVEfmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
        b.putShort(2).putShort(16).put("data".toByteArray()).putInt(datos)
        audio.forEach { b.putShort(it) }
        return b.array()
    }

    fun transcribir(clave: String, wav: ByteArray): String {
        val borde = "----destiny" + System.currentTimeMillis()
        val con = URL("https://api.groq.com/openai/v1/audio/transcriptions")
            .openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.connectTimeout = 5000
        con.readTimeout = 15000
        con.doOutput = true
        con.setRequestProperty("Authorization", "Bearer $clave")
        con.setRequestProperty("Content-Type", "multipart/form-data; boundary=$borde")
        con.outputStream.use { o ->
            fun campo(n: String, v: String) {
                o.write("--$borde\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n".toByteArray())
            }
            campo("model", "whisper-large-v3-turbo")
            campo("language", "es")
            campo("temperature", "0")
            campo("response_format", "json")
            o.write(("--$borde\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voz.wav\"\r\n" +
                "Content-Type: audio/wav\r\n\r\n").toByteArray())
            o.write(wav)
            o.write("\r\n--$borde--\r\n".toByteArray())
        }
        val codigo = con.responseCode
        val cuerpo = (if (codigo in 200..299) con.inputStream else con.errorStream)
            ?.bufferedReader()?.readText() ?: ""
        con.disconnect()
        if (codigo !in 200..299) {
            throw Exception(when (codigo) {
                401 -> "clave no válida (401)"
                429 -> "límite de Groq alcanzado (429)"
                else -> "error $codigo"
            })
        }
        return JSONObject(cuerpo).optString("text")
    }
}
