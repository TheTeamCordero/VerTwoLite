package com.parejaplay.domain

/** Estado del enlace con la pareja, independiente de la tecnología (hoy WebRTC). */
enum class LinkState { CONNECTED, LOST, FAILED }

/** Acciones de reproducción sincronizadas. */
object PlayAction {
    const val PAUSE = "PAUSE"
    const val PLAY = "PLAY"

    /** Solo se aceptan estas dos órdenes; cualquier otra cosa que llegue de la red se ignora. */
    fun isValid(action: String): Boolean = action == PAUSE || action == PLAY
}

/** Da la orden de pausa/play al reproductor del celular (YouTube, galería, etc.). */
interface PlayerControl {
    fun perform(action: String)
}

/** Protocolo de mensajes por el canal de datos: "TIPO|contenido". */
object Protocol {
    const val CHAT = "CHAT"
    const val SYNC = "SYNC"
    const val CAM = "CAM"
    const val HEART = "HEART"
    const val MIC = "MIC"       // 1 = micrófono activo, 0 = silenciado
    const val SHARE = "SHARE"   // 1 = está transmitiendo su pantalla
    const val BYE = "BYE"       // colgó
    private const val SEP = '|'
    const val MAX_PAYLOAD = 2000

    fun encode(type: String, payload: String): String = type + SEP + payload

    /** Devuelve (tipo, contenido) o null si el mensaje está mal formado o es demasiado grande. */
    fun decode(raw: String): Pair<String, String>? {
        if (raw.length > MAX_PAYLOAD + 16) return null
        val i = raw.indexOf(SEP)
        if (i <= 0) return null
        return Pair(raw.substring(0, i), raw.substring(i + 1))
    }
}

/** Canal de mensajes entre las dos parejas (abstracción: hoy WebRTC, mañana otro). */
interface SyncChannel {
    fun send(type: String, payload: String)
    fun setOnMessage(l: (type: String, payload: String) -> Unit)
}

/** Cómo se muestra la cuenta regresiva al usuario. */
interface SyncUi {
    fun showCountdown(action: String, n: Int)
    fun showGo(action: String)
}

/** Estrategia de sincronización de la reproducción (PAUSE / PLAY). */
interface PlaybackSync {
    fun request(action: String)
    fun onRemote(action: String)
    fun cancel()
}

/** Controles de medios locales. setCamera devuelve si la cámara quedó realmente encendida. */
interface CallControls {
    fun setMic(on: Boolean)
    fun setCamera(on: Boolean): Boolean

    /** Volumen con el que suena la pareja (1.0 = normal, hasta 10.0 = amplificado). */
    fun setPlaybackGain(gain: Double)
}

/** Quien informa del estado del enlace. */
interface LinkStateSource {
    val connected: Boolean
    fun addStateListener(l: (LinkState) -> Unit)
    fun removeStateListener(l: (LinkState) -> Unit)
}

/** Intercambio de oferta/respuesta para unir a la pareja (lo usa RoomCoordinator). */
interface Handshake {
    fun createOffer(cb: (String) -> Unit)
    fun acceptOffer(code: String, cb: (String) -> Unit)
    fun acceptAnswer(code: String)
}
