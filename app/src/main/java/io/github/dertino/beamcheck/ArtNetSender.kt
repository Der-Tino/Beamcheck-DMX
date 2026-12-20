package io.github.dertino.beamcheck

import android.net.Network
import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Sends one Art-Net universe (ArtDmx, 512 channels, plain 8-bit DMX) on a background thread.
 *
 * Two modes: [continuous] (default) sends a full frame at a steady [maxRateHz], like a
 * lighting desk. Otherwise ("check mode") a packet goes out only when a value changed
 * (limited to [maxRateHz]) plus a keep-alive packet every [keepAliveMs].
 * All 512 channels always travel together in one packet.
 */
class ArtNetSender {

    /** 15-bit Art-Net port address (Net + Sub-Net + Universe), 0..32767. */
    @Volatile var universe: Int = 0
        set(value) { field = value; wake(dirty = true) }

    /** Destination: broadcast address of the local network or a node's IP. */
    @Volatile var target: InetAddress? = null
        set(value) { field = value; wake(dirty = true) }

    /** Network to bind the socket to (important when Wi-Fi has no internet). */
    @Volatile var network: Network? = null

    /** Highest packet rate while values change (1..44 Hz). */
    @Volatile var maxRateHz: Int = DEFAULT_MAX_RATE_HZ
        set(value) { field = value.coerceIn(1, MAX_RATE_HZ); wake(dirty = false) }

    /** Interval for repeating unchanged data (100..4000 ms). */
    @Volatile var keepAliveMs: Int = DEFAULT_KEEP_ALIVE_MS
        set(value) { field = value.coerceIn(MIN_KEEP_ALIVE_MS, MAX_KEEP_ALIVE_MS); wake(dirty = false) }

    /** Steady refresh at [maxRateHz] (true) or only on change + keep-alive (false). */
    @Volatile var continuous: Boolean = true
        set(value) { field = value; wake(dirty = false) }

    /**
     * Extra universes (the show engine), asked for a fresh set of frames on every tick of the
     * sender thread. Merged with the fader frame, highest value wins.
     */
    @Volatile var provider: (() -> Map<Int, ByteArray>)? = null
        set(value) { field = value; wake(dirty = true) }

    /** false: the fader frame stays out (fader in test mode while another tab is open). */
    @Volatile var baseEnabled: Boolean = true
        set(value) { field = value; wake(dirty = true) }

    /** Own destination per universe (key present, value null = universe off); others go to [target]. */
    @Volatile var routes: Map<Int, InetAddress?> = emptyMap()

    /** Called from the sender thread. fatal = sending has stopped. */
    var onError: ((message: String, fatal: Boolean) -> Unit)? = null

    /** Packets sent since start (for the status line). */
    @Volatile var packetsSent: Long = 0
        private set

    /** Packets per second, measured over the last second. */
    val packetsPerSecond: Int
        get() = synchronized(rateLock) {
            val now = SystemClock.elapsedRealtime()
            while (sentTimes.isNotEmpty() && now - sentTimes.first() > 1000) sentTimes.removeFirst()
            sentTimes.size
        }
    private val rateLock = Any()
    private val sentTimes = ArrayDeque<Long>()

    private val dmx = ByteArray(DMX_CHANNELS)
    private val lock = Object()
    private var dirty = true

    @Volatile private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    /** Takes a full 512-byte frame; marks it for sending only if something changed. */
    fun setDmx(values: ByteArray) {
        synchronized(lock) {
            if (!dmx.contentEquals(values)) {
                values.copyInto(dmx, 0, 0, DMX_CHANNELS)
                dirty = true
                lock.notifyAll()
            }
        }
    }

