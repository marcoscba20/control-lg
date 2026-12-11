package com.controllg.remote.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL

enum class Brand { LG, ANDROID_TV }

/**
 * Televisor encontrado en la red. [uuid]: identificador fijo que anuncia el TV
 * (LG: el "uuid:" del USN de SSDP); sirve para reconocerlo aunque cambie de IP.
 */
data class FoundTv(val host: String, val name: String, val brand: Brand = Brand.LG, val uuid: String? = null)

/** Busca televisores LG webOS en la red local mediante SSDP (UPnP). */
object TvDiscovery {

    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private val SEARCH_TARGETS = listOf(
        "urn:lge-com:service:webos-second-screen:1",
        "urn:dial-multiscreen-org:service:dial:1",
    )

    suspend fun search(timeoutMs: Int = 3500): List<FoundTv> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, String?>() // host -> LOCATION
        val uuids = mutableMapOf<String, String>() // host -> uuid
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(0))
            socket.broadcast = true
            val group = InetAddress.getByName(SSDP_ADDRESS)
            repeat(2) {
                for (st in SEARCH_TARGETS) {
                    val msg = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\n" +
                            "ST: $st\r\n\r\n"
                        ).toByteArray()
                    socket.send(DatagramPacket(msg, msg.size, group, SSDP_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (true) {
                val remaining = (deadline - System.currentTimeMillis()).toInt()
                if (remaining <= 0) break
                socket.soTimeout = remaining
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val text = String(packet.data, 0, packet.length)
                val headers = parseHeaders(text)
                val isLg = headers["st"]?.contains("lge-com", true) == true ||
                    headers["server"]?.contains("webos", true) == true ||
                    headers["usn"]?.contains("lge", true) == true
                if (!isLg) continue
                val host = packet.address.hostAddress ?: continue
                if (host !in found || found[host] == null) found[host] = headers["location"]
                // Sólo el uuid del servicio webOS: el de DIAL puede ser otro dispositivo lógico.
                if (headers["st"]?.contains("webos-second-screen", true) == true ||
                    headers["usn"]?.contains("webos-second-screen", true) == true
                ) {
                    uuidFromUsn(headers["usn"])?.let { uuids[host] = it }
                }
            }
        }

        coroutineScope {
            found.map { (host, location) ->
                async {
                    FoundTv(host, location?.let { fetchFriendlyName(it) } ?: "LG TV ($host)", Brand.LG, uuids[host])
                }
            }.awaitAll()
        }
    }

    /** "uuid:1234-abcd::urn:lge-com:..." -> "1234-abcd" */
    fun uuidFromUsn(usn: String?): String? =
        usn?.substringAfter("uuid:", "")?.substringBefore("::")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun parseHeaders(text: String): Map<String, String> =
        text.split("\r\n", "\n").mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
        }.toMap()

    private fun fetchFriendlyName(location: String): String? = runCatching {
        val conn = URL(location).openConnection() as HttpURLConnection
        conn.connectTimeout = 1500
        conn.readTimeout = 1500
        try {
            val xml = conn.inputStream.bufferedReader().use { it.readText() }
            Regex("<friendlyName>(.*?)</friendlyName>", RegexOption.DOT_MATCHES_ALL)
                .find(xml)?.groupValues?.get(1)?.trim()
                ?.replace("&amp;", "&")
                ?.takeIf { it.isNotBlank() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
