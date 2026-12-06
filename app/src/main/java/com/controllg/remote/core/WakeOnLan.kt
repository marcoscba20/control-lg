package com.controllg.remote.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Enciende el televisor con un "paquete mágico" Wake-on-LAN.
 * Requiere activar en el TV: Configuración > General > Dispositivos >
 * "Encender con Wi-Fi" / "LG Connect Apps" / "Mobile TV On" (según el modelo).
 */
object WakeOnLan {

    fun normalizeMac(mac: String): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length != 12 || hex.any { it !in "0123456789ABCDEF" }) return null
        return hex.chunked(2).joinToString(":")
    }

    fun magicPacket(mac: String): ByteArray {
        val normalized = normalizeMac(mac) ?: throw IllegalArgumentException("MAC inválida: $mac")
        val macBytes = normalized.split(":").map { it.toInt(16).toByte() }.toByteArray()
        return ByteArray(6) { 0xFF.toByte() } + (0 until 16).flatMap { macBytes.asList() }.toByteArray()
    }

    /** @param tvHost IP conocida del televisor, para enviar también al broadcast de su subred (/24). */
    suspend fun wake(mac: String, tvHost: String?) = withContext(Dispatchers.IO) {
        val packet = magicPacket(mac)
        val targets = buildList {
            add("255.255.255.255")
            tvHost?.split(".")?.takeIf { it.size == 4 }?.let { add("${it[0]}.${it[1]}.${it[2]}.255") }
            tvHost?.let { add(it) }
        }
        DatagramSocket().use { socket ->
            socket.broadcast = true
            repeat(3) {
                for (target in targets) {
                    for (port in intArrayOf(9, 7)) {
                        runCatching {
                            socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName(target), port))
                        }
                    }
                }
                delay(100)
            }
        }
    }
}