    fun start() {
        if (running) return
        running = true
        wake(dirty = true)
        thread = Thread({ loop() }, "artnet-sender").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun wake(dirty: Boolean) {
        synchronized(lock) {
            if (dirty) this.dirty = true
            lock.notifyAll()
        }
    }

    private fun loop() {
        val packet = ByteArray(HEADER_SIZE + DMX_CHANNELS)
        var socket: DatagramSocket? = null
        var boundTo: Network? = null
        val sequence = HashMap<Int, Int>()
        val lastFrame = HashMap<Int, ByteArray>()
        val lastSentU = HashMap<Int, Long>()
        var lastSentAt = 0L
        var lastWarningAt = 0L

        try {
            while (running) {
                // --- wait until a change may be sent or the keep-alive is due ---
                synchronized(lock) {
                    while (running) {
                        val now = SystemClock.elapsedRealtime()
                        val minGap = 1000L / maxRateHz
                        // the show engine animates: a fresh frame on every tick
                        val idle = if (continuous || provider != null) minGap else keepAliveMs.toLong()
                        val changeDue = dirty && now - lastSentAt >= minGap
                        val keepAliveDue = now - lastSentAt >= idle
                        if (changeDue || keepAliveDue) break
                        val waitMs = if (dirty) lastSentAt + minGap - now else lastSentAt + idle - now
                        lock.wait(waitMs.coerceAtLeast(1))
                    }
                    dirty = false
                }
                if (!running) break

                val net = network
                if (socket == null || net != boundTo) {
                    socket?.close()
                    socket = DatagramSocket().also { s ->
                        s.broadcast = true
                        net?.bindSocket(s)
                    }
                    boundTo = net
                }

                // frames: the fader universe plus whatever the show engine renders
                val frames = HashMap<Int, ByteArray>()
                provider?.let { p ->
                    try { p().forEach { (u, f) -> frames[u] = f.copyOf() } } catch (_: Exception) {}
                }
                if (baseEnabled) {
                    val base = synchronized(lock) { dmx.copyOf() }
                    val bu = universe
                    val merged = frames[bu]
                    if (merged == null) frames[bu] = base
                    else for (i in 0 until DMX_CHANNELS) if ((base[i].toInt() and 0xFF) > (merged[i].toInt() and 0xFF)) merged[i] = base[i]
                }

                val fallback = target
                val rts = routes
                lastSentAt = SystemClock.elapsedRealtime()
                run {
                    for ((u, frame) in frames) {
                        val dest = if (rts.containsKey(u)) rts[u] else fallback
                        if (dest == null) continue
                        val changed = lastFrame[u]?.contentEquals(frame) != true
                        val due = lastSentAt - (lastSentU[u] ?: 0L) >= keepAliveMs
                        if (!continuous && !changed && !due) continue
                        val seq = sequence[u] ?: 1
                        fillPacket(packet, u, seq, frame)
                        sequence[u] = if (seq >= 255) 1 else seq + 1
                        try {
                            socket!!.send(DatagramPacket(packet, packet.size, dest, ARTNET_PORT))
                            packetsSent++
                            lastFrame[u] = frame
                            lastSentU[u] = lastSentAt
                            synchronized(rateLock) {
                                sentTimes.addLast(lastSentAt)
                                while (sentTimes.size > 512) sentTimes.removeFirst()
                            }
                        } catch (e: IOException) {
                            // Short Wi-Fi hiccups must not stop the sender; warn at most every 5 s.
                            if (lastSentAt - lastWarningAt > 5_000) {
                                lastWarningAt = lastSentAt
                                onError?.invoke("Send failed: ${e.message}", false)
                            }
                        }
                    }
                }
            }
        } catch (_: InterruptedException) {
            // stop() was called
        } catch (e: IOException) {
            running = false
            onError?.invoke("Network error: ${e.message}", true)
        } finally {
            socket?.close()
        }
    }

    private fun fillPacket(p: ByteArray, universe: Int, sequence: Int, data: ByteArray) {
        ArtNet.writeHeader(p, ArtNet.OP_DMX)
        p[12] = sequence.toByte()                         // Sequence 1..255
        p[13] = 0x00                                      // Physical port (informational)
        p[14] = (universe and 0xFF).toByte()              // SubUni: Sub-Net + Universe
        p[15] = ((universe shr 8) and 0x7F).toByte()      // Net
        p[16] = (DMX_CHANNELS shr 8).toByte()             // Length, big endian
        p[17] = (DMX_CHANNELS and 0xFF).toByte()
        data.copyInto(p, HEADER_SIZE, 0, DMX_CHANNELS)
    }

    companion object {
        const val ARTNET_PORT = 6454
        const val DMX_CHANNELS = 512
        const val MAX_UNIVERSE = 32767
        const val MAX_RATE_HZ = 44
        const val DEFAULT_MAX_RATE_HZ = 44
        const val DEFAULT_KEEP_ALIVE_MS = 1000
        const val MIN_KEEP_ALIVE_MS = 100
        const val MAX_KEEP_ALIVE_MS = 4000
        private const val HEADER_SIZE = 18
    }
}
