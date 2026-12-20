package com.parejaplay.domain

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
}
