package io.github.dertino.beamcheck

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer

/** A local network we can broadcast into. network is null for the phone's own hotspot. */
data class LocalNet(
    val network: Network?,
    val broadcast: InetAddress,
    val name: String,
    /** This phone's own IPv4 address in that network (to recognise our own packets). */
    val localAddress: InetAddress,
)

object NetUtil {

    /**
     * Finds the Wi-Fi/Ethernet network and its IPv4 broadcast address.
     * Deliberately ignores mobile data, so a Wi-Fi without internet
     * (stage router, ESP hotspot) still works while 4G/5G is on.
     */
    @Suppress("DEPRECATION")
    fun findLocalNetwork(ctx: Context): LocalNet? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                val isLocal = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isLocal) continue
                val lp = cm.getLinkProperties(n) ?: continue
                for (la in lp.linkAddresses) {
                    val addr = la.address as? Inet4Address ?: continue
                    return LocalNet(n, broadcastOf(addr, la.prefixLength), lp.interfaceName ?: "Wi-Fi", addr)
                }
            }
        }
        return findHotspotInterface()
    }

    /** Fallback: the phone itself is the hotspot (e.g. node joins the phone's hotspot). */
    private fun findHotspotInterface(): LocalNet? {
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList() ?: return null
        } catch (_: Exception) {
            return null
        }
        for (nif in interfaces) {
            if (!nif.isUp || nif.isLoopback) continue
            val name = nif.name ?: continue
            if (!(name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan"))) continue
            for (ia in nif.interfaceAddresses) {
                val bc = ia.broadcast ?: continue
                val addr = ia.address
                if (addr is Inet4Address) return LocalNet(null, bc, name, addr)
            }
        }
        return null
    }

    private fun broadcastOf(addr: Inet4Address, prefixLength: Int): InetAddress {
        val ip = ByteBuffer.wrap(addr.address).int
        val hostMask = if (prefixLength >= 32) 0 else (-1 ushr prefixLength)
        return InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(ip or hostMask).array())
    }

    /** Parses a dotted IPv4 literal without any DNS lookup. */
    fun parseIPv4(text: String): InetAddress? {
        val parts = text.trim().split(".")
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            bytes[i] = v.toByte()
        }
        return InetAddress.getByAddress(bytes)
    }
}
