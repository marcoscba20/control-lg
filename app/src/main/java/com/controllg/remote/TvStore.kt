package com.controllg.remote

import android.content.Context
import com.controllg.remote.core.Brand
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Un televisor guardado.
 *
 * La IP ([host]) NO identifica al televisor: el router la asigna por DHCP y puede
 * cambiar cada vez que se reinicia. Al TV lo identifican [id] (interno de la app),
 * su dirección [mac] y, en los LG, el [uuid] que anuncia en la red (SSDP).
 * Si la IP guardada deja de responder, la app busca el TV en la red por esos datos
 * y actualiza la IP sola. [host] vacío = IP desconocida (hay que buscarlo).
 */
data class SavedTv(
    val id: String,
    val host: String,
    val name: String,
    val brand: Brand,
    val clientKey: String?,
    /** Una o más MAC separadas por coma (cable y Wi-Fi). */
    val mac: String?,
    val uuid: String?,
) {
    val macs: Set<String> get() = mac?.split(",")?.map { it.trim().uppercase() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
}

class TvStore(context: Context) {
    private val prefs = context.getSharedPreferences("tv", Context.MODE_PRIVATE)

    init {
        migrateHostKeyed()
    }

    fun all(): List<SavedTv> = read()

    fun byId(id: String): SavedTv? = read().firstOrNull { it.id == id }

    fun current(): SavedTv? {
        val id = prefs.getString("current", null) ?: return null
        return byId(id)
    }

    fun setCurrent(id: String?) {
        prefs.edit().apply { if (id == null) remove("current") else putString("current", id) }.apply()
    }

    /** Crea un televisor nuevo y lo deja como elegido. */
    fun add(host: String, name: String, brand: Brand): SavedTv {
        val tv = SavedTv(UUID.randomUUID().toString(), host, name, brand, null, null, null)
        write(read() + tv)
        setCurrent(tv.id)
        return tv
    }

    fun update(id: String, change: (SavedTv) -> SavedTv): SavedTv? {
        var result: SavedTv? = null
        write(read().map { if (it.id == id) change(it).also { n -> result = n } else it })
        return result
    }

    /**
     * Confirma que el televisor [id] está ahora en [host]. Una IP pertenece a un solo
     * equipo a la vez: si otro TV guardado tenía esa IP, ya no es suya (queda "sin IP"
     * y se buscará en la red la próxima vez).
     */
    fun claimHost(id: String, host: String) {
        write(
            read().map {
                when {
                    it.id == id -> it.copy(host = host)
                    it.host == host -> it.copy(host = "")
                    else -> it
                }
            },
        )
    }

    fun rename(id: String, name: String) {
        val clean = name.trim().ifEmpty { return }
        update(id) { it.copy(name = clean) }
    }

    fun remove(id: String) {
        write(read().filter { it.id != id })
        if (prefs.getString("current", null) == id) setCurrent(null)
    }

    /** Une dos entradas que resultaron ser el mismo televisor: queda [keep], se borra [drop]. */
    fun merge(keep: String, drop: String) {
        val dropped = byId(drop) ?: return
        update(keep) {
            it.copy(
                host = dropped.host.ifBlank { it.host },
                clientKey = dropped.clientKey ?: it.clientKey,
                mac = (it.macs + dropped.macs).joinToString(",").ifEmpty { null },
                uuid = it.uuid ?: dropped.uuid,
            )
        }
        val wasCurrent = prefs.getString("current", null) == drop
        write(read().filter { it.id != drop })
        if (wasCurrent) setCurrent(keep)
    }

    // ------------------------------------------------------------ JSON

    private fun read(): List<SavedTv> {
        val arr = runCatching { JSONArray(prefs.getString("tvs2", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { return@mapNotNull null }
            SavedTv(
                id = id,
                host = o.optString("host"),
                name = o.optString("name").ifBlank { o.optString("host") },
                brand = runCatching { Brand.valueOf(o.optString("brand")) }.getOrDefault(Brand.LG),
                clientKey = o.optString("key").ifBlank { null },
                mac = o.optString("mac").ifBlank { null },
                uuid = o.optString("uuid").ifBlank { null },
            )
        }
    }

    private fun write(list: List<SavedTv>) {
        val arr = JSONArray()
        list.forEach { tv ->
            arr.put(
                JSONObject()
                    .put("id", tv.id)
                    .put("host", tv.host)
                    .put("name", tv.name)
                    .put("brand", tv.brand.name)
                    .put("key", tv.clientKey ?: "")
                    .put("mac", tv.mac ?: "")
                    .put("uuid", tv.uuid ?: ""),
            )
        }
        prefs.edit().putString("tvs2", arr.toString()).apply()
    }

    /**
     * Versiones anteriores guardaban los televisores indexados por IP ("tvs" + claves
     * "brand_IP", "key_IP", "mac_IP"; y antes aún, un único "host"). Se pasan al formato nuevo.
     */
    private fun migrateHostKeyed() {
        if (prefs.contains("tvs2")) return
        val old = mutableListOf<Pair<String, String>>()
        val arr = runCatching { JSONArray(prefs.getString("tvs", null) ?: "[]") }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val host = o.optString("host")
            if (host.isBlank()) continue
            old += host to o.optString("name").ifBlank { host }
        }
        val oldCurrent = prefs.getString("host", null)
        if (old.isEmpty() && oldCurrent != null) old += oldCurrent to (prefs.getString("name", null) ?: oldCurrent)

        var currentId: String? = null
        val migrated = old.map { (host, name) ->
            SavedTv(
                id = UUID.randomUUID().toString(),
                host = host,
                name = name,
                brand = runCatching { Brand.valueOf(prefs.getString("brand_$host", null) ?: "LG") }.getOrDefault(Brand.LG),
                clientKey = prefs.getString("key_$host", null),
                mac = prefs.getString("mac_$host", null),
                uuid = null,
            ).also { if (host == oldCurrent) currentId = it.id }
        }
        write(migrated)
        setCurrent(currentId)
    }
}
