package com.vmmnick.phonestream.core.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.vmmnick.phonestream.core.domain.model.NetworkEndpoint
import com.vmmnick.phonestream.core.domain.repository.NetworkInfoRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.inject.Inject

internal class AndroidNetworkInfoRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : NetworkInfoRepository {

    override fun endpoints(port: Int): Flow<List<NetworkEndpoint>> =
        networkChanges().map { currentEndpoints(port) }.distinctUntilChanged()

    /** Emits once immediately and again whenever any network appears, disappears or changes. */
    private fun networkChanges(): Flow<Unit> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) { trySend(Unit) }
        }
        trySend(Unit)
        cm.registerDefaultNetworkCallback(callback)
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }

    private fun currentEndpoints(port: Int): List<NetworkEndpoint> {
        // Over USB, `adb forward tcp:PORT tcp:PORT` makes the phone reachable on the PC's localhost.
        val usb = NetworkEndpoint(NetworkEndpoint.Kind.USB, "127.0.0.1", port)
        val lan = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.isUp && !it.isLoopback }
            .flatMap { nif ->
                nif.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .map { addr ->
                        val kind = when {
                            nif.name.startsWith("wlan") || nif.name.startsWith("ap") || nif.name.startsWith("swlan") ->
                                NetworkEndpoint.Kind.WIFI
                            else -> NetworkEndpoint.Kind.OTHER
                        }
                        NetworkEndpoint(kind, addr.hostAddress.orEmpty(), port)
                    }
            }
            .filter { it.kind == NetworkEndpoint.Kind.WIFI || it.host.isPrivateLan() }
            .sortedBy { it.kind.ordinal }
        return listOf(usb) + lan
    }

    /** Skips mobile-carrier addresses that a PC on the home network can't reach. */
    private fun String.isPrivateLan(): Boolean =
        startsWith("192.168.") || startsWith("10.") ||
            Regex("""^172\.(1[6-9]|2\d|3[01])\.""").containsMatchIn(this)
}
