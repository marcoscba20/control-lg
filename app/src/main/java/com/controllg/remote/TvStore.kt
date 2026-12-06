package com.controllg.remote

import android.content.Context

data class SavedTv(val host: String, val name: String, val clientKey: String?, val mac: String?)

/** Guarda el último televisor usado y su clave de emparejamiento. */
class TvStore(context: Context) {
    private val prefs = context.getSharedPreferences("tv", Context.MODE_PRIVATE)

    fun load(): SavedTv? {
        val host = prefs.getString("host", null) ?: return null
        return SavedTv(
            host = host,
            name = prefs.getString("name", null) ?: host,
            clientKey = prefs.getString("key_$host", null),
            mac = prefs.getString("mac_$host", null),
        )
    }

    fun clientKey(host: String): String? = prefs.getString("key_$host", null)

    fun save(host: String, name: String, clientKey: String?) {
        val editor = prefs.edit()
            .putString("host", host)
            .putString("name", name)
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
