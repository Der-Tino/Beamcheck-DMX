package io.github.dertino.beamcheck

/** Small helpers for the Art-Net packet format (Art-Net 4). */
object ArtNet {
    const val OP_POLL = 0x2000
    const val OP_POLL_REPLY = 0x2100
    const val OP_DMX = 0x5000
    const val PROTOCOL_VERSION = 14

    private val ID = byteArrayOf(
        'A'.code.toByte(), 'r'.code.toByte(), 't'.code.toByte(), '-'.code.toByte(),
        'N'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(), 0
    )

    /** Writes "Art-Net\0", the OpCode (little endian) and protocol version 14 (big endian). */
    fun writeHeader(p: ByteArray, opCode: Int) {
        ID.copyInto(p, 0)
        p[8] = (opCode and 0xFF).toByte()
        p[9] = ((opCode shr 8) and 0xFF).toByte()
        p[10] = 0
        p[11] = PROTOCOL_VERSION.toByte()
    }

    /** ArtPoll: asks every Art-Net device in the network to answer with an ArtPollReply. */
    fun pollPacket(): ByteArray {
        val p = ByteArray(14)
        writeHeader(p, OP_POLL)
        p[12] = 0x00      // Flags: no diagnostics, reply only when polled
        p[13] = 0x00      // DiagPriority
        return p
    }

    /** Returns the OpCode, or -1 if this is not an Art-Net packet. */
    fun opCode(p: ByteArray, length: Int): Int {
        if (length < 10) return -1
        for (i in 0 until 8) if (p[i] != ID[i]) return -1
        return (p[8].toInt() and 0xFF) or ((p[9].toInt() and 0xFF) shl 8)
    }

    /** Reads a zero-terminated ASCII string. */
    fun readString(p: ByteArray, offset: Int, maxLen: Int, length: Int): String {
        val end = minOf(offset + maxLen, length)
        if (offset >= end) return ""
        var stop = offset
        while (stop < end && p[stop].toInt() != 0) stop++
        return String(p, offset, stop - offset, Charsets.US_ASCII).trim()
    }
}
