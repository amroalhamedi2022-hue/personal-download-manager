package com.abdownloadmanager.android.pages.continuity

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import ir.amirab.downloader.continuity.ContinuityFetchException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket
import java.util.UUID
import kotlin.coroutines.resume

internal data class DirectTransferNetwork(val ssid: String, val passphrase: String) {
    init {
        require(ssid.matches(Regex("DIRECT-[a-zA-Z0-9]{2}-HyperGet")))
        require(passphrase.matches(Regex("[a-zA-Z0-9]{16,32}")))
    }
}

internal const val NEARBY_WIFI_PERMISSION = "android.permission.NEARBY_WIFI_DEVICES"
internal fun supportsDirectTransfer(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 && context.packageManager.hasSystemFeature("android.hardware.wifi.direct")

@SuppressLint("MissingPermission")
internal suspend fun <T> hostDirectTransfer(
    context: Context,
    transfer: suspend (String, DirectTransferNetwork) -> T,
): T {
    val manager = context.getSystemService(WifiP2pManager::class.java)
        ?: throw ContinuityFetchException("Wi-Fi Direct is unavailable. Use Shared Wi-Fi")
    val channel = manager.initialize(context, Looper.getMainLooper(), null)
        ?: throw ContinuityFetchException("Turn on Wi-Fi or use Shared Wi-Fi")
    var ownGroup = false
    try {
        val existing = withTimeoutOrNull(4_000) { manager.group(channel) }
            ?: throw ContinuityFetchException("Could not check Wi-Fi Direct. Use Shared Wi-Fi")
        if (existing.group != null) throw ContinuityFetchException("Another Wi-Fi Direct connection is active")
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val network = DirectTransferNetwork("DIRECT-${nonce.take(2)}-HyperGet", nonce)
        val config = WifiP2pConfig.Builder()
            .setNetworkName(network.ssid)
            .setPassphrase(network.passphrase)
            .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
            .build()
        ownGroup = true
        val created = withTimeoutOrNull(12_000) {
            suspendCancellableCoroutine { result ->
                manager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = result.resume(true)
                    override fun onFailure(reason: Int) = result.resume(false)
                })
            }
        }
        if (created != true) throw ContinuityFetchException("5 GHz is unavailable here. Choose Shared Wi-Fi")
        val host = withTimeoutOrNull(8_000) {
            var address: String? = null
            while (address == null) {
                val group = manager.group(channel).group
                if (group?.isGroupOwner == true && group.networkName == network.ssid) {
                    address = NetworkInterface.getByName(group.`interface`)?.inetAddresses
                        ?.toList()?.filterIsInstance<Inet4Address>()
                        ?.firstOrNull { it.isSiteLocalAddress }?.hostAddress
                }
                if (address == null) delay(200)
            }
            address
        } ?: throw ContinuityFetchException("5 GHz Wi-Fi Direct did not obtain a local address. Choose Shared Wi-Fi")
        return transfer(host, network)
    } finally {
        if (ownGroup) runCatching {
            withContext(NonCancellable) {
                withTimeoutOrNull(3_000) {
                    suspendCancellableCoroutine { removed ->
                        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() = removed.resume(Unit)
                            override fun onFailure(reason: Int) = removed.resume(Unit)
                        })
                    }
                }
            }
        }
        channel.close()
    }
}

private data class GroupResult(val group: WifiP2pGroup?)

@SuppressLint("MissingPermission")
private suspend fun WifiP2pManager.group(channel: WifiP2pManager.Channel): GroupResult =
    suspendCancellableCoroutine { result -> requestGroupInfo(channel) { result.resume(GroupResult(it)) } }

@SuppressLint("MissingPermission")
internal suspend fun <T> joinDirectTransfer(
    context: Context,
    credentials: DirectTransferNetwork,
    transfer: suspend (socket: () -> Socket) -> T,
): T {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val specifier = WifiNetworkSpecifier.Builder()
        .setSsid(credentials.ssid)
        .setWpa2Passphrase(credentials.passphrase)
        .build()
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .setNetworkSpecifier(specifier)
        .build()
    val connection = CompletableDeferred<Network?>()
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { connection.complete(network) }
        override fun onUnavailable() { connection.complete(null) }
    }
    manager.requestNetwork(request, callback, 45_000)
    try {
        val network = connection.await()
            ?: throw ContinuityFetchException("Could not join the sender. Confirm Android’s Wi-Fi prompt or use Shared Wi-Fi")
        return transfer { network.socketFactory.createSocket() }
    } finally {
        manager.unregisterNetworkCallback(callback)
    }
}
