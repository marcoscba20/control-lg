package com.controllg.remote

import android.app.Application
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.controllg.remote.core.Brand
import com.controllg.remote.core.ConnState
import com.controllg.remote.core.FoundTv
import com.controllg.remote.core.TvDiscovery
import com.controllg.remote.core.TvException
import com.controllg.remote.core.WakeOnLan
import com.controllg.remote.core.WebOsClient
import com.controllg.remote.core.atv.AndroidTvClient
import com.controllg.remote.core.atv.AtvCertificate
import com.controllg.remote.core.atv.AtvKeys
import com.controllg.remote.core.atv.NeedsPairingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

data class TvApp(val id: String, val title: String)
data class TvInput(val id: String, val label: String, val connected: Boolean)

/** Botones del control, comunes a ambas marcas. */
enum class Key {
    UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, EXIT, MENU, INFO, INPUT, GUIDE,
    VOL_UP, VOL_DOWN, MUTE, CH_UP, CH_DOWN,
    PLAY, PAUSE, STOP, REWIND, FAST_FORWARD,
    RED, GREEN, YELLOW, BLUE,
    D0, D1, D2, D3, D4, D5, D6, D7, D8, D9, DASH, LIST,
}

class RemoteViewModel(app: Application) : AndroidViewModel(app) {

    private val store = TvStore(app)
    private val lg = WebOsClient()
    private val atv = AndroidTvClient(
        certificate = { atvCert },
        clientName = "Mi Casa (${Build.MODEL})",
    )
    private val atvCert: AtvCertificate by lazy { AtvCertificate.loadOrCreate(app.filesDir) }

    /** Televisor elegido (null = pantalla para elegir/agregar). */
    private val _savedTv = MutableStateFlow(store.current())
    val savedTv: StateFlow<SavedTv?> = _savedTv.asStateFlow()

    /** Todos los televisores de la casa. */
    private val _savedTvs = MutableStateFlow(store.all())
    val savedTvs: StateFlow<List<SavedTv>> = _savedTvs.asStateFlow()

    /** Marca del televisor activo (el último con el que se intentó conectar). */
    private val _brand = MutableStateFlow(_savedTv.value?.brand ?: Brand.LG)
    val brand: StateFlow<Brand> = _brand.asStateFlow()

    val connState: StateFlow<ConnState> =
        combine(_brand, lg.state, atv.state) { b, l, a -> if (b == Brand.LG) l else a }
            .stateIn(viewModelScope, SharingStarted.Eagerly, ConnState.Disconnected)

    private val _found = MutableStateFlow<List<FoundTv>>(emptyList())
    val found: StateFlow<List<FoundTv>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _apps = MutableStateFlow<List<TvApp>>(emptyList())
    val apps: StateFlow<List<TvApp>> = _apps.asStateFlow()

    private val _inputs = MutableStateFlow<List<TvInput>>(emptyList())
    val inputs: StateFlow<List<TvInput>> = _inputs.asStateFlow()

    private val _waking = MutableStateFlow(false)
    val waking: StateFlow<Boolean> = _waking.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var connectJob: Job? = null
    private var pendingName: String? = null

    init {
        // Si hay un TV guardado, MainActivity.onStart() reconecta; si no, buscamos en la red.
        if (_savedTv.value == null) scan()
    }

    // ------------------------------------------------------------ búsqueda

    fun scan() {
        if (_scanning.value) return
        viewModelScope.launch {
            _scanning.value = true
            val ctx = getApplication<Application>().applicationContext
            val wifi = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("lgremote-discovery").apply { setReferenceCounted(false) }
            try {
                lock.acquire()
                val lgTvs = async { runCatching { TvDiscovery.search() }.getOrDefault(emptyList()) }
                val androidTvs = async { runCatching { AtvDiscovery(ctx).search() }.getOrDefault(emptyList()) }
                val all = androidTvs.await() + lgTvs.await()
                _found.value = all.distinctBy { it.host }
            } catch (e: Exception) {
                if (e !is CancellationException) say("No se pudo buscar en la red: ${e.message}")
            } finally {
                runCatching { lock.release() }
                _scanning.value = false
            }
        }
    }

    // ------------------------------------------------------------ conexión

