package de.tomkainz.sonoslive

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL

/**
 * The way to the speakers: always over the Wi-Fi (or the cable) they are on. Left to itself,
 * Android sends a connection wherever its default network leads, and with a weak Wi-Fi that
 * is mobile data or a VPN: in a phone log every request to the speaker went out from such an
 * address for two minutes and could never arrive.
 */
object Lan {

    @Volatile
    private var manager: ConnectivityManager? = null

    /** One network and the addresses on it. */
    private class Link(val network: Network, val addresses: List<LinkAddress>)

    @Volatile
    private var links: List<Link> = emptyList()
    @Volatile
    private var linksAt = 0L

    fun init(context: Context) {
        manager = context.getSystemService(ConnectivityManager::class.java)
    }

    /** A connection to [url], over the network its host is on. */
    fun open(url: String): HttpURLConnection {
        val address = URL(url)
        val network = networkTo(address.host)
        return (network?.openConnection(address) ?: address.openConnection()) as HttpURLConnection
    }

    /** A socket for a connection to [host], not connected yet. */
    fun socket(host: String): Socket = Socket().also { socket ->
        networkTo(host)?.let { runCatching { it.bindSocket(socket) } }
    }

    /** For a search: out over the Wi-Fi, whatever the default network is. */
    fun bind(socket: DatagramSocket, host: String? = null) {
        val network = if (host != null) networkTo(host) else current().firstOrNull()?.network
        network?.let { runCatching { it.bindSocket(socket) } }
    }

    /** Null: none of the networks has [host] in it, so Android finds the way (a VPN into another house, say). */
    private fun networkTo(host: String): Network? {
        // Only addresses: a name would be looked up here, and that is the network's business.
        val target = address(host) ?: return null
        return current().firstOrNull { link -> link.addresses.any { holds(it.address, it.prefixLength, target) } }?.network
    }

    /** The search asks for hundreds of addresses at once, and the answer hardly ever changes. */
    private fun current(): List<Link> {
        val now = System.nanoTime()
        if (linksAt != 0L && now - linksAt < FRESH_NANOS) return links
        val found = runCatching { look() }.getOrDefault(emptyList())
        links = found
        linksAt = now
        return found
    }

    /** What is known about the networks is out of date. */
    fun changed() {
        linksAt = 0L
    }

    private fun look(): List<Link> {
        val cm = manager ?: return emptyList()
        val found = mutableListOf<Link>()
        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            // A VPN that lets nothing past it refuses this; then the connection goes the way Android says.
            if (runCatching { Socket().use { network.bindSocket(it) } }.isFailure) continue
            val addresses = cm.getLinkProperties(network)?.linkAddresses.orEmpty().filter { it.address is Inet4Address }
            if (addresses.isNotEmpty()) found += Link(network, addresses)
        }
        return found
    }

    /** An IPv4 address written as numbers; anything else is null, without asking a name server. */
    fun address(host: String): InetAddress? {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.length !in 1..3 || (it.toIntOrNull() ?: -1) !in 0..255 }) return null
        return runCatching { InetAddress.getByName(host) }.getOrNull()
    }

    /** Whether [other] is in the network of [own] with [bits] of it in common. */
    fun holds(own: InetAddress, bits: Int, other: InetAddress): Boolean {
        if (own !is Inet4Address || other !is Inet4Address || bits !in 1..32) return false
        val mask = -1 shl (32 - bits)
        fun number(a: InetAddress) = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
        return number(own) and mask == number(other) and mask
    }

    /** The speaker could not be reached at all, as opposed to one that answered with an error. */
    fun unreachable(e: Throwable): Boolean = e is SocketTimeoutException || e is ConnectException ||
        e is NoRouteToHostException || e is PortUnreachableException || e is InterruptedIOException ||
        (e is java.net.SocketException && e.message.orEmpty().contains("ENETUNREACH"))

    private const val FRESH_NANOS = 2_000_000_000L
}
