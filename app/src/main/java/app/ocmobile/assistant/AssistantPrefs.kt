package app.ocmobile.assistant

import android.content.Context
import android.content.SharedPreferences

/** Ajustes del asistente (palabra, Groq, isla, ADB). Llama init(ctx) antes de usarlos. */
object AssistantPrefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { if (!::sp.isInitialized) sp = c.applicationContext.getSharedPreferences("assistant", Context.MODE_PRIVATE) }

    var wake: String
        get() = sp.getString("wake", "oye destino") ?: "oye destino"
        set(v) { sp.edit().putString("wake", v.trim().lowercase().ifBlank { "oye destino" }).apply() }
    var groq: String
        get() = sp.getString("groq", "") ?: ""
        set(v) { sp.edit().putString("groq", v.trim()).apply() }

    // isla: dp para posicion y tamano; porcentajes para ojos, grosor y separacion
    var y: Int get() = sp.getInt("y", 8); set(v) { sp.edit().putInt("y", v).apply() }
    var x: Int get() = sp.getInt("x", 0); set(v) { sp.edit().putInt("x", v).apply() }
    var w: Int get() = sp.getInt("w", 170); set(v) { sp.edit().putInt("w", v).apply() }
    var h: Int get() = sp.getInt("h", 40); set(v) { sp.edit().putInt("h", v).apply() }
    var eye: Int get() = sp.getInt("eye", 100); set(v) { sp.edit().putInt("eye", v).apply() }
    var stroke: Int get() = sp.getInt("stroke", 100); set(v) { sp.edit().putInt("stroke", v).apply() }
    var spread: Int get() = sp.getInt("spread", 60); set(v) { sp.edit().putInt("spread", v).apply() }

    // alinear sola con la camara (por defecto si); fx/fy son ajustes finos en dp
    var auto: Boolean get() = sp.getBoolean("islaAuto", true); set(v) { sp.edit().putBoolean("islaAuto", v).apply() }
    var fx: Int get() = sp.getInt("fx", 0); set(v) { sp.edit().putInt("fx", v).apply() }
    var fy: Int get() = sp.getInt("fy", 0); set(v) { sp.edit().putInt("fy", v).apply() }

    var adbAuto: Boolean get() = sp.getBoolean("adbAuto", true); set(v) { sp.edit().putBoolean("adbAuto", v).apply() }

    // isla del sistema (Actualizacion en vivo, Android 16+) y ojitos propios sobre la camara: cada uno se apaga solo
    var live: Boolean get() = sp.getBoolean("live", true); set(v) { sp.edit().putBoolean("live", v).apply() }
    var eyes: Boolean get() = sp.getBoolean("eyes", true); set(v) { sp.edit().putBoolean("eyes", v).apply() }

    fun resetIsland() { sp.edit().putInt("y", 8).putInt("x", 0).putInt("w", 170).putInt("h", 40).putInt("eye", 100).putInt("stroke", 100).putInt("spread", 60).putInt("fx", 0).putInt("fy", 0).putBoolean("islaAuto", true).apply() }
}
