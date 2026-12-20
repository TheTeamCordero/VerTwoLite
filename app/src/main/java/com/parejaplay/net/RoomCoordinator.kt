package com.parejaplay.net

import android.os.Handler
import android.os.Looper
import com.parejaplay.domain.Handshake
import com.parejaplay.domain.LinkStateSource
import java.security.SecureRandom
import kotlin.concurrent.thread

/** Une a la pareja con un código de 6 caracteres: publica/lee la oferta y la respuesta por el buzón. */
class RoomCoordinator(
    private val handshake: Handshake,
    private val link: LinkStateSource,
    private val sig: SignalingChannel
) {
    private val main = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    @Volatile private var token = 0
    private var watchdog: Runnable? = null

    private fun newCode(): String {
        val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // sin 0/O, 1/I/L
        val sb = StringBuilder()
        repeat(CODE_LEN) { sb.append(alphabet[random.nextInt(alphabet.length)]) }
        return sb.toString()
    }

    /** Si tras unirse no llega a conectar en 45 s, avisa en vez de quedarse esperando para siempre. */
    private fun arm(my: Int, onError: (String) -> Unit) {
        disarm()
        val r = Runnable {
            if (my == token && !link.connected) onError("No se logró conectar. Prueben con la misma red Wi-Fi.")
        }
        watchdog = r
        main.postDelayed(r, CONNECT_TIMEOUT_MS)
    }

    private fun disarm() {
        watchdog?.let { main.removeCallbacks(it) }
        watchdog = null
    }

    fun host(onCode: (String) -> Unit, onStatus: (String) -> Unit, onError: (String) -> Unit) {
        val my = ++token
        val code = newCode()
        onStatus("Creando sala…")
        try {
            handshake.createOffer { offer ->
                thread {
                    try {
                        if (offer.length > MAX_OFFER) throw IllegalStateException("oferta demasiado grande")
                        sig.publish(code, "o", offer)
                        if (my != token) return@thread
                        main.post {
                            if (my == token) { onCode(code); onStatus("Esperando a tu pareja…") }
                        }
                        val ans = sig.await(code, "a", WAIT_ANSWER_MS) { my != token }
                        if (my != token) return@thread
                        if (ans == null) {
                            main.post { if (my == token) onError("Nadie se unió a la sala. Intenta de nuevo.") }
                        } else {
                            main.post {
                                if (my == token) {
                                    onStatus("Conectando…")
                                    try {
                                        handshake.acceptAnswer(ans)
                                        arm(my, onError)
                                    } catch (e: Exception) {
                                        onError("Respuesta inválida. Intenta de nuevo.")
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (my == token) main.post { onError("No se pudo crear la sala. Revisa tu internet.") }
                    }
                }
            }
        } catch (e: Exception) {
            onError("No se pudo iniciar la conexión. Cierra la app y vuelve a abrirla.")
        }
    }

    fun join(code: String, onStatus: (String) -> Unit, onError: (String) -> Unit) {
        val my = ++token
        onStatus("Buscando sala…")
        thread {
            try {
                val offer = sig.await(code, "o", WAIT_OFFER_MS) { my != token }
                if (my != token) return@thread
                if (offer == null) {
                    main.post { if (my == token) onError("No encontramos esa sala. Revisa el código.") }
                    return@thread
                }
                main.post {
                    if (my == token) {
                        try {
                            handshake.acceptOffer(offer) { ans ->
                                thread {
                                    try {
                                        sig.publish(code, "a", ans)
                                        main.post {
                                            if (my == token) { onStatus("Conectando con tu pareja…"); arm(my, onError) }
                                        }
                                    } catch (e: Exception) {
                                        if (my == token) main.post { onError("No se pudo responder. Revisa tu internet.") }
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            onError("Código inválido.")
                        }
                    }
                }
            } catch (e: Exception) {
                if (my == token) main.post { onError("No se pudo buscar la sala. Revisa tu internet.") }
            }
        }
    }

    fun cancel() {
        token++
        disarm()
        sig.abort()
    }

    private companion object {
        const val CODE_LEN = 6
        const val MAX_OFFER = 3900          // límite de ntfy: 4096 bytes por mensaje
        const val WAIT_ANSWER_MS = 300_000L // el anfitrión espera 5 min
        const val WAIT_OFFER_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 45_000L
    }
}