    fun connect(host: String, name: String = host, brand: Brand, silent: Boolean = false) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return
        connectJob?.cancel()
        // Cerramos la conexión de la otra marca, si la hubiera.
        if (brand == Brand.LG) atv.disconnect() else lg.disconnect()
        _brand.value = brand
        connectJob = viewModelScope.launch {
            try {
                when (brand) {
                    Brand.LG -> {
                        val key = lg.connect(cleanHost, store.clientKey(cleanHost))
                        store.save(cleanHost, name, brand, key)
                    }
                    Brand.ANDROID_TV -> {
                        try {
                            atv.connect(cleanHost)
                        } catch (e: NeedsPairingException) {
                            if (silent) return@launch
                            pendingName = name
                            atv.startPairing(cleanHost) // el TV muestra el código
                            return@launch
                        }
                        store.save(cleanHost, name, brand, null)
                    }
                }
                refreshedCurrent()
                onConnected(cleanHost)
            } catch (e: Exception) {
                if (!silent && e !is CancellationException) say(e.message ?: "Error al conectar")
            }
        }
    }

    /** Android TV: envía el código que aparece en la pantalla del televisor. */
    fun submitPairingCode(code: String) {
        val state = connState.value as? ConnState.WaitingForCode ?: return
        viewModelScope.launch {
            try {
                atv.finishPairing(code)
                store.save(state.host, pendingName ?: state.host, Brand.ANDROID_TV, null)
                refreshedCurrent()
                onConnected(state.host)
            } catch (e: Exception) {
                if (e !is CancellationException) say(e.message ?: "Error de emparejamiento")
            }
        }
    }

    fun reconnectIfNeeded() {
        val saved = _savedTv.value ?: return
        when (connState.value) {
            is ConnState.Connected, is ConnState.Connecting,
            is ConnState.WaitingForPairing, is ConnState.WaitingForCode,
            -> Unit
            else -> connect(saved.host, saved.name, saved.brand, silent = true)
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        lg.disconnect()
        atv.disconnect()
    }

    /** Desconecta y vuelve a la pantalla de búsqueda. */
    fun changeTv() {
        disconnect()
        store.setCurrent(null)
        refreshedCurrent()
        _apps.value = emptyList()
        _inputs.value = emptyList()
        scan()
    }

    /** Cambia directamente a otro televisor guardado. */
    fun switchTo(tv: SavedTv) {
        if (tv.host == _savedTv.value?.host && connState.value is ConnState.Connected) return
        _apps.value = emptyList()
        _inputs.value = emptyList()
        store.setCurrent(tv.host)
        refreshedCurrent()
        connect(tv.host, tv.name, tv.brand)
    }

    fun renameTv(host: String, name: String) {
        store.rename(host, name)
        refreshedCurrent()
    }

    fun removeTv(host: String) {
        if (_savedTv.value?.host == host) disconnect()
        store.remove(host)
        refreshedCurrent()
    }

    private fun refreshedCurrent(): SavedTv? {
        _savedTvs.value = store.all()
        return store.current().also { _savedTv.value = it }
    }

    private suspend fun onConnected(host: String) {
        when (_brand.value) {
            Brand.LG -> {
                // Guardamos las MAC para poder encender el TV después (Wake-on-LAN).
                runCatching {
                    val info = lg.request("com.webos.service.connectionmanager/getinfo")
                    val macs = listOf("wiredInfo", "wifiInfo").mapNotNull { iface ->
                        info.optJSONObject(iface)?.optString("macAddress")?.let { WakeOnLan.normalizeMac(it) }
                    }
                    if (macs.isNotEmpty()) store.saveMac(host, macs.joinToString(","))
                }
                loadApps()
                loadInputs()
            }
            Brand.ANDROID_TV -> {
                atv.lastMac?.let { WakeOnLan.normalizeMac(it) }?.let { store.saveMac(host, it) }
                _apps.value = ANDROID_TV_APPS
                _inputs.value = emptyList()
            }
        }
        refreshedCurrent()
    }

    // ------------------------------------------------------------ encendido

    fun powerOff() {
        when (_brand.value) {
            Brand.LG -> ssap("system/turnOff")
            Brand.ANDROID_TV -> atvKey(AtvKeys.POWER)
        }
    }

    fun powerOn(host: String? = _savedTv.value?.host) {
        val saved = _savedTvs.value.firstOrNull { it.host == host }
        val macs = saved?.mac?.split(",")?.filter { it.isNotBlank() }.orEmpty()
        if (saved == null) return
        if (_waking.value) return
        viewModelScope.launch {
            _waking.value = true
            if (saved.brand == Brand.LG) atv.disconnect() else lg.disconnect()
            store.setCurrent(saved.host)
            refreshedCurrent()
            try {
                // Android TV en reposo suele seguir en la red: basta con conectar y pulsar POWER.
                if (saved.brand == Brand.ANDROID_TV && tryConnectQuietly(saved)) {
                    atvKey(AtvKeys.POWER)
                    return@launch
                }
                if (macs.isEmpty()) {
                    say("Primero conéctate una vez con el TV encendido para guardar su dirección MAC")
                    return@launch
                }
                macs.forEach { WakeOnLan.wake(it, saved.host) }
                say("Encendiendo el televisor…")
                repeat(10) {
                    delay(2500)
                    if (tryConnectQuietly(saved)) return@launch
                    macs.forEach { WakeOnLan.wake(it, saved.host) }
                }
                say("El televisor no respondió. Activa el encendido por red (Wi-Fi) en su configuración.")
            } finally {
                _waking.value = false
            }
        }
    }

    private suspend fun tryConnectQuietly(saved: SavedTv): Boolean {
        _brand.value = saved.brand
        if (connState.value is ConnState.Connected) return true
        return runCatching {
            when (saved.brand) {
                Brand.LG -> {
                    val key = lg.connect(saved.host, store.clientKey(saved.host))
                    store.save(saved.host, saved.name, saved.brand, key)
                }
                Brand.ANDROID_TV -> atv.connect(saved.host)
            }
            onConnected(saved.host)
        }.isSuccess
    }

    // ------------------------------------------------------------ teclas

    fun press(key: Key) {
        when (_brand.value) {
            Brand.LG -> pressLg(key)
            Brand.ANDROID_TV -> ATV_KEYS[key]?.let { atvKey(it) }
        }
    }

    private fun pressLg(key: Key) {
        when (key) {
            Key.VOL_UP -> ssap("audio/volumeUp")
            Key.VOL_DOWN -> ssap("audio/volumeDown")
            Key.CH_UP -> ssap("tv/channelUp")
            Key.CH_DOWN -> ssap("tv/channelDown")
            else -> LG_KEYS[key]?.let { lgButton(it) }
        }
    }

    private fun lgButton(name: String) {
        try {
            if (!lg.button(name)) say("No se pudo enviar el botón")
        } catch (e: Exception) {
            say(e.message ?: "Error")
        }
    }

    private fun atvKey(code: Int) {
        try {
            atv.key(code)
        } catch (e: Exception) {
            say(e.message ?: "Error")
            reconnectIfNeeded()
        }
    }

    // ------------------------------------------------------------ apps y entradas

    fun loadApps() {
        if (_brand.value == Brand.ANDROID_TV) {
            _apps.value = ANDROID_TV_APPS
            return
        }
        viewModelScope.launch {
            runCatching {
                val res = lg.request("com.webos.applicationManager/listLaunchPoints")
                val arr = res.optJSONArray("launchPoints")
                _apps.value = buildList {
                    if (arr != null) for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id")
                        if (id.isNotBlank()) add(TvApp(id, o.optString("title").ifBlank { id }))
                    }
                }
            }.onFailure { say("No se pudieron leer las apps: ${it.message}") }
        }
    }

    fun launchApp(id: String) {
        when (_brand.value) {
            Brand.LG -> ssap("system.launcher/launch", JSONObject().put("id", id))
            Brand.ANDROID_TV -> try {
                // id es un enlace (https://…) o un nombre de paquete.
                atv.launch(if (id.contains("://")) id else "market://launch?id=$id")
            } catch (e: Exception) {
                say(e.message ?: "Error")
            }
        }
    }

    fun loadInputs() {
        if (_brand.value != Brand.LG) return
        viewModelScope.launch {
            runCatching {
                val res = lg.request("tv/getExternalInputList")
                val arr = res.optJSONArray("devices")
                _inputs.value = buildList {
                    if (arr != null) for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id")
                        if (id.isNotBlank()) add(TvInput(id, o.optString("label").ifBlank { id }, o.optBoolean("connected")))
                    }
                }
            }.onFailure { say("No se pudieron leer las entradas: ${it.message}") }
        }
    }

    fun switchInput(id: String) = ssap("tv/switchInput", JSONObject().put("inputId", id))

    fun liveTv() = launchApp("com.webos.app.livetv")

    // ------------------------------------------------------------ teclado

    fun sendText(text: String) {
        if (text.isEmpty()) return
        when (_brand.value) {
            Brand.LG -> ssap("com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 0))
            Brand.ANDROID_TV -> try {
                atv.text(text)
            } catch (e: Exception) {
                say(e.message ?: "Error")
            }
        }
    }

    fun sendEnter() {
        when (_brand.value) {
            Brand.LG -> ssap("com.webos.service.ime/sendEnterKey")
            Brand.ANDROID_TV -> atvKey(AtvKeys.ENTER)
        }
    }

    fun sendBackspace(count: Int = 1) {
        when (_brand.value) {
            Brand.LG -> ssap("com.webos.service.ime/deleteCharacters", JSONObject().put("count", count))
            Brand.ANDROID_TV -> repeat(count) { atvKey(AtvKeys.DEL) }
        }
    }

    // ------------------------------------------------------------ puntero (sólo LG)

    fun pointerMove(dx: Int, dy: Int) = runCatching { lg.move(dx, dy) }
    fun pointerClick() = runCatching { lg.click() }
    fun pointerScroll(dy: Int) = runCatching { lg.scroll(0, dy) }

    // ------------------------------------------------------------ util

    private fun ssap(uri: String, payload: JSONObject? = null) {
        viewModelScope.launch {
            try {
                lg.request(uri, payload)
            } catch (e: Exception) {
                if (e !is CancellationException) say(e.message ?: "Error")
            }
        }
    }

    private fun say(msg: String) {
        _messages.tryEmit(msg)
    }

    override fun onCleared() {
        lg.disconnect()
        atv.close()
    }

    companion object {
        private val LG_KEYS = mapOf(
            Key.UP to "UP", Key.DOWN to "DOWN", Key.LEFT to "LEFT", Key.RIGHT to "RIGHT",
            Key.OK to "ENTER", Key.BACK to "BACK", Key.HOME to "HOME", Key.EXIT to "EXIT",
            Key.MENU to "MENU", Key.INFO to "INFO", Key.GUIDE to "GUIDE", Key.MUTE to "MUTE",
            Key.PLAY to "PLAY", Key.PAUSE to "PAUSE", Key.STOP to "STOP",
            Key.REWIND to "REWIND", Key.FAST_FORWARD to "FASTFORWARD",
            Key.RED to "RED", Key.GREEN to "GREEN", Key.YELLOW to "YELLOW", Key.BLUE to "BLUE",
            Key.D0 to "0", Key.D1 to "1", Key.D2 to "2", Key.D3 to "3", Key.D4 to "4",
            Key.D5 to "5", Key.D6 to "6", Key.D7 to "7", Key.D8 to "8", Key.D9 to "9",
            Key.DASH to "DASH", Key.LIST to "LIST",
        )

        private val ATV_KEYS = mapOf(
            Key.UP to AtvKeys.UP, Key.DOWN to AtvKeys.DOWN, Key.LEFT to AtvKeys.LEFT, Key.RIGHT to AtvKeys.RIGHT,
            Key.OK to AtvKeys.CENTER, Key.BACK to AtvKeys.BACK, Key.HOME to AtvKeys.HOME, Key.EXIT to AtvKeys.BACK,
            Key.MENU to AtvKeys.SETTINGS, Key.INFO to AtvKeys.INFO, Key.INPUT to AtvKeys.TV_INPUT,
            Key.GUIDE to AtvKeys.GUIDE, Key.LIST to AtvKeys.TV,
            Key.VOL_UP to AtvKeys.VOLUME_UP, Key.VOL_DOWN to AtvKeys.VOLUME_DOWN, Key.MUTE to AtvKeys.VOLUME_MUTE,
            Key.CH_UP to AtvKeys.CHANNEL_UP, Key.CH_DOWN to AtvKeys.CHANNEL_DOWN,
            Key.PLAY to AtvKeys.MEDIA_PLAY, Key.PAUSE to AtvKeys.MEDIA_PAUSE, Key.STOP to AtvKeys.MEDIA_STOP,
            Key.REWIND to AtvKeys.MEDIA_REWIND, Key.FAST_FORWARD to AtvKeys.MEDIA_FAST_FORWARD,
            Key.RED to AtvKeys.RED, Key.GREEN to AtvKeys.GREEN, Key.YELLOW to AtvKeys.YELLOW, Key.BLUE to AtvKeys.BLUE,
        ) + (0..9).associate { Key.valueOf("D$it") to AtvKeys.D0 + it }

        /** Apps habituales en Google TV / Android TV (se abren por enlace o por paquete). */
        val ANDROID_TV_APPS = listOf(
            TvApp("https://www.netflix.com/title", "Netflix"),
            TvApp("https://www.youtube.com", "YouTube"),
            TvApp("https://app.primevideo.com", "Prime Video"),
            TvApp("https://www.disneyplus.com", "Disney+"),
            TvApp("https://play.max.com", "Max"),
            TvApp("com.spotify.tv.android", "Spotify"),
            TvApp("com.cbs.ott", "Paramount+"),
            TvApp("com.apple.atve.androidtv.appletv", "Apple TV"),
            TvApp("com.google.android.youtube.tvmusic", "YouTube Music"),
            TvApp("com.plexapp.android", "Plex"),
            TvApp("com.google.android.tv", "TV en vivo"),
            TvApp("com.android.vending", "Play Store"),
        )
    }
}
