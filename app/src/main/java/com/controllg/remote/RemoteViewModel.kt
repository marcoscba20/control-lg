package com.controllg.remote

import android.app.Application
import android.content.Context
import android.net.wifi.WifiManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.controllg.remote.core.ConnState
import com.controllg.remote.core.FoundTv
import com.controllg.remote.core.TvDiscovery
import com.controllg.remote.core.WakeOnLan
import com.controllg.remote.core.WebOsClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

data class TvApp(val id: String, val title: String)
data class TvInput(val id: String, val label: String, val connected: Boolean)

class RemoteViewModel(app: Application) : AndroidViewModel(app) {

    private val client = WebOsClient()
    private val store = TvStore(app)

    val connState: StateFlow<ConnState> = client.state

    private val _savedTv = MutableStateFlow(store.load())
    val savedTv: StateFlow<SavedTv?> = _savedTv.asStateFlow()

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

    init {
        // Si hay un TV guardado, MainActivity.onStart() reconecta; si no, buscamos en la red.
        if (_savedTv.value == null) scan()
    }

    // ------------------------------------------------------------ conexión

    fun scan() {
        if (_scanning.value) return
        viewModelScope.launch {
            _scanning.value = true
            val wifi = getApplication<Application>().applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("lgremote-ssdp").apply { setReferenceCounted(false) }
            try {
                lock.acquire()
                _found.value = TvDiscovery.search()
            } catch (e: Exception) {
                say("No se pudo buscar en la red: ${e.message}")
            } finally {
                runCatching { lock.release() }
                _scanning.value = false
            }
        }
    }

    fun connect(host: String, name: String = host, silent: Boolean = false) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
            try {
                val key = client.connect(cleanHost, store.clientKey(cleanHost))
                store.save(cleanHost, name, key)
                _savedTv.value = store.load()
                onConnected(cleanHost)
            } catch (e: Exception) {
                if (!silent && e !is kotlinx.coroutines.CancellationException) say(e.message ?: "Error al conectar")
            }
        }
    }

    fun reconnectIfNeeded() {
        val saved = _savedTv.value ?: return
        when (connState.value) {
            is ConnState.Connected, is ConnState.Connecting, is ConnState.WaitingForPairing -> Unit
            else -> connect(saved.host, saved.name, silent = true)
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        client.disconnect()
    }

    /** Desconecta y vuelve a la pantalla de búsqueda. */
    fun changeTv() {
        disconnect()
        store.forgetCurrent()
        _savedTv.value = null
        _apps.value = emptyList()
        _inputs.value = emptyList()
        scan()
    }

    private suspend fun onConnected(host: String) {
        // Guardamos las MAC para poder encender el TV después (Wake-on-LAN).
        runCatching {
            val info = client.request("com.webos.service.connectionmanager/getinfo")
            val macs = listOf("wiredInfo", "wifiInfo").mapNotNull { iface ->
                info.optJSONObject(iface)?.optString("macAddress")?.let { WakeOnLan.normalizeMac(it) }
            }
            if (macs.isNotEmpty()) {
                store.saveMac(host, macs.joinToString(","))
                _savedTv.value = store.load()
            }
        }
        loadApps()
        loadInputs()
    }

    // ------------------------------------------------------------ encendido

    fun powerOff() = ssap("system/turnOff")

    fun powerOn() {
        val saved = _savedTv.value
        val macs = saved?.mac?.split(",")?.filter { it.isNotBlank() }.orEmpty()
        if (saved == null || macs.isEmpty()) {
            say("Primero conéctate una vez con el TV encendido para guardar su dirección MAC")
            return
        }
        if (_waking.value) return
        viewModelScope.launch {
            _waking.value = true
            try {
                macs.forEach { WakeOnLan.wake(it, saved.host) }
                say("Encendiendo el televisor…")
                // El TV tarda unos segundos en aceptar conexiones.
                repeat(10) {
                    delay(2500)
                    if (client.isConnected) return@launch
                    runCatching {
                        val key = client.connect(saved.host, store.clientKey(saved.host))
                        store.save(saved.host, saved.name, key)
                        onConnected(saved.host)
                    }
                    if (client.isConnected) return@launch
                    macs.forEach { WakeOnLan.wake(it, saved.host) }
                }
                say("El televisor no respondió. Activa \"Encender con Wi-Fi\" en su configuración.")
            } finally {
                _waking.value = false
            }
        }
    }

    // ------------------------------------------------------------ control

    fun button(name: String) {
        try {
            if (!client.button(name)) say("No se pudo enviar el botón")
        } catch (e: Exception) {
            say(e.message ?: "Error")
        }
    }

    fun volumeUp() = ssap("audio/volumeUp")
    fun volumeDown() = ssap("audio/volumeDown")
    fun mute() = button("MUTE")
    fun channelUp() = ssap("tv/channelUp")
    fun channelDown() = ssap("tv/channelDown")

    // ------------------------------------------------------------ apps y entradas

    fun loadApps() {
        viewModelScope.launch {
            runCatching {
                val res = client.request("com.webos.applicationManager/listLaunchPoints")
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

    fun launchApp(id: String) = ssap("system.launcher/launch", JSONObject().put("id", id))

    fun loadInputs() {
        viewModelScope.launch {
            runCatching {
                val res = client.request("tv/getExternalInputList")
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
        ssap("com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 0))
    }

    fun sendEnter() = ssap("com.webos.service.ime/sendEnterKey")

    fun sendBackspace(count: Int = 1) =
        ssap("com.webos.service.ime/deleteCharacters", JSONObject().put("count", count))

    // ------------------------------------------------------------ puntero

    fun pointerMove(dx: Int, dy: Int) = runCatching { client.move(dx, dy) }
    fun pointerClick() = runCatching { client.click() }
    fun pointerScroll(dy: Int) = runCatching { client.scroll(0, dy) }

    // ------------------------------------------------------------ util

    private fun ssap(uri: String, payload: JSONObject? = null) {
        viewModelScope.launch {
            try {
                client.request(uri, payload)
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) say(e.message ?: "Error")
            }
        }
    }

    private fun say(msg: String) {
        _messages.tryEmit(msg)
    }

    override fun onCleared() {
        client.disconnect()
    }
}
