package com.controllg.remote

import android.content.Context
import com.controllg.remote.core.Brand

data class SavedTv(
    val host: String,
    val name: String,
    val brand: Brand,
    val clientKey: String?,
    val mac: String?,
)

/** Guarda el último televisor usado, su marca y su clave de emparejamiento. */
class TvStore(context: Context) {
    private val prefs = context.getSharedPreferences("tv", Context.MODE_PRIVATE)

    fun load(): SavedTv? {
        val host = prefs.getString("host", null) ?: return null
        return SavedTv(
            host = host,
            name = prefs.getString("name", null) ?: host,
            brand = brand(host),
            clientKey = prefs.getString("key_$host", null),
            mac = prefs.getString("mac_$host", null),
        )
    }

    fun brand(host: String): Brand =
        runCatching { Brand.valueOf(prefs.getString("brand_$host", null) ?: "LG") }.getOrDefault(Brand.LG)

    fun clientKey(host: String): String? = prefs.getString("key_$host", null)

    fun save(host: String, name: String, brand: Brand, clientKey: String?) {
        val editor = prefs.edit()
            .putString("host", host)
            .putString("name", name)
            .putString("brand_$host", brand.name)
        if (clientKey != null) editor.putString("key_$host", clientKey)
        editor.apply()
    }

    fun saveMac(host: String, mac: String) {
        prefs.edit().putString("mac_$host", mac).apply()
    }

    fun forgetCurrent() {
        prefs.edit().remove("host").remove("name").apply()
    }
}
