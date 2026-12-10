package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.Inet4Address
import java.util.UUID

/** Advertise only while the owner explicitly opens pairing. No task or secret
 * is broadcast. Names are presentation hints until the comparison succeeds. */
internal object ContinuityPairingDiscovery {
    private const val TYPE = "_hypergetpair._tcp."
    data class Nearby(val service: NsdServiceInfo, val label: String)
    data class Endpoint(val address: Inet4Address,val port: Int)
    private fun manager(context: Context) = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    fun localName(): String = android.os.Build.MODEL.filterNot { it.isISOControl() }.trim().take(80).ifBlank { "Android device" }
    fun localAddress(): Inet4Address? = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
    fun advertise(context: Context,port: Int,name: String): Closeable {
        val nsd = manager(context)
        val lock = Any()
        var registered = false
        var closed = false
        val info = NsdServiceInfo().apply {
            serviceName = "HyperGet-" + UUID.randomUUID().toString().take(12)
            serviceType = TYPE
            setPort(port)
            setAttribute("name",name)
        }
        val listener = object: NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { synchronized(lock) {
                registered = true
                if (closed) { registered = false; runCatching { nsd.unregisterService(this) } }
            } }
            override fun onRegistrationFailed(info: NsdServiceInfo,errorCode: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo,errorCode: Int) = Unit
        }
        nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,listener)
        return Closeable { synchronized(lock) {
            closed = true
            if (registered) { registered=false; runCatching { nsd.unregisterService(listener) } }
        } }
    }
    suspend fun search(context: Context): List<Nearby> {
        val nsd=manager(context)
        val lock=Any()
        val found=linkedMapOf<String,NsdServiceInfo>()
        var closed=false
        val listener=object:NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type:String) { synchronized(lock) {
                if(closed) runCatching { nsd.stopServiceDiscovery(this) }
            } }
            override fun onServiceFound(info:NsdServiceInfo) { synchronized(lock) {
                if(!closed && info.serviceType.trimEnd('.')==TYPE.trimEnd('.') && found.size<32)
                    found[info.serviceName]=info
            } }
            override fun onServiceLost(info:NsdServiceInfo) { synchronized(lock) { found.remove(info.serviceName) } }
            override fun onDiscoveryStopped(type:String)=Unit
            override fun onStartDiscoveryFailed(type:String,errorCode:Int)=Unit
            override fun onStopDiscoveryFailed(type:String,errorCode:Int)=Unit
        }
        nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,listener)
        val services=try { delay(3500); synchronized(lock) { found.values.toList() } }
        finally { synchronized(lock) { closed=true; runCatching { nsd.stopServiceDiscovery(listener) } } }
        // Older Android versions do not provide TXT until resolution.
        return services.take(8).mapNotNull { service ->
            val resolved=resolveInfo(context,service) ?: return@mapNotNull null
            val name=resolved.attributes["name"]?.decodeToString()?.filterNot { it.isISOControl() }?.take(80)
            Nearby(resolved,name?.ifBlank { null } ?: "Nearby Android device")
        }
    }
    @Suppress("DEPRECATION")
    private suspend fun resolveInfo(context:Context,service:NsdServiceInfo):NsdServiceInfo? {
        val result=CompletableDeferred<NsdServiceInfo?>()
        manager(context).resolveService(service,object:NsdManager.ResolveListener {
            override fun onResolveFailed(info:NsdServiceInfo,errorCode:Int) { result.complete(null) }
            override fun onServiceResolved(info:NsdServiceInfo) { result.complete(info) }
        })
        return withTimeoutOrNull(4000) { result.await() }
    }
    @Suppress("DEPRECATION")
    fun endpoint(nearby:Nearby):Endpoint {
        val host=nearby.service.host as? Inet4Address ?: error("No local device address")
        require(host.isSiteLocalAddress || host.isLinkLocalAddress)
        require(nearby.service.port in 1024..65535)
        return Endpoint(host,nearby.service.port)
    }
}
