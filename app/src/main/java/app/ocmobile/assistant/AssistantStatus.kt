package app.ocmobile.assistant

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Lo que el asistente esta haciendo ahora mismo. Ajustes lo muestra en vivo: si te oye, que entendio y que fallo. */
object AssistantStatus {
    data class Info(
        val stage: String = "Apagado",
        /** Nivel del microfono ahora mismo, de 0 a 1. */
        val mic: Float = 0f,
        /** Ultima vez que el microfono capto sonido. */
        val soundAt: Long = 0L,
        /** Cuantas veces oyo la palabra de activacion. */
        val wakeCount: Int = 0,
        /** Ultima frase que entendio. */
        val heard: String = "",
        /** Ultimo problema. Se queda aunque el servicio se pare, para poder leerlo despues. */
        val error: String = "",
    )

    val info = MutableStateFlow(Info())

    fun set(f: (Info) -> Info) = info.update(f)
}
