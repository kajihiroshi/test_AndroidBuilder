package com.example.netcap

import java.io.File

/**
 * Keeps only the frames that belong to one process, by matching a captured packet's TCP/UDP
 * endpoints against the local/remote addresses of the sockets the process currently owns.
 *
 * Built from /proc/net/{tcp,tcp6,udp,udp6}: each row there carries a socket inode; the rows whose
 * inode the process holds open (from /proc/<pid>/fd) give the endpoints to match.
 */
class Filter private constructor(
    private val v4: Set<Long>,         // (ip << 16) | port, for IPv4 endpoints
    private val v6: Set<String>,       // "<16-byte hex>:port", for IPv6 endpoints
    private val wildcardPorts: Set<Int>,  // ports of sockets bound to 0.0.0.0 / :: (listeners)
) {
    companion object {
        private val spaces = Regex("\\s+")

        fun of(pidInodes: Set<Long>): Filter {
            val v4 = HashSet<Long>()
            val v6 = HashSet<String>()
            val wild = HashSet<Int>()
            for (proto in listOf("tcp", "tcp6", "udp", "udp6")) {
                val file = File("/proc/net/$proto")
                if (!file.exists()) continue
                val v6row = proto.endsWith("6")
                file.useLines { lines ->
                    lines.drop(1).forEach { line ->
                        val f = line.trim().split(spaces)
                        if (f.size <= 9) return@forEach
                        val inode = f[9].toLongOrNull() ?: return@forEach
                        if (inode !in pidInodes) return@forEach
                        add(f[1], v6row, v4, v6, wild)  // local address
                        add(f[2], v6row, v4, v6, wild)  // remote address
                    }
                }
            }
            return Filter(v4, v6, wild)
        }

        private fun add(field: String, v6row: Boolean, v4: HashSet<Long>, v6: HashSet<String>, wild: HashSet<Int>) {
            val colon = field.lastIndexOf(':')
            if (colon < 0) return
            val port = field.substring(colon + 1).toIntOrNull(16) ?: return
            if (port == 0) return  // an unbound socket end
            val hex = field.substring(0, colon)
            if (v6row) {
                if (isZeroHex(hex)) wild.add(port) else v6.add(procV6(hex) + ":" + port)
            } else {
                val ip = procV4(hex) ?: return
                if (ip == 0) wild.add(port) else v4.add(key(ip, port))
            }
        }

        private fun isZeroHex(hex: String) = hex.all { it == '0' }

        private fun key(ip: Int, port: Int): Long = ((ip.toLong() and 0xffffffffL) shl 16) or port.toLong()

        /** /proc IPv4 is 8 hex chars, little-endian; return it as a big-endian (on-the-wire) int. */
        private fun procV4(hex: String): Int? {
            if (hex.length != 8) return null
            val p0 = hex.substring(0, 2).toIntOrNull(16) ?: return null
            val p1 = hex.substring(2, 4).toIntOrNull(16) ?: return null
            val p2 = hex.substring(4, 6).toIntOrNull(16) ?: return null
            val p3 = hex.substring(6, 8).toIntOrNull(16) ?: return null
            return p0 or (p1 shl 8) or (p2 shl 16) or (p3 shl 24)
        }

        /** /proc IPv6 is 32 hex chars: four little-endian 32-bit words. Return the 16 on-the-wire bytes as hex. */
        private fun procV6(hex: String): String {
            if (hex.length != 32) return hex.lowercase()
            val sb = StringBuilder(32)
            for (w in 0 until 4) {
                val g = hex.substring(w * 8, w * 8 + 8)
                for (b in 3 downTo 0) sb.append(g.substring(b * 2, b * 2 + 2))
            }
            return sb.toString().lowercase()
        }
    }

    /** True when the Ethernet frame's TCP/UDP endpoints belong to the process. */
    fun matches(frame: ByteArray, n: Int): Boolean {
        if (n < 14) return false
        var ether = u16(frame, 12)
        var l3 = 14
        if (ether == 0x8100) {  // 802.1Q VLAN tag
            if (n < 18) return false
            ether = u16(frame, 16)
            l3 = 18
        }
        return when (ether) {
            0x0800 -> matchV4(frame, n, l3)
            0x86DD -> matchV6(frame, n, l3)
            else -> false
        }
    }

    private fun matchV4(frame: ByteArray, n: Int, l3: Int): Boolean {
        if (n < l3 + 20) return false
        val proto = frame[l3 + 9].toInt() and 0xff
        if (proto != 6 && proto != 17) return false  // not TCP/UDP: no ports to attribute
        val ihl = (frame[l3].toInt() and 0x0f) * 4
        val l4 = l3 + ihl
        if (n < l4 + 4) return false
        val src = beInt(frame, l3 + 12)
        val dst = beInt(frame, l3 + 16)
        val sp = u16(frame, l4)
        val dp = u16(frame, l4 + 2)
        return key(src, sp) in v4 || key(dst, dp) in v4 || sp in wildcardPorts || dp in wildcardPorts
    }

    private fun matchV6(frame: ByteArray, n: Int, l3: Int): Boolean {
        if (n < l3 + 40) return false
        val nh = frame[l3 + 6].toInt() and 0xff
        if (nh != 6 && nh != 17) return false
        val l4 = l3 + 40
        if (n < l4 + 4) return false
        val src = hex16(frame, l3 + 8)
        val dst = hex16(frame, l3 + 24)
        val sp = u16(frame, l4)
        val dp = u16(frame, l4 + 2)
        return "$src:$sp" in v6 || "$dst:$dp" in v6 || sp in wildcardPorts || dp in wildcardPorts
    }

    private fun u16(b: ByteArray, off: Int) = ((b[off].toInt() and 0xff) shl 8) or (b[off + 1].toInt() and 0xff)

    private fun beInt(b: ByteArray, off: Int) =
        ((b[off].toInt() and 0xff) shl 24) or ((b[off + 1].toInt() and 0xff) shl 16) or
            ((b[off + 2].toInt() and 0xff) shl 8) or (b[off + 3].toInt() and 0xff)

    private fun hex16(b: ByteArray, off: Int): String {
        val sb = StringBuilder(32)
        for (i in 0 until 16) sb.append("%02x".format(b[off + i].toInt() and 0xff))
        return sb.toString()
    }
}
