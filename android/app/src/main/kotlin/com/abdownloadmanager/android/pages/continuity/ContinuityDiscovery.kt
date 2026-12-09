package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.delay
import java.io.Closeable

/** Foreground-only service discovery. The name is a hint, not an identity.
 * Advertise neither invitation secrets, task names nor download metadata.
 */
internal object ContinuityDiscovery {
    private const val TYPE = "_hyperget._tcp."
    private fun manager(context: Context): NsdManager =
        context.getSystemService(Context.NSD_SERVICE) as NsdManager

    fun advertise(context: Context, port: Int, deviceId: String): Closeable {
        val nsd = manager(context)
        val info = NsdServiceInfo().apply {
            serviceName = "HyperGet-" + deviceId.take(8)
            serviceType = TYPE
            setPort(port)
        }
        val lock = Any()
        var closed = false
        var registered = false
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(service: NsdServiceInfo) {
                synchronized(lock) {
                    registered = true
                    if (closed) {
                        registered = false
                        runCatching { nsd.unregisterService(this) }
                    }
                }
            }
            override fun onRegistrationFailed(service: NsdServiceInfo, code: Int) = Unit
            override fun onServiceUnregistered(service: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(service: NsdServiceInfo, code: Int) = Unit
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        return Closeable {
            synchronized(lock) {
                closed = true
                if (registered) {
                    registered = false
                    runCatching { nsd.unregisterService(listener) }
                }
            }
        }
    }

    suspend fun search(context: Context): List<String> {
        val nsd = manager(context)
        val lock = Any()
        val names = linkedSetOf<String>()
        var failure: Int? = null
        var closed = false
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                synchronized(lock) {
                    if (closed) runCatching { nsd.stopServiceDiscovery(this) }
                }
            }
            override fun onServiceFound(info: NsdServiceInfo) {
                synchronized(lock) {
                    if (!closed && info.serviceType.trimEnd('.') == TYPE.trimEnd('.') &&
                        names.size < 128 && info.serviceName.startsWith("HyperGet-"))
                        names.add(info.serviceName.take(80))
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(lock) { names.remove(info.serviceName.take(80)) }
            }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                synchronized(lock) { failure = errorCode }
                runCatching { nsd.stopServiceDiscovery(this) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
        }
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            delay(4_000)
            return synchronized(lock) {
                check(failure == null) { "Local discovery unavailable" }
                names.sorted()
            }
        } finally {
            synchronized(lock) { closed = true }
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }
}
