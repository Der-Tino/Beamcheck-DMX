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
 * - per sender and universe: its own 512 values plus a memory of every channel that has been
 *   above 0 since the last clear (for the Tinotronix scope). This runs in the receive thread,
 *   so it keeps collecting while no view is looking.
 *
 * The UI reads snapshots via [snapshot]; nothing here touches views.
 */
class ArtNetMonitor {

    data class Source(val ip: String, val universe: Int, val packetsPerSecond: Int, val ageMs: Long, val own: Boolean)
    data class Node(val ip: String, val shortName: String, val longName: String, val firmware: String, val outputs: List<Int> = emptyList())

    /** One sender's universe, as the scope shows it. */
    class SourceData(
        val ip: String,
        val universe: Int,
        val data: ByteArray,          // 512 values
        val len: Int,                 // channels actually sent
        val seen: BooleanArray,       // was above 0 since the last clear
        val active: Boolean,          // data within the last 2 s (LINK lamp)
    )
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
    @Volatile var showOwnPackets: Boolean = true

    /** Called from the receiver thread. fatal = listening has stopped. */
    var onError: ((message: String, fatal: Boolean) -> Unit)? = null

    private class SourceStats(val ip: String, val universe: Int, val own: Boolean) {
        val data = ByteArray(ArtNetSender.DMX_CHANNELS)
        val seen = BooleanArray(ArtNetSender.DMX_CHANNELS)
        var len = 0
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
    /** Bumped on every start: an old receiver thread that is still shutting down must not touch the new one. */
    @Volatile private var generation = 0
    @Volatile private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    /** The network the receiver is bound to (to notice a Wi-Fi change). */
    @Volatile var boundNetwork: Network? = null
        private set

    fun start(network: Network?) {
        if (running) return
        boundNetwork = network
        running = true
        val gen = ++generation
        thread = Thread({ loop(network, gen) }, "artnet-monitor").apply {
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

    /** Forgets which channels have been on (all senders, or one "ip/universe" key). */
    fun clearMemory(key: String? = null) {
        synchronized(lock) {
            if (key == null) sources.values.forEach { it.seen.fill(false) }
            else sources[key]?.seen?.fill(false)
        }
    }

    /** Copy of one sender's universe ("ip/universe"), or null if it never sent. */
    fun sourceData(key: String): SourceData? {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            val s = sources[key] ?: return null
            return SourceData(s.ip, s.universe, s.data.copyOf(), s.len, s.seen.copyOf(), now - s.lastSeen < 2000)
        }
    }

    /** All universes a sender has sent so far ("ip/universe" keys), sorted. */
    fun keysOf(ip: String): List<String> {
        synchronized(lock) {
            return sources.values.filter { it.ip == ip }.sortedBy { it.universe }.map { "${it.ip}/${it.universe}" }
        }
    }

    /** Every sender/universe currently on the network ("ip/universe"), sorted by universe, then IP. */
    fun activeKeys(): List<String> {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            return sources.values
                .filter { now - it.lastSeen < SOURCE_TIMEOUT_MS && (showOwnPackets || !it.own) }
                .sortedWith(compareBy({ it.universe }, { it.ip }))
                .map { "${it.ip}/${it.universe}" }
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

    private fun loop(network: Network?, gen: Int) {
        val buf = ByteArray(1024)
        val packet = DatagramPacket(buf, buf.size)
        var mine: DatagramSocket? = null
        try {
            val s = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 500
            }
            network?.bindSocket(s)
            s.bind(InetSocketAddress(ArtNetSender.ARTNET_PORT))
            mine = s
            socket = s

            while (running && gen == generation) {
                try {
                    packet.length = buf.size
                    s.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                // a malformed packet must never kill the receiver
                try { handle(buf, packet.length, packet.address) } catch (_: RuntimeException) {}
            }
        } catch (e: IOException) {
            if (running && gen == generation) {
                running = false
                onError?.invoke("Monitor stopped: ${e.message}", true)
            }
        } finally {
            // only our own socket: after a quick stop/start the new thread's socket must stay open
            mine?.close()
            if (socket === mine) socket = null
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
                    p.copyInto(st.data, 0, 18, 18 + len)
                    st.len = len
                    for (i in 0 until len) if (p[18 + i].toInt() != 0) st.seen[i] = true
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
                // DMX outputs: port types 174..177 (bit 7 = output), SwOut 190..193, Net 18, Sub 19
                val outs = ArrayList<Int>()
                if (length >= 194) {
                    val net = p[18].toInt() and 0x7F
                    val sub = p[19].toInt() and 0x0F
                    for (k in 0 until 4) {
                        if ((p[174 + k].toInt() and 0x80) != 0) outs.add((net shl 8) or (sub shl 4) or (p[190 + k].toInt() and 0x0F))
                    }
                }
                synchronized(lock) {
                    // nodes with more than 4 ports answer several times (bind index): collect all outputs
                    val old = nodes[nodeIp]
                    val all = ((old?.outputs ?: emptyList()) + outs).distinct().sorted()
                    nodes[nodeIp] = Node(nodeIp, shortName, longName, fw, all)
                }
            }
        }
    }

    companion object {
        private const val SOURCE_TIMEOUT_MS = 5000L
    }
}
