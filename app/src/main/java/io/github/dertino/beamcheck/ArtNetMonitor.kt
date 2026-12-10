package io.github.dertino.beamcheck

import android.net.Network
import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Listens on UDP 6454 and collects live Art-Net data:
 * - the latest 512 channel values per universe (ArtDmx)
 * - who is sending what (source IP + universe, packets per second)
 * - nodes that answered an ArtPoll (ArtPollReply)
 *
 * The UI reads snapshots via [snapshot]; nothing here touches views.
 */
class ArtNetMonitor {

    data class Source(val ip: String, val universe: Int, val packetsPerSecond: Int, val ageMs: Long, val own: Boolean)
    data class Node(val ip: String, val shortName: String, val longName: String, val firmware: String)
    data class Snapshot(
        val universeData: ByteArray?,     // 512 values of the watched universe, null = nothing received yet
        val universeAgeMs: Long,          // ms since last packet for the watched universe
        val sources: List<Source>,
        val nodes: List<Node>,
    )

    /** Universe shown in the channel grid. */
    @Volatile var watchedUniverse: Int = 0

    /** Our own IPv4 address, to tag (or hide) the packets Beamcheck itself sends. */
    @Volatile var ownAddress: InetAddress? = null

    /** If false, packets from [ownAddress] are not shown in the grid or source list. */
    @Volatile var showOwnPackets: Boolean = false

    /** Called from the receiver thread. fatal = listening has stopped. */
    var onError: ((message: String, fatal: Boolean) -> Unit)? = null

    private class SourceStats(val ip: String, val universe: Int, val own: Boolean) {
        var lastSeen = 0L
        var windowStart = 0L
        var windowCount = 0
        var rate = 0
    }

    private val lock = Any()
    private val universes = HashMap<Int, ByteArray>()
    private val universeSeen = HashMap<Int, Long>()
    private val sources = LinkedHashMap<String, SourceStats>()
    private val nodes = LinkedHashMap<String, Node>()

    @Volatile private var running = false
    @Volatile private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun start(network: Network?) {
        if (running) return
        running = true
        thread = Thread({ loop(network) }, "artnet-monitor").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        socket?.close()      // unblocks receive()
        thread?.interrupt()
        thread = null
    }

    fun clear() {
        synchronized(lock) {
            universes.clear(); universeSeen.clear(); sources.clear(); nodes.clear()
        }
    }

    /** Sends an ArtPoll to [broadcast]; replies arrive in the node list. */
    fun poll(broadcast: InetAddress) {
        val s = socket ?: return
        val data = ArtNet.pollPacket()
        Thread {
            try {
                s.send(DatagramPacket(data, data.size, broadcast, ArtNetSender.ARTNET_PORT))
            } catch (e: IOException) {
                onError?.invoke("ArtPoll failed: ${e.message}", false)
            }
        }.start()
    }

    fun snapshot(): Snapshot {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            val uni = watchedUniverse
            val data = universes[uni]?.copyOf()
            val age = universeSeen[uni]?.let { now - it } ?: Long.MAX_VALUE
            val src = sources.values
                .filter { now - it.lastSeen < SOURCE_TIMEOUT_MS && (showOwnPackets || !it.own) }
                .map { s ->
                    val rate = if (now - s.windowStart > 2000) 0 else s.rate
                    Source(s.ip, s.universe, rate, now - s.lastSeen, s.own)
                }
                .sortedWith(compareBy({ it.universe }, { it.ip }))
            return Snapshot(data, age, src, nodes.values.toList())
        }
    }

    private fun loop(network: Network?) {
        val buf = ByteArray(1024)
        val packet = DatagramPacket(buf, buf.size)
        try {
            val s = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 500
            }
            network?.bindSocket(s)
            s.bind(InetSocketAddress(ArtNetSender.ARTNET_PORT))
            socket = s

            while (running) {
                try {
                    packet.length = buf.size
                    s.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                handle(buf, packet.length, packet.address)
            }
        } catch (e: IOException) {
            if (running) {
                running = false
                onError?.invoke("Monitor stopped: ${e.message}", true)
            }
        } finally {
            socket?.close()
            socket = null
        }
    }

    private fun handle(p: ByteArray, length: Int, from: InetAddress) {
        val op = ArtNet.opCode(p, length)
        val now = SystemClock.elapsedRealtime()
        val own = from == ownAddress
        val ip = from.hostAddress ?: "?"

        when (op) {
            ArtNet.OP_DMX -> {
                if (length < 18) return
                if (own && !showOwnPackets) return
                val universe = (p[14].toInt() and 0xFF) or ((p[15].toInt() and 0x7F) shl 8)
                var len = ((p[16].toInt() and 0xFF) shl 8) or (p[17].toInt() and 0xFF)
                len = minOf(len, length - 18, ArtNetSender.DMX_CHANNELS)
                synchronized(lock) {
                    val data = universes.getOrPut(universe) { ByteArray(ArtNetSender.DMX_CHANNELS) }
                    p.copyInto(data, 0, 18, 18 + len)
                    universeSeen[universe] = now

                    val key = "$ip/$universe"
                    val st = sources.getOrPut(key) { SourceStats(ip, universe, own) }
                    st.lastSeen = now
                    if (now - st.windowStart >= 1000) {
                        st.rate = if (st.windowStart == 0L) 0 else (st.windowCount * 1000 / (now - st.windowStart)).toInt()
                        st.windowStart = now
                        st.windowCount = 0
                    }
                    st.windowCount++
                }
            }
            ArtNet.OP_POLL_REPLY -> {
                if (length < 108) return
                val shortName = ArtNet.readString(p, 26, 18, length)
                val longName = ArtNet.readString(p, 44, 64, length)
                val fw = "${p[16].toInt() and 0xFF}.${p[17].toInt() and 0xFF}"
                // Node IP from the packet itself (bytes 10..13), fall back to the sender address
                val nodeIp = try {
                    InetAddress.getByAddress(p.copyOfRange(10, 14)).hostAddress ?: ip
                } catch (_: Exception) { ip }
                synchronized(lock) { nodes[nodeIp] = Node(nodeIp, shortName, longName, fw) }
            }
        }
    }

    companion object {
        private const val SOURCE_TIMEOUT_MS = 5000L
    }
}
