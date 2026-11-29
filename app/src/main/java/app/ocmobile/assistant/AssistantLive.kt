package app.ocmobile.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import app.ocmobile.MainActivity
import app.ocmobile.R
import kotlinx.coroutines.delay

/**
 * La isla "de verdad": una Actualizacion en vivo de Android 16 (la misma que usan los reproductores y los viajes).
 * Es el sistema quien la dibuja, asi que no tapa la barra de estado ni depende de la camara.
 * En Xiaomi la Super Isla la muestra segun la version de HyperOS; si no, queda como chip en la barra de estado.
 */
object AssistantLive {
    private const val CH = "assistant_live"
    private const val ID = 4419

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 36

    /** true/false segun Android deje o no mostrar Actualizaciones en vivo; null si no se pudo comprobar. */
    fun allowed(ctx: Context): Boolean? {
        if (!supported) return false
        return runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as Boolean
        }.getOrNull()
    }

    /** Abre los ajustes de "Actualizaciones en vivo" de Destino (o, si no existen, los de notificaciones). */
    fun openSettings(ctx: Context) {
        val pkg = ctx.packageName
        val intents = listOf(
            Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").putExtra(Settings.EXTRA_APP_PACKAGE, pkg),
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg),
        )
        for (i in intents) if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }

    private fun titleOf(f: Face) = when (f) {
        Face.Awake -> "Te escucho…"
        Face.Listening -> "Escuchando…"
        Face.Thinking -> "Pensando…"
        Face.Speaking -> "Hablando…"
        Face.Happy -> "Listo"
        Face.Error -> "No pude responder"
        Face.Sleep -> ""
    }

    // texto corto del chip de la barra de estado (maximo unas 7 letras)
    private fun chipOf(f: Face) = when (f) {
        Face.Awake -> "Oigo"
        Face.Listening -> "Escucho"
        Face.Thinking -> "Pienso"
        Face.Speaking -> "Hablo"
        Face.Happy -> "Listo"
        Face.Error -> "Error"
        Face.Sleep -> ""
    }

    fun show(ctx: Context, face: Face, text: String, force: Boolean = false) {
        if (!supported || face == Face.Sleep) return
        if (!force && !AssistantPrefs.live) return
        val c = ctx.applicationContext
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Asistente en la isla", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false) })
        val open = PendingIntent.getActivity(
            c, 3, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(c, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(titleOf(face))
            .setContentText(text.ifBlank { "Asistente de voz" })
            .setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(open)
        if (Build.VERSION.SDK_INT >= 36) {
            if (face == Face.Thinking || face == Face.Speaking) b.setStyle(Notification.ProgressStyle().setProgressIndeterminate(true))
            b.setShortCriticalText(chipOf(face))
            runCatching { b.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true) }
        }
        nm.notify(ID, b.build())
    }

    fun hide(ctx: Context) {
        ctx.applicationContext.getSystemService(NotificationManager::class.java).cancel(ID)
    }

    /** Prueba para Ajustes: recorre las caras para ver como se ve en la isla de este telefono. */
    suspend fun demo(ctx: Context) {
        val steps = listOf(
            Face.Awake to "Te escucho",
            Face.Listening to "Escuchando tu voz",
            Face.Thinking to "Pensando la respuesta",
            Face.Speaking to "Respondiendo en voz alta",
            Face.Happy to "Listo",
        )
        for ((f, t) in steps) { show(ctx, f, t, force = true); delay(2200) }
        hide(ctx)
    }
}
