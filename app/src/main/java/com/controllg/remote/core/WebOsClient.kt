package com.controllg.remote.core

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface ConnState {
    data object Disconnected : ConnState
    data class Connecting(val host: String) : ConnState
    /** El televisor muestra la solicitud de emparejamiento: hay que aceptarla con el control. */
    data class WaitingForPairing(val host: String) : ConnState
    /** Android TV: el televisor muestra un código que hay que escribir en el teléfono. */
    data class WaitingForCode(val host: String) : ConnState
    data class Connected(val host: String) : ConnState
    data class Failed(val host: String, val message: String) : ConnState
}

class TvException(message: String) : Exception(message)

/**
 * Cliente del protocolo SSAP de LG webOS sobre WebSocket.
 *
 * - Conexión principal: wss://IP:3001 (firmwares actuales) o ws://IP:3000 (anteriores).
 * - Conexión de entrada: socket que el TV entrega para botones y puntero.
 */
class WebOsClient(
    private val portSecure: Int = 3001,
    private val portPlain: Int = 3000,
    private val pairingTimeoutMs: Long = 60_000,
    private val requestTimeoutMs: Long = 8_000,
) {
    private val _state = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    private val http: OkHttpClient = buildHttpClient()

    @Volatile private var mainWs: WebSocket? = null
    @Volatile private var inputWs: WebSocket? = null
    @Volatile private var host: String? = null

    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private var registerChannel = Channel<JSONObject>(Channel.UNLIMITED)
    private val counter = AtomicInteger(0)

    /** Generación de conexión, para ignorar eventos de sockets viejos. */
    private val generation = AtomicInteger(0)

    val isConnected: Boolean get() = _state.value is ConnState.Connected

    /**
     * Conecta y empareja. Devuelve la client-key, que hay que guardar para que el
     * televisor no vuelva a pedir confirmación.
     */
    suspend fun connect(host: String, clientKey: String?): String {
        disconnect()
        val gen = generation.incrementAndGet()
        this.host = host
        registerChannel = Channel(Channel.UNLIMITED)
        _state.value = ConnState.Connecting(host)

        try {
            val ws = openMain(host, gen)
            mainWs = ws
            val key = register(ws, host, clientKey)
            inputWs = runCatching { openInputSocket(gen) }.getOrNull()
            _state.value = ConnState.Connected(host)
            return key
        } catch (e: Exception) {
            closeSockets()
            if (e is CancellationException && e !is TimeoutCancellationException) {
                if (generation.get() == gen) _state.value = ConnState.Disconnected
                throw e
            }
            val msg = when (e) {
                is TimeoutCancellationException ->
                    if (_state.value is ConnState.WaitingForPairing) "No se aceptó la solicitud en el televisor a tiempo"
                    else "Tiempo de espera agotado"
                is ClosedReceiveChannelException -> "El televisor cerró la conexión"
                else -> e.message ?: e.javaClass.simpleName
            }
            if (generation.get() == gen) _state.value = ConnState.Failed(host, msg)
            throw TvException(msg)
        }
    }

    fun disconnect() {
        generation.incrementAndGet()
        closeSockets()
        failPending("Desconectado")
        _state.value = ConnState.Disconnected
    }

    private fun closeSockets() {
        inputWs?.close(1000, null)
        mainWs?.close(1000, null)
        inputWs = null
        mainWs = null
    }

    // ---------------------------------------------------------------- conexión

    private suspend fun openMain(host: String, gen: Int): WebSocket {
        val errors = mutableListOf<String>()
        for (url in listOf("wss://$host:$portSecure", "ws://$host:$portPlain")) {
            try {
                return openSocket(url, MainListener(gen))
            } catch (e: Exception) {
                errors += "$url: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        throw TvException(
            "No se pudo conectar con el televisor en $host. ¿Está encendido y en la misma red Wi-Fi?",
        )
    }

    private suspend fun openSocket(url: String, listener: BaseListener): WebSocket =
        suspendCancellableCoroutine { cont ->
            listener.openContinuation = cont
            val ws = http.newWebSocket(Request.Builder().url(url).build(), listener)
            cont.invokeOnCancellation { ws.cancel() }
        }

    private suspend fun register(ws: WebSocket, host: String, clientKey: String?): String {
        var response = sendRegistration(ws, host, clientKey, signed = true)
        if (response.optString("type") == "error") {
            // Firmwares nuevos rechazan el manifiesto firmado: reintento sin firma.
            response = sendRegistration(ws, host, clientKey, signed = false)
        }
        when (response.optString("type")) {
            "registered" -> {
                val key = response.optJSONObject("payload")?.optString("client-key").orEmpty()
                return key.ifBlank { clientKey ?: throw TvException("El televisor no devolvió la clave") }
            }
            "error" -> {
                val err = response.optString("error")
                throw TvException(
                    if (err.contains("rejected", true) || err.contains("denied", true) || err.contains("cancel", true))
                        "Se rechazó la conexión en el televisor"
                    else "Error de emparejamiento: $err",
                )
            }
            else -> throw TvException("Respuesta inesperada del televisor")
        }
    }

    private suspend fun sendRegistration(
        ws: WebSocket,
        host: String,
        clientKey: String?,
        signed: Boolean,
    ): JSONObject {
        val id = "register_${counter.incrementAndGet()}"
        ws.send(Handshake.registerMessage(id, clientKey, signed).toString())
        var r = withTimeout(requestTimeoutMs) { registerChannel.receive() }
        val pairing = r.optJSONObject("payload")?.optString("pairingType")
        if (r.optString("type") == "response" && pairing == "PROMPT") {
            _state.value = ConnState.WaitingForPairing(host)
            r = withTimeout(pairingTimeoutMs) { registerChannel.receive() }
        }
        return r
    }

    private suspend fun openInputSocket(gen: Int): WebSocket {
        val payload = request("com.webos.service.networkinput/getPointerInputSocket")
        val path = payload.optString("socketPath")
        if (path.isBlank()) throw TvException("Sin socket de entrada")
        return openSocket(path, InputListener(gen))
    }

    // ---------------------------------------------------------------- comandos

    /** Envía un pedido SSAP (p. ej. "audio/volumeUp") y devuelve el payload de la respuesta. */
    suspend fun request(uri: String, payload: JSONObject? = null): JSONObject {
        val ws = mainWs ?: throw TvException("No hay conexión con el televisor")
        val id = "req_${counter.incrementAndGet()}"
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        val msg = JSONObject()
            .put("id", id)
            .put("type", "request")
            .put("uri", if (uri.startsWith("ssap://")) uri else "ssap://$uri")
        if (payload != null) msg.put("payload", payload)
        try {
            if (!ws.send(msg.toString())) throw TvException("No se pudo enviar el comando")
            val response = withTimeout(requestTimeoutMs) { deferred.await() }
            if (response.optString("type") == "error") {
                throw TvException(response.optString("error").ifBlank { "Error del televisor" })
            }
            val result = response.optJSONObject("payload") ?: JSONObject()
            if (result.has("returnValue") && !result.optBoolean("returnValue", true)) {
                throw TvException(result.optString("errorText").ifBlank { "El televisor rechazó el comando" })
            }
            return result
        } catch (e: TimeoutCancellationException) {
            throw TvException("El televisor no respondió")
        } finally {
            pending.remove(id)
        }
    }

    /** Botón del control: UP, DOWN, LEFT, RIGHT, ENTER, BACK, HOME, MUTE, PLAY, RED, 0..9, etc. */
    fun button(name: String) = sendInput("type:button\nname:$name\n\n")

    fun move(dx: Int, dy: Int, down: Boolean = false) =
        sendInput("type:move\ndx:$dx\ndy:$dy\ndown:${if (down) 1 else 0}\n\n")

    fun click() = sendInput("type:click\n\n")

    fun scroll(dx: Int, dy: Int) = sendInput("type:scroll\ndx:$dx\ndy:$dy\n\n")

    private fun sendInput(message: String): Boolean {
        val ws = inputWs ?: throw TvException("Socket de botones no disponible")
        return ws.send(message)
    }

    // ---------------------------------------------------------------- eventos

    private fun onMainMessage(text: String) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        val id = json.optString("id")
        if (id.startsWith("register_")) {
            registerChannel.trySend(json)
        } else {
            pending[id]?.complete(json)
        }
    }

    private fun onMainClosed(gen: Int, reason: String) {
        if (generation.get() != gen) return
        val h = host
        closeSockets()
        failPending(reason)
        registerChannel.close()
        val current = _state.value
        // Si estábamos conectando, el error lo maneja connect().
        if (current is ConnState.Connected && h != null) {
            _state.value = ConnState.Failed(h, "Se perdió la conexión con el televisor")
        }
    }

    private fun failPending(reason: String) {
        val error = JSONObject().put("type", "error").put("error", reason)
        pending.values.forEach { it.complete(error) }
        pending.clear()
    }

    private abstract inner class BaseListener(val gen: Int) : WebSocketListener() {
        var openContinuation: CancellableContinuation<WebSocket>? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            openContinuation?.takeIf { it.isActive }?.resume(webSocket)
            openContinuation = null
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val cont = openContinuation
            openContinuation = null
            if (cont != null && cont.isActive) {
                cont.resumeWithException(t)
            } else {
                onLost(t.message ?: "Conexión perdida")
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onLost("Conexión cerrada")

        open fun onLost(reason: String) {}
    }

    private inner class MainListener(gen: Int) : BaseListener(gen) {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (generation.get() == gen) onMainMessage(text)
        }

        override fun onLost(reason: String) = onMainClosed(gen, reason)
    }

    private inner class InputListener(gen: Int) : BaseListener(gen) {
        override fun onLost(reason: String) {
            if (generation.get() == gen) inputWs = null
        }
    }

    companion object {
        /**
         * El televisor usa un certificado autofirmado en el puerto 3001, así que no
         * se puede validar contra una CA. Este cliente sólo se usa para hablar con el
         * TV en la red local.
         */
        private fun buildHttpClient(): OkHttpClient {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val ssl = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
            }
            return OkHttpClient.Builder()
                .sslSocketFactory(ssl.socketFactory, trustAll)
                .hostnameVerifier { _, _ -> true }
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .build()
        }
    }
}
