package com.controllg.remote.core.atv

import com.controllg.remote.core.ConnState
import com.controllg.remote.core.TvException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** El televisor no reconoce a este teléfono: hay que emparejar con el código en pantalla. */
class NeedsPairingException : Exception("Hay que emparejar con el televisor")

/**
 * Cliente del protocolo "Android TV Remote v2" (el de la app Google TV), usado por
 * televisores TCL, Sony, Philips, Xiaomi, etc. con Android TV / Google TV.
 *
 * - Puerto 6467: emparejamiento (el TV muestra un código de 6 caracteres).
 * - Puerto 6466: control (teclas, texto, abrir apps).
 * Ambos sobre TLS con certificado de cliente.
 */
class AndroidTvClient(
    private val certificate: () -> AtvCertificate,
    private val clientName: String,
    private val apiPort: Int = 6466,
    private val pairPort: Int = 6467,
    private val connectTimeoutMs: Int = 4000,
    private val startTimeoutMs: Long = 10_000,
) {
    private val _state = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    /** MAC del TV (leída de su certificado), para encenderlo por Wake-on-LAN. */
    @Volatile var lastMac: String? = null
        private set

    /** Volumen informado por el TV (nivel, máximo, silenciado). */
    private val _volume = MutableStateFlow<Triple<Int, Int, Boolean>?>(null)
    val volume: StateFlow<Triple<Int, Int, Boolean>?> = _volume.asStateFlow()

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicInteger(0)

    @Volatile private var remoteSocket: SSLSocket? = null
    @Volatile private var sendChannel: Channel<ByteArray>? = null
    @Volatile private var host: String? = null

    @Volatile private var imeCounter = 0
    @Volatile private var imeFieldCounter = 0

    // Emparejamiento en curso
    @Volatile private var pairSocket: SSLSocket? = null
    @Volatile private var pairHost: String? = null

    val isConnected: Boolean get() = _state.value is ConnState.Connected

    // ------------------------------------------------------------------ control

    /**
     * Conecta al puerto de control. Lanza [NeedsPairingException] si el televisor
     * todavía no conoce a este teléfono.
     */
    suspend fun connect(host: String) = withContext(Dispatchers.IO) {
        closeRemote()
        val gen = generation.incrementAndGet()
        this@AndroidTvClient.host = host
        _state.value = ConnState.Connecting(host)
        val started = CompletableDeferred<Unit>()
        try {
            val socket = openTls(host, apiPort)
            lastMac = macFromCertificate(socket.session.peerCertificates.firstOrNull() as? X509Certificate)
            remoteSocket = socket
            val channel = Channel<ByteArray>(Channel.UNLIMITED)
            sendChannel = channel
            val out = socket.outputStream
            scope.launch { writerLoop(gen, channel, out) }
            scope.launch { readerLoop(gen, socket.inputStream, started) }
            withTimeout(startTimeoutMs) { started.await() }
            _state.value = ConnState.Connected(host)
        } catch (e: Exception) {
            if (generation.get() == gen) closeRemote()
            if (e is CancellationException && e !is TimeoutCancellationException) {
                if (generation.get() == gen) _state.value = ConnState.Disconnected
                throw e
            }
            val err: Exception = when (e) {
                is NeedsPairingException -> e
                is SSLException -> NeedsPairingException()
                is TimeoutCancellationException -> TvException("El televisor no respondió")
                is TvException -> e
                else -> TvException(
                    "No se pudo conectar con el televisor en $host. ¿Está encendido y en la misma red Wi-Fi?",
                )
            }
            if (generation.get() == gen) {
                _state.value = if (err is NeedsPairingException) ConnState.Disconnected
                else ConnState.Failed(host, err.message ?: "Error")
            }
            throw err
        }
    }

    fun disconnect() {
        generation.incrementAndGet()
        closeRemote()
        cancelPairing()
        _state.value = ConnState.Disconnected
    }

    private fun closeRemote() {
        sendChannel?.close()
        sendChannel = null
        runCatching { remoteSocket?.close() }
        remoteSocket = null
    }

    /** Pulsación de tecla (códigos KEYCODE_* de Android, ver [AtvKeys]). */
    fun key(keyCode: Int, direction: Int = AtvKeys.SHORT) {
        send(ProtoWriter().message(10) { int(1, keyCode); int(2, direction) })
    }

    /** Escribe texto en el campo activo del televisor. */
    fun text(value: String) {
        if (value.isEmpty()) return
        send(
            ProtoWriter().message(21) {
                int(1, imeCounter)
                int(2, imeFieldCounter)
                message(3) {
                    int(1, 1)
                    message(2) { int(1, value.length); int(2, value.length); string(3, value) }
                }
            },
        )
    }

    /** Abre una app por enlace, p. ej. "https://www.netflix.com/title" o "market://launch?id=paquete". */
    fun launch(appLink: String) {
        send(ProtoWriter().message(90) { string(1, appLink) })
    }

    private fun send(message: ProtoWriter) {
        val ch = sendChannel ?: throw TvException("No hay conexión con el televisor")
        if (ch.trySend(message.toByteArray()).isFailure) throw TvException("No hay conexión con el televisor")
    }

    private suspend fun writerLoop(gen: Int, channel: Channel<ByteArray>, out: OutputStream) {
        try {
            for (msg in channel) ProtoWriter.writeDelimited(out, msg)
        } catch (e: Exception) {
            if (e !is CancellationException) onRemoteLost(gen)
        }
    }

    private fun readerLoop(gen: Int, input: InputStream, started: CompletableDeferred<Unit>) {
        try {
            while (true) {
                val msg = ProtoMessage.parse(ProtoWriter.readDelimited(input))
                handleRemote(msg, started)
            }
        } catch (e: Exception) {
            if (!started.isCompleted) {
                // Sin certificado aceptado, el TV corta la conexión antes de iniciar.
                started.completeExceptionally(
                    if (e is SSLException || e is IOException) NeedsPairingException() else e,
                )
            } else {
                onRemoteLost(gen)
            }
        }
    }

    private fun handleRemote(msg: ProtoMessage, started: CompletableDeferred<Unit>) {
        val reply: ProtoWriter? = when {
            msg.has(1) -> { // remote_configure
                val supported = msg.message(1)?.int(1) ?: 0
                val features = FEATURES and (if (supported != 0) supported else FEATURES)
                ProtoWriter().message(1) {
                    int(1, features)
                    message(2) {
                        int(3, 1)
                        string(4, "1")
                        string(5, "atvremote")
                        string(6, "1.0.0")
                    }
                }
            }
            msg.has(2) -> ProtoWriter().message(2) { int(1, FEATURES) } // remote_set_active
            msg.has(8) -> { // ping
                val v = msg.message(8)?.int(1) ?: 0
                ProtoWriter().message(9) { int(1, v) }
            }
            msg.has(20) -> { // remote_ime_key_inject
                val inject = msg.message(20)
                inject?.message(1)?.int(1)?.let { if (it != 0) imeCounter = it }
                inject?.message(2)?.int(1)?.let { if (it != 0) imeFieldCounter = it }
                null
            }
            msg.has(21) -> { // remote_ime_batch_edit
                val edit = msg.message(21)
                edit?.int(1)?.let { if (it != 0) imeCounter = it }
                edit?.int(2)?.let { if (it != 0) imeFieldCounter = it }
                null
            }
            msg.has(22) -> { // remote_ime_show_request
                msg.message(22)?.message(2)?.int(1)?.let { imeFieldCounter = it }
                null
            }
            msg.has(40) -> { // remote_start
                started.complete(Unit)
                null
            }
            msg.has(50) -> { // remote_set_volume_level
                msg.message(50)?.let { v -> _volume.value = Triple(v.int(7), v.int(6), v.bool(8)) }
                null
            }
            else -> null
        }
        if (reply != null) sendChannel?.trySend(reply.toByteArray())
    }

    private fun onRemoteLost(gen: Int) {
        if (generation.get() != gen) return
        closeRemote()
        val h = host
        if (_state.value is ConnState.Connected && h != null) {
            _state.value = ConnState.Failed(h, "Se perdió la conexión con el televisor")
        }
    }

    /**
     * Lee la MAC del televisor en [host] sin emparejar ni mostrar nada en pantalla:
     * abre TLS al puerto de emparejamiento, mira el certificado del TV y cierra.
     * Sirve para reconocer un TV guardado cuando cambió de IP.
     */
    suspend fun probeMac(host: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            openTls(host, pairPort).use { socket ->
                macFromCertificate(socket.session.peerCertificates.firstOrNull() as? X509Certificate)
            }
        }.getOrNull()
    }

    // ------------------------------------------------------------------ emparejamiento

    /** Inicia el emparejamiento: al terminar, el TV muestra un código de 6 caracteres. */
    suspend fun startPairing(host: String) = withContext(Dispatchers.IO) {
        cancelPairing()
        _state.value = ConnState.Connecting(host)
        try {
            val socket = openTls(host, pairPort)
            socket.soTimeout = 15_000
            pairSocket = socket
            pairHost = host
            val out = socket.outputStream
            val input = socket.inputStream
            ProtoWriter.writeDelimited(
                out,
                outer { message(10) { string(1, "atvremote"); string(2, clientName) } },
            )
            while (true) {
                val msg = readPairing(input)
                when {
                    msg.has(11) -> ProtoWriter.writeDelimited(out, outer {
                        message(20) {
                            message(1) { int(1, ENCODING_HEX); int(2, 6) }
                            int(3, ROLE_INPUT)
                        }
                    })
                    msg.has(20) -> ProtoWriter.writeDelimited(out, outer {
                        message(30) {
                            message(1) { int(1, ENCODING_HEX); int(2, 6) }
                            int(2, ROLE_INPUT)
                        }
                    })
                    msg.has(31) -> break
                    else -> throw TvException("Respuesta inesperada del televisor")
                }
            }
            // Mientras el usuario lee el código no hay mensajes: sin límite de espera.
            socket.soTimeout = 0
            _state.value = ConnState.WaitingForCode(host)
        } catch (e: Exception) {
            cancelPairing()
            if (e is CancellationException) throw e
            val msg = if (e is TvException) e.message else "No se pudo iniciar el emparejamiento con $host"
            _state.value = ConnState.Failed(host, msg ?: "Error")
            throw TvException(msg ?: "Error")
        }
    }

    /**
     * Envía el código que muestra el TV. Si es correcto, queda emparejado y se conecta.
     * Si el código está mal escrito, lanza [TvException] y se puede volver a intentar.
     */
    suspend fun finishPairing(code: String) = withContext(Dispatchers.IO) {
        val socket = pairSocket ?: throw TvException("El emparejamiento no está en curso")
        val host = pairHost ?: throw TvException("El emparejamiento no está en curso")
        val clean = code.trim().uppercase()
        if (clean.length != 6 || clean.any { it !in "0123456789ABCDEF" }) {
            throw TvException("El código tiene 6 caracteres (números y letras A-F)")
        }
        val server = socket.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw TvException("Certificado del televisor no disponible")
        val secret = pairingSecret(certificate().certificate, server, clean)
        if ((secret[0].toInt() and 0xFF) != clean.substring(0, 2).toInt(16)) {
            throw TvException("Código incorrecto. Revísalo en la pantalla del televisor.")
        }
        try {
            socket.soTimeout = 15_000
            ProtoWriter.writeDelimited(socket.outputStream, outer { message(40) { bytes(1, secret) } })
            val reply = readPairing(socket.inputStream)
            if (!reply.has(41)) throw TvException("El televisor rechazó el código")
        } catch (e: Exception) {
            cancelPairing()
            val msg = (e as? TvException)?.message ?: "Se cortó el emparejamiento"
            _state.value = ConnState.Failed(host, msg)
            throw TvException(msg)
        }
        lastMac = macFromCertificate(server)
        cancelPairing()
        connect(host)
    }

    fun cancelPairing() {
        runCatching { pairSocket?.close() }
        pairSocket = null
        pairHost = null
        if (_state.value is ConnState.WaitingForCode) _state.value = ConnState.Disconnected
    }

    private fun readPairing(input: InputStream): ProtoMessage {
        val msg = ProtoMessage.parse(ProtoWriter.readDelimited(input))
        val status = msg.int(2, STATUS_OK)
        if (status != STATUS_OK) {
            throw TvException(
                when (status) {
                    STATUS_BAD_SECRET -> "Código incorrecto"
                    else -> "El televisor rechazó el emparejamiento ($status)"
                },
            )
        }
        return msg
    }

    private fun outer(block: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().int(1, 2).int(2, STATUS_OK).apply(block).toByteArray()

    // ------------------------------------------------------------------ TLS

    private fun openTls(host: String, port: Int): SSLSocket {
        val ctx = SSLContext.getInstance("TLS").apply {
            init(certificate().keyManagers(), arrayOf<TrustManager>(TrustAll), SecureRandom())
        }
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
            raw.soTimeout = 20_000 // el TV envía ping cada ~5 s
            val ssl = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.startHandshake()
            return ssl
        } catch (e: Exception) {
            runCatching { raw.close() }
            throw e
        }
    }

    /**
     * El certificado del televisor es autofirmado: no se puede validar con una CA.
     * La identidad queda atada al emparejamiento (el secreto incluye la clave del TV).
     */
    private object TrustAll : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun close() {
        disconnect()
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    companion object {
        private const val STATUS_OK = 200
        private const val STATUS_BAD_SECRET = 402
        private const val ENCODING_HEX = 3
        private const val ROLE_INPUT = 1

        // PING | KEY | IME | POWER | VOLUME | APP_LINK
        const val FEATURES = 1 or 2 or 4 or 32 or 64 or 512

        /** SHA-256(módulo y exponente del cliente, módulo y exponente del TV, código[2..]). */
        fun pairingSecret(client: X509Certificate, server: X509Certificate, code: String): ByteArray {
            val c = client.publicKey as RSAPublicKey
            val s = server.publicKey as RSAPublicKey
            val md = MessageDigest.getInstance("SHA-256")
            md.update(unsigned(c.modulus))
            md.update(unsigned(c.publicExponent))
            md.update(unsigned(s.modulus))
            md.update(unsigned(s.publicExponent))
            md.update(hex(code.substring(2)))
            return md.digest()
        }

        /** Bytes big-endian sin el byte de signo que agrega BigInteger. */
        fun unsigned(v: BigInteger): ByteArray {
            val b = v.toByteArray()
            return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
        }

        private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        /** El CN del certificado del TV suele terminar en su MAC: "atvremote/.../AA:BB:CC:DD:EE:FF". */
        fun macFromCertificate(cert: X509Certificate?): String? {
            val subject = cert?.subjectX500Principal?.name ?: return null
            return Regex("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}").findAll(subject).lastOrNull()?.value
                ?.replace('-', ':')?.uppercase()
        }
    }
}

/** Códigos de tecla de Android usados por el control. */
object AtvKeys {
    const val SHORT = 3
    const val HOME = 3
    const val BACK = 4
    const val D0 = 7 // 0..9 = 7..16
    const val UP = 19
    const val DOWN = 20
    const val LEFT = 21
    const val RIGHT = 22
    const val CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val ENTER = 66
    const val DEL = 67
    const val MEDIA_STOP = 86
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val MEDIA_PLAY = 126
    const val MEDIA_PAUSE = 127
    const val VOLUME_MUTE = 164
    const val INFO = 165
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val TV = 170
    const val GUIDE = 172
    const val SETTINGS = 176
    const val TV_INPUT = 178
    const val RED = 183
    const val GREEN = 184
    const val YELLOW = 185
    const val BLUE = 186
}
