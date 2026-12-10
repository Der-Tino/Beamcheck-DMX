package io.github.dertino.beamcheck

import android.net.Network
import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Sends one full Art-Net universe (ArtDmx, 512 channels) at a fixed frame rate
 * on a background thread. Values are plain 8-bit DMX (0-255).
 */
class ArtNetSender {

    /** 15-bit Art-Net port address (Net + Sub-Net + Universe), 0..32767. */
    @Volatile var universe: Int = 0

    /** Destination: broadcast address of the local network or a node's IP. */
    @Volatile var target: InetAddress? = null

    /** Network to bind the socket to (important when Wi-Fi has no internet). */
    @Volatile var network: Network? = null

    /** Called from the sender thread. fatal = sending has stopped. */
    var onError: ((message: String, fatal: Boolean) -> Unit)? = null

    private val dmx = ByteArray(DMX_CHANNELS)
    private val lock = Any()

    @Volatile private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun setDmx(values: ByteArray) {
        synchronized(lock) { values.copyInto(dmx, 0, 0, DMX_CHANNELS) }
    }

    fun start() {
        if (running) return
        running = true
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

    private fun loop() {
        val packet = ByteArray(HEADER_SIZE + DMX_CHANNELS)
        var socket: DatagramSocket? = null
        var boundTo: Network? = null
        var sequence = 1
        var lastWarningAt = 0L

        try {
            while (running) {
                val net = network
                if (socket == null || net != boundTo) {
                    socket?.close()
                    socket = DatagramSocket().also { s ->
                        s.broadcast = true
                        net?.bindSocket(s)
                    }
                    boundTo = net
                }

                val dest = target
                if (dest != null) {
                    fillPacket(packet, universe, sequence)
                    sequence = if (sequence >= 255) 1 else sequence + 1
                    try {
                        socket!!.send(DatagramPacket(packet, packet.size, dest, ARTNET_PORT))
                    } catch (e: IOException) {
                        // Short Wi-Fi hiccups must not stop the sender; warn at most every 5 s.
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastWarningAt > 5_000) {
                            lastWarningAt = now
                            onError?.invoke("Send failed: ${e.message}", false)
                        }
                    }
                }

                Thread.sleep(FRAME_INTERVAL_MS)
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

    private fun fillPacket(p: ByteArray, universe: Int, sequence: Int) {
        ARTNET_ID.copyInto(p, 0)                          // "Art-Net\0"
        p[8] = 0x00; p[9] = 0x50                          // OpCode OpDmx 0x5000, little endian
        p[10] = 0x00; p[11] = 14                          // Protocol version 14, big endian
        p[12] = sequence.toByte()                         // Sequence 1..255
        p[13] = 0x00                                      // Physical port (informational)
        p[14] = (universe and 0xFF).toByte()              // SubUni: Sub-Net + Universe
        p[15] = ((universe shr 8) and 0x7F).toByte()      // Net
        p[16] = (DMX_CHANNELS shr 8).toByte()             // Length, big endian
        p[17] = (DMX_CHANNELS and 0xFF).toByte()
        synchronized(lock) { dmx.copyInto(p, HEADER_SIZE) }
    }

    companion object {
        const val ARTNET_PORT = 6454
        const val DMX_CHANNELS = 512
        const val MAX_UNIVERSE = 32767
        private const val HEADER_SIZE = 18
        private const val FRAME_INTERVAL_MS = 33L       // ~30 frames per second
        private val ARTNET_ID = byteArrayOf(
            'A'.code.toByte(), 'r'.code.toByte(), 't'.code.toByte(), '-'.code.toByte(),
            'N'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(), 0
        )
    }
}
