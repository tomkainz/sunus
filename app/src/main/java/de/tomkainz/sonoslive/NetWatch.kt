package de.tomkainz.sonoslive

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address

/**
 * Follows the phone's networks while the stream runs. Android cuts every connection of a
 * network that goes, also when the Wi-Fi is back a moment later with the same address, and a
 * VPN that comes up can do the same. Without these lines the log only shows a connection
 * that ended for no reason.
 */
class NetWatch(context: Context, private val onChange: () -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val names = HashMap<Network, String>()
    private val addresses = HashMap<Network, String>()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            // Comes every few seconds with the signal strength; only the first one says something new.
            if (names.containsKey(network)) return
            names[network] = name(caps)
            AppState.log("Network: ${names[network]} $network is there")
        }

        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
            val now = link.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.sorted().joinToString(" ")
            val before = addresses.put(network, now)
            if (before == now) return
            AppState.log("Network: ${names[network] ?: "?"} $network has ${now.ifEmpty { "no IPv4 address" }}" + (before?.let { ", had ${it.ifEmpty { "none" }}" } ?: ""))
            onChange()
        }

        override fun onLost(network: Network) {
            AppState.log("Network: ${names.remove(network) ?: "?"} $network is gone")
            addresses.remove(network)
            onChange()
        }
    }

    fun start() {
        // A request leaves VPNs out unless told otherwise.
        val all = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        runCatching { manager?.registerNetworkCallback(all, callback) }
            .onFailure { AppState.log("Network: cannot be followed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    fun stop() {
        runCatching { manager?.unregisterNetworkCallback(callback) }
    }

    private fun name(caps: NetworkCapabilities) = when {
        // A VPN also names the network below it, so it has to be asked for first.
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        else -> "Other"
    }
}
