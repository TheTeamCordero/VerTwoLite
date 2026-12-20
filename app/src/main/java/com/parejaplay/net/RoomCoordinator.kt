package com.parejaplay.net

import android.os.Handler
import android.os.Looper
import java.security.SecureRandom
import kotlin.concurrent.thread

/** Une a la pareja con un código de 6 caracteres: crea/lee la oferta y la respuesta por el buzón. */
class RoomCoordinator(private val peer: WebRtcPeer, private val sig: SignalingChannel) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var token = 0

    private fun newCode(): String {
        val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // sin 0/O, 1/I/L
        val r = SecureRandom()
        return (1..6).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }

    fun host(onCode: (String) -> Unit, onStatus: (String) -> Unit, onError: (String) -> Unit) {
        val my = ++token
        val code = newCode()
        onStatus("Creando sala…")
        peer.createOffer { offer ->
            thread {
                try {
                    if (offer.length > 3900) throw IllegalStateException("grande")
                    sig.publish(code, "o", offer)
                    if (my != token) return@thread
                    main.post { onCode(code); onStatus("Esperando a tu pareja…") }
                    val ans = sig.await(code, "a", 300_000) { my != token }
                    if (my != token) return@thread
                    if (ans == null) {
                        main.post { onError("Nadie se unió a la sala. Intenta de nuevo.") }
                    } else {
                        main.post {
                            onStatus("Conectando…")
                            try { peer.acceptAnswer(ans) } catch (e: Exception) { onError("Respuesta inválida. Intenta de nuevo.") }
                        }
                    }
                } catch (e: Exception) {
                    if (my == token) main.post { onError("No se pudo crear la sala. Revisa tu internet.") }
                }
            }
        }
    }

    fun join(code: String, onStatus: (String) -> Unit, onError: (String) -> Unit) {
        val my = ++token
        onStatus("Buscando sala…")
        thread {
            try {
                val offer = sig.await(code, "o", 10_000) { my != token }
                if (my != token) return@thread
                if (offer == null) {
                    main.post { onError("No encontramos esa sala. Revisa el código.") }
                    return@thread
                }
                main.post {
                    try {
                        peer.acceptOffer(offer) { ans ->
                            thread {
                                try {
                                    sig.publish(code, "a", ans)
                                    if (my == token) main.post { onStatus("Conectando con tu pareja…") }
                                } catch (e: Exception) {
                                    if (my == token) main.post { onError("No se pudo responder. Revisa tu internet.") }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        onError("Código inválido.")
                    }
                }
            } catch (e: Exception) {
                if (my == token) main.post { onError("No se pudo buscar la sala. Revisa tu internet.") }
            }
        }
    }

    fun cancel() { token++; sig.abort() }
}
