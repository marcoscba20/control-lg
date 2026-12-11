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
import kotlinx.coroutines.coroutineScope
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

    /** Emparejamiento Android TV en curso: [id] null = televisor nuevo. */
    private data class PendingPair(val id: String?, val host: String, val name: String)
    private var pending: PendingPair? = null

    init {
        // Si hay un TV guardado, MainActivity.onStart() reconecta; si no, buscamos en la red.
        if (_savedTv.value == null) scan()
    }

    // ------------------------------------------------------------ búsqueda

    fun scan() {
        if (_scanning.value) return
        viewModelScope.launch {
            try {
                discover()
            } catch (e: Exception) {
                if (e !is CancellationException) say("No se pudo buscar en la red: ${e.message}")
            }
        }
    }

    /** Busca televisores LG (SSDP) y Android TV (mDNS) en la red local. */
    private suspend fun discover(): List<FoundTv> {
        val ctx = getApplication<Application>().applicationContext
        val wifi = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("lgremote-discovery").apply { setReferenceCounted(false) }
        _scanning.value = true
        try {
            lock.acquire()
            val all = coroutineScope {
                val lgTvs = async { runCatching { TvDiscovery.search() }.getOrDefault(emptyList()) }
                val androidTvs = async { runCatching { AtvDiscovery(ctx).search() }.getOrDefault(emptyList()) }
                androidTvs.await() + lgTvs.await()
            }.distinctBy { it.host }
            _found.value = all
            return all
        } finally {
            runCatching { lock.release() }
            _scanning.value = false
        }
    }

    /**
     * El televisor guardado no responde en su IP (el router le dio otra): lo buscamos
     * en la red por su identidad y, si aparece, actualizamos la IP guardada.
     */
    private suspend fun relocate(tv: SavedTv): SavedTv? {
        val found = runCatching { discover() }.getOrDefault(emptyList())
        val candidates = found.filter { it.brand == tv.brand && it.host != tv.host }
        val others = store.all().filter { it.id != tv.id }

        // 1) LG: el uuid que anuncia por SSDP no cambia nunca.
        tv.uuid?.let { u -> candidates.firstOrNull { it.uuid == u } }?.let { return moveTo(tv, it.host) }

        // 2) Android TV: la MAC está en su certificado; se lee sin emparejar ni molestar en pantalla.
        if (tv.brand == Brand.ANDROID_TV && tv.macs.isNotEmpty()) {
            for (c in candidates) {
                val mac = atv.probeMac(c.host)?.let { WakeOnLan.normalizeMac(it) } ?: continue
                if (mac in tv.macs) return moveTo(tv, c.host)
            }
        }

        // 3) Sin dato seguro: si hay un único TV de esa marca que no es de otro guardado,
        //    probamos con ése (al conectar se verifica la MAC).
        val free = candidates.filter { c ->
            (tv.uuid == null || c.uuid == null) &&
                others.none { o -> (o.uuid != null && o.uuid == c.uuid) || o.host == c.host }
        }
        return free.singleOrNull()?.let { moveTo(tv, it.host) }
    }

    private fun moveTo(tv: SavedTv, host: String): SavedTv? {
        store.claimHost(tv.id, host)
        refreshedCurrent()
        return store.byId(tv.id)
    }

    // ------------------------------------------------------------ conexión

    /** Conectar a un televisor encontrado en la búsqueda. */
    fun connectFound(tv: FoundTv) = connect(tv.host, tv.name, tv.brand, tv.uuid)

    /** Conectar por IP (búsqueda o escrita a mano). Si ya lo teníamos guardado, se reutiliza. */
    fun connect(host: String, name: String = host, brand: Brand, uuid: String? = null) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return
        val all = store.all()
        val known = uuid?.let { u -> all.firstOrNull { it.uuid == u } }
            ?: all.firstOrNull { it.host == cleanHost && it.brand == brand }
        if (known != null) {
            if (known.host != cleanHost) store.claimHost(known.id, cleanHost)
            connectSaved(known.id, silent = false, allowRelocate = false)
            return
        }
        prepare(brand)
        connectJob = viewModelScope.launch {
            try {
                when (brand) {
                    Brand.LG -> {
                        val key = lg.connect(cleanHost, null)
                        finishConnected(store.add(cleanHost, name, brand).copy(uuid = uuid), key)
                    }
                    Brand.ANDROID_TV -> {
                        try {
                            atv.connect(cleanHost)
                        } catch (e: NeedsPairingException) {
                            pending = PendingPair(null, cleanHost, name)
                            atv.startPairing(cleanHost) // el TV muestra el código
                            return@launch
                        }
                        finishConnected(store.add(cleanHost, name, brand), null)
                    }
                }
            } catch (e: Exception) {
                if (e !is CancellationException) say(e.message ?: "Error al conectar")
            }
        }
    }

    /**
     * Conecta a un televisor guardado. Si no responde en la IP conocida, lo busca en
     * la red (puede haber cambiado de IP) y reintenta en la nueva.
     */
    fun connectSaved(id: String, silent: Boolean = false, allowRelocate: Boolean = true) {
        val tv0 = store.byId(id) ?: return
        store.setCurrent(id)
        refreshedCurrent()
        prepare(tv0.brand)
        connectJob = viewModelScope.launch {
            var tv = tv0
            try {
                var key: String? = null
                var failure: Exception? = null
                if (tv.host.isBlank()) {
                    failure = TvException("Todavía no se sabe la IP de \"${tv.name}\"")
                } else {
                    try {
                        key = attempt(tv)
                    } catch (e: NeedsPairingException) {
                        // Un Android TV ya emparejado que "no nos conoce": seguramente en esa IP hay otro equipo.
                        if (tv.macs.isEmpty() || !allowRelocate) {
                            if (!silent) startPairing(tv)
                            return@launch
                        }
                        failure = e
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        failure = e
                    }
                }
                if (failure != null) {
                    if (!allowRelocate) throw failure
                    if (!silent) say("Buscando \"${tv.name}\" en la red…")
                    val oldHost = tv.host
                    tv = relocate(tv) ?: throw TvException(
                        "No se encontró \"${tv.name}\" en la red. ¿Está encendido y en la misma Wi-Fi?",
                    )
                    try {
                        key = attempt(tv)
                    } catch (e: NeedsPairingException) {
                        if (!silent) startPairing(tv)
                        return@launch
                    }
                    if (tv.host != oldHost) say("\"${tv.name}\" cambió de IP: ahora es ${tv.host}")
                }
                finishConnected(tv, key)
            } catch (e: Exception) {
                if (!silent && e !is CancellationException) say(e.message ?: "Error al conectar")
            }
        }
    }

    /** Cierra la conexión anterior y deja lista la marca que vamos a usar. */
    private fun prepare(brand: Brand) {
        connectJob?.cancel()
        if (brand == Brand.LG) atv.disconnect() else lg.disconnect()
        _brand.value = brand
    }

    /** Intenta conectar en la IP guardada. Devuelve la client-key (LG). */
    private suspend fun attempt(tv: SavedTv): String? = when (tv.brand) {
        Brand.LG -> lg.connect(tv.host, tv.clientKey)
        Brand.ANDROID_TV -> {
            atv.connect(tv.host)
            null
        }
    }

    private suspend fun startPairing(tv: SavedTv) {
        pending = PendingPair(tv.id, tv.host, tv.name)
        atv.startPairing(tv.host)
    }

    /** Android TV: envía el código que aparece en la pantalla del televisor. */
    fun submitPairingCode(code: String) {
        val state = connState.value as? ConnState.WaitingForCode ?: return
        val p = pending?.takeIf { it.host == state.host } ?: PendingPair(null, state.host, state.host)
        viewModelScope.launch {
            try {
                atv.finishPairing(code)
                val tv = p.id?.let { store.byId(it) } ?: store.add(p.host, p.name, Brand.ANDROID_TV)
                finishConnected(tv.copy(host = p.host), null)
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
            else -> if (!_waking.value) connectSaved(saved.id, silent = true)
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
        if (tv.id == _savedTv.value?.id && connState.value is ConnState.Connected) return
        _apps.value = emptyList()
        _inputs.value = emptyList()
        connectSaved(tv.id)
    }

    fun renameTv(id: String, name: String) {
        store.rename(id, name)
        refreshedCurrent()
    }

    fun removeTv(id: String) {
        if (_savedTv.value?.id == id) disconnect()
        store.remove(id)
        refreshedCurrent()
    }

    private fun refreshedCurrent(): SavedTv? {
        _savedTvs.value = store.all()
        return store.current().also { _savedTv.value = it }
    }

    /**
     * Ya conectados en [tv].host: leemos la MAC del equipo para confirmar qué televisor
     * es de verdad (la IP no alcanza) y la guardamos junto con la clave.
     */
    private suspend fun finishConnected(tv: SavedTv, key: String?) {
        val host = tv.host
        val macs: Set<String> = when (tv.brand) {
            Brand.LG -> runCatching {
                val info = lg.request("com.webos.service.connectionmanager/getinfo")
                listOf("wiredInfo", "wifiInfo").mapNotNull { iface ->
                    info.optJSONObject(iface)?.optString("macAddress")?.let { WakeOnLan.normalizeMac(it) }
                }.toSet()
            }.getOrDefault(emptySet())
            Brand.ANDROID_TV -> setOfNotNull(atv.lastMac?.let { WakeOnLan.normalizeMac(it) })
        }

        val real = if (macs.isEmpty()) null else store.all().firstOrNull { s -> s.macs.any { it in macs } }
        val target: SavedTv = when {
            // En esa IP hay otro televisor que no teníamos guardado: lo agregamos aparte.
            real == null && tv.macs.isNotEmpty() && macs.isNotEmpty() -> {
                val name = _found.value.firstOrNull { it.host == host }?.name ?: "Televisor ($host)"
                say("En $host ahora hay otro televisor: se agregó como \"$name\"")
                store.add(host, name, tv.brand)
            }
            real == null || real.id == tv.id -> tv
            // Es un televisor que ya estaba guardado (con otra IP): unimos las dos entradas.
            tv.macs.isEmpty() && tv.uuid == null -> {
                store.merge(keep = real.id, drop = tv.id)
                real
            }
            else -> real
        }
        store.claimHost(target.id, host)
        store.update(target.id) {
            it.copy(
                clientKey = key ?: it.clientKey,
                mac = (it.macs + macs).joinToString(",").ifEmpty { null },
                uuid = it.uuid ?: tv.uuid?.takeIf { target.id == tv.id },
            )
        }
        store.setCurrent(target.id)
        val saved = refreshedCurrent()

        when (tv.brand) {
            Brand.LG -> {
                if (saved?.uuid == null) learnUuid(target.id, host)
                loadApps()
                loadInputs()
            }
            Brand.ANDROID_TV -> {
                _apps.value = ANDROID_TV_APPS
                _inputs.value = emptyList()
            }
        }
    }

    /** LG: guarda el uuid que el TV anuncia en la red, para reconocerlo si cambia de IP. */
    private fun learnUuid(id: String, host: String) {
        viewModelScope.launch {
            val ctx = getApplication<Application>().applicationContext
            val wifi = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("lgremote-uuid").apply { setReferenceCounted(false) }
            try {
                lock.acquire()
                val uuid = runCatching { TvDiscovery.search(2500) }.getOrDefault(emptyList())
                    .firstOrNull { it.host == host }?.uuid ?: return@launch
                val tv = store.byId(id) ?: return@launch
                if (tv.host == host && tv.uuid == null) {
                    store.update(id) { it.copy(uuid = uuid) }
                    refreshedCurrent()
                }
            } finally {
                runCatching { lock.release() }
            }
        }
    }

    // ------------------------------------------------------------ encendido

    fun powerOff() {
        when (_brand.value) {
            Brand.LG -> ssap("system/turnOff")
            Brand.ANDROID_TV -> atvKey(AtvKeys.POWER)
        }
    }

    fun powerOn(id: String? = _savedTv.value?.id) {
        val start = _savedTvs.value.firstOrNull { it.id == id } ?: return
        if (_waking.value) return
        connectJob?.cancel()
        viewModelScope.launch {
            _waking.value = true
            if (start.brand == Brand.LG) atv.disconnect() else lg.disconnect()
            store.setCurrent(start.id)
            refreshedCurrent()
            var tv = start
            try {
                // Android TV en reposo suele seguir en la red: basta con conectar y pulsar POWER.
                if (tv.brand == Brand.ANDROID_TV) {
                    if (tryConnectQuietly(tv)) {
                        atvKey(AtvKeys.POWER)
                        return@launch
                    }
                    relocate(tv)?.let { moved ->
                        tv = moved
                        if (tryConnectQuietly(tv)) {
                            atvKey(AtvKeys.POWER)
                            return@launch
                        }
                    }
                }
                val macs = tv.macs
                if (macs.isEmpty()) {
                    say("Primero conéctate una vez con el TV encendido para guardar su dirección MAC")
                    return@launch
                }
                // El paquete mágico va por broadcast a la MAC: llega aunque la IP haya cambiado.
                macs.forEach { WakeOnLan.wake(it, tv.host.ifBlank { null }) }
                say("Encendiendo el televisor…")
                repeat(10) { i ->
                    delay(2500)
                    if (tryConnectQuietly(tv)) return@launch
                    // Si no aparece en su IP, puede que el router le haya dado otra: lo buscamos.
                    if (i == 3 || i == 7) relocate(tv)?.let { tv = it }
                    macs.forEach { WakeOnLan.wake(it, tv.host.ifBlank { null }) }
                }
                say("El televisor no respondió. Activa el encendido por red (Wi-Fi) en su configuración.")
            } finally {
                _waking.value = false
            }
        }
    }

    private suspend fun tryConnectQuietly(tv: SavedTv): Boolean {
        _brand.value = tv.brand
        if (connState.value is ConnState.Connected) return true
        if (tv.host.isBlank()) return false
        return runCatching {
            val key = attempt(tv)
            finishConnected(tv, key)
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
