package com.controllg.remote

import android.content.Context
import com.controllg.remote.core.Brand
import org.json.JSONArray
import org.json.JSONObject

data class SavedTv(
    val host: String,
    val name: String,
    val brand: Brand,
    val clientKey: String?,
    val mac: String?,
)

/**
 * Lista de televisores de la casa. Por cada uno guarda nombre, marca, clave de
 * emparejamiento (LG) y dirección MAC (para encenderlo). "host" es el TV elegido.
 */
class TvStore(context: Context) {
    private val prefs = context.getSharedPreferences("tv", Context.MODE_PRIVATE)

    init {
        migrateSingleTv()
    }

    fun all(): List<SavedTv> = entries().map { (host, name) -> build(host, name) }

    fun current(): SavedTv? {
        val host = prefs.getString("host", null) ?: return null
        return all().firstOrNull { it.host == host }
    }

    fun setCurrent(host: String?) {
        prefs.edit().apply { if (host == null) remove("host") else putString("host", host) }.apply()
    }

    fun brand(host: String): Brand =
        runCatching { Brand.valueOf(prefs.getString("brand_$host", null) ?: "LG") }.getOrDefault(Brand.LG)

    fun clientKey(host: String): String? = prefs.getString("key_$host", null)

    /** Agrega o actualiza un TV y lo deja como elegido. Si ya existía, conserva su nombre. */
    fun save(host: String, name: String, brand: Brand, clientKey: String?) {
        val list = entries().toMutableList()
        if (list.none { it.first == host }) list += host to name
        val editor = prefs.edit()
            .putString("tvs", toJson(list))
            .putString("host", host)
            .putString("brand_$host", brand.name)
        if (clientKey != null) editor.putString("key_$host", clientKey)
        editor.apply()
    }

    fun rename(host: String, name: String) {
        val clean = name.trim().ifEmpty { return }
        val list = entries().map { if (it.first == host) host to clean else it }
        prefs.edit().putString("tvs", toJson(list)).apply()
    }

    fun remove(host: String) {
        val list = entries().filter { it.first != host }
        val editor = prefs.edit()
            .putString("tvs", toJson(list))
            .remove("brand_$host")
            .remove("key_$host")
            .remove("mac_$host")
        if (prefs.getString("host", null) == host) editor.remove("host")
        editor.apply()
    }

    fun saveMac(host: String, mac: String) {
        prefs.edit().putString("mac_$host", mac).apply()
    }

    private fun build(host: String, name: String) = SavedTv(
        host = host,
        name = name,
        brand = brand(host),
        clientKey = prefs.getString("key_$host", null),
        mac = prefs.getString("mac_$host", null),
    )

    private fun entries(): List<Pair<String, String>> {
        val arr = runCatching { JSONArray(prefs.getString("tvs", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val host = o.optString("host").ifBlank { return@mapNotNull null }
            host to o.optString("name").ifBlank { host }
        }
    }

    private fun toJson(list: List<Pair<String, String>>): String =
        JSONArray().apply { list.forEach { (h, n) -> put(JSONObject().put("host", h).put("name", n)) } }.toString()

    /** La versión anterior guardaba un solo televisor: lo pasamos a la lista. */
    private fun migrateSingleTv() {
        if (prefs.contains("tvs")) return
        val host = prefs.getString("host", null)
        val list = if (host != null) listOf(host to (prefs.getString("name", null) ?: host)) else emptyList()
        prefs.edit().putString("tvs", toJson(list)).remove("name").apply()
    }
}
