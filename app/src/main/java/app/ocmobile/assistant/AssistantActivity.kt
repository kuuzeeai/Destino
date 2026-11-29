package app.ocmobile.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** Pantalla sencilla de ajustes del asistente (tiene su propio icono "Asistente"). */
class AssistantActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = AssistantService.prefs(this)
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (40 * d).toInt(), (20 * d).toInt(), (40 * d).toInt())
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#121212")); addView(col) }
        setContentView(scroll)

        fun text(t: String, size: Float = 15f): TextView {
            val v = TextView(this)
            v.text = t; v.textSize = size; v.setTextColor(Color.WHITE)
            v.setPadding(0, (12 * d).toInt(), 0, (4 * d).toInt())
            col.addView(v); return v
        }
        fun field(hint: String, value: String): EditText {
            val e = EditText(this)
            e.hint = hint; e.setText(value); e.setTextColor(Color.WHITE); e.setHintTextColor(Color.GRAY)
            e.isSingleLine = true
            col.addView(e); return e
        }
        fun btn(t: String, f: () -> Unit) {
            val v = Button(this)
            v.text = t; v.setOnClickListener { f() }
            col.addView(v)
        }
        fun slider(label: String, key: String, def: Int, max: Int) {
            val tv = text(label + ": " + p.getInt(key, def))
            val s = SeekBar(this)
            s.max = max; s.progress = p.getInt(key, def)
            s.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, u: Boolean) { tv.text = label + ": " + v; p.edit().putInt(key, v).apply() }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            col.addView(s)
        }

        text("Asistente de voz", 22f)
        text("Palabra de activacion (palabras comunes en espanol, ej: oye destino)")
        val wake = field("oye destino", p.getString("wake", "oye destino") ?: "")
        text("Clave de Groq (voz a texto, gratis en console.groq.com). Vacia = solo offline")
        val groq = field("gsk_...", p.getString("groq", "") ?: "")
        fun save() { p.edit().putString("wake", wake.text.toString().trim().lowercase().ifBlank { "oye destino" }).putString("groq", groq.text.toString().trim()).apply() }

        text("Posicion de los ojitos (reinicia el asistente para aplicar)")
        slider("Distancia desde arriba (dp)", "y", 8, 80)
        slider("Ancho (dp)", "w", 170, 300)
        slider("Alto (dp)", "h", 40, 80)

        text("Permisos")
        btn("1. Microfono") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7) }
        btn("2. Mostrar sobre otras apps") { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        btn("3. Sin ahorro de bateria") { runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } }

        text("Control")
        btn("Iniciar asistente") {
            save()
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Falta el permiso de microfono", Toast.LENGTH_LONG).show()
                return@btn
            }
            stopService(Intent(this, AssistantService::class.java))
            startForegroundService(Intent(this, AssistantService::class.java))
            Toast.makeText(this, "Asistente iniciado", Toast.LENGTH_SHORT).show()
        }
        btn("Detener asistente") { stopService(Intent(this, AssistantService::class.java)) }
        btn("Probar caras") {
            if (!AssistantService.running) { Toast.makeText(this, "Inicia el asistente primero", Toast.LENGTH_LONG).show(); return@btn }
            Thread {
                for (f in Face.values()) {
                    if (f == Face.Sleep) continue
                    VoiceAssistant.face.value = f; VoiceAssistant.level.value = 0.6f
                    Thread.sleep(2000)
                }
                VoiceAssistant.level.value = 0f; VoiceAssistant.face.value = Face.Sleep
            }.start()
        }
        text("Necesitas el servidor de Destino encendido (abre la app una vez) para que el agente responda.", 13f)
    }
}
