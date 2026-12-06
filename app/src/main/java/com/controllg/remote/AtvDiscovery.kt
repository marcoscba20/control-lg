package com.controllg.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.controllg.remote.core.Brand
import com.controllg.remote.core.FoundTv
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Busca televisores Android TV / Google TV (TCL, Sony, etc.) por mDNS. */
class AtvDiscovery(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    suspend fun search(timeoutMs: Long = 3500): List<FoundTv> {
        val services = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(services) { services += serviceInfo }
            }
        }
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            delay(timeoutMs)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }

        val unique = synchronized(services) { services.distinctBy { it.serviceName } }
        // Android sólo resuelve un servicio a la vez: los resolvemos en secuencia.
        return unique.mapNotNull { info ->
            val resolved = withTimeoutOrNull(2500) { resolve(info) } ?: return@mapNotNull null
            @Suppress("DEPRECATION")
            val host = resolved.host?.hostAddress ?: return@mapNotNull null
            FoundTv(host = host, name = resolved.serviceName, brand = Brand.ANDROID_TV)
        }.distinctBy { it.host }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
        nsd.resolveService(
            info,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(serviceInfo)
                }
            },
        )
    }

    companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp."
    }
}
