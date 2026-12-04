package com.example.netcap

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException

/**
 * Runs as root in its own process (Root.startHelper starts it with `su` + `app_process`,
 * using this APK as the class path, so no native code is needed).
 *
 * Commands and their tab-separated output lines:
 *   list                         P pid uid oomAdj conns name        (one line per process)
 *   ifaces                       I name index up address            (one line per interface)
 *   capture <ALL|pid> <iface|ALL> <snaplen> <dir> <file>
 *       S helperPid | O path | F bindDescription
 *       B packetsWritten bytesWritten framesSeen   (progress, ~2x/second)
 *       D packetsWritten bytesWritten framesSeen   (final summary)
 * Any command can end with:      E message
 *
 * Capture opens a packet socket (AF_PACKET, SOCK_RAW) — the same mechanism tcpdump uses — and
 * writes a standard libpcap file (Ethernet link type) that Wireshark / tcpdump can open. For a
 * single process it keeps only frames whose TCP/UDP endpoints belong to that process's sockets,
 * re-reading the process's sockets twice a second so new connections are picked up.
 */
object RootHelper {
    // Constants that android.system.OsConstants does not expose.
    private const val AF_PACKET = 17
    private const val SOCK_RAW = 3
    private const val ETH_P_ALL = 0x0003
    private const val LINKTYPE_ETHERNET = 1

    @Volatile private var pcap: BufferedOutputStream? = null
    @Volatile private var pcapFile: File? = null

    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            when (args.getOrNull(0)) {
                "list" -> list()
                "ifaces" -> ifaces()
                "capture" -> capture(args[1], args[2], args[3].toInt(), args[4], args[5])
                else -> emit("E\tUnknown command: ${args.joinToString(" ")}")
            }
            0
        } catch (e: Throwable) {
            emit("E\t${e.message ?: e.javaClass.simpleName}")
            1
        }
        System.out.flush()
        System.exit(code)
    }

    private fun emit(line: String) {
        println(line)
        System.out.flush()
    }

    private val spaces = Regex("\\s+")

    // ---------------------------------------------------------------- process list

    private fun list() {
        val netInodes = networkSocketInodes()
        val dirs = File("/proc").listFiles() ?: throw IOException("Cannot read /proc")
        for (dir in dirs) {
            val pid = dir.name.toIntOrNull() ?: continue
            runCatching<String?> {
                val name = String(File(dir, "cmdline").readBytes()).substringBefore('\u0000').trim()
                if (name.isEmpty()) return@runCatching null  // kernel thread
                var uid = -1
                File(dir, "status").forEachLine { l ->
                    if (l.startsWith("Uid:")) uid = l.substring(4).trim().split(spaces)[0].toInt()
                }
                val oom = File(dir, "oom_score_adj").readText().trim().toIntOrNull() ?: 0
                val conns = socketInodesOf(pid).count { it in netInodes }
                "P\t$pid\t$uid\t$oom\t$conns\t${name.replace('\t', ' ')}"
            }.getOrNull()?.let(::emit)  // a process that ended meanwhile is skipped
        }
    }

    /** Inodes of every TCP/UDP socket on the device (from /proc/net). */
    private fun networkSocketInodes(): Set<Long> {
        val set = HashSet<Long>()
        for (f in listOf("tcp", "tcp6", "udp", "udp6")) {
            val file = File("/proc/net/$f")
            if (!file.exists()) continue
            file.useLines { lines ->
                lines.drop(1).forEach { line ->
                    val fields = line.trim().split(spaces)
                    if (fields.size > 9) fields[9].toLongOrNull()?.let(set::add)
                }
            }
        }
        return set
    }

    /** Socket inodes a process holds open (from /proc/<pid>/fd symlinks "socket:[inode]"). */
    private fun socketInodesOf(pid: Int): Set<Long> {
        val fds = File("/proc/$pid/fd").listFiles() ?: return emptySet()
        val set = HashSet<Long>()
        for (fd in fds) {
            val target = runCatching { Os.readlink(fd.path) }.getOrNull() ?: continue
            if (target.startsWith("socket:[")) {
                target.substring(8, target.length - 1).toLongOrNull()?.let(set::add)
            }
        }
        return set
    }

    // ---------------------------------------------------------------- interfaces

    private fun ifaces() {
        val netDir = File("/sys/class/net").listFiles() ?: throw IOException("Cannot read /sys/class/net")
        for (dir in netDir) {
            val name = dir.name
            val index = runCatching { File(dir, "ifindex").readText().trim().toInt() }.getOrDefault(-1)
            val up = runCatching {
                val op = File(dir, "operstate").readText().trim()
                op == "up" || op == "unknown"  // loopback reports "unknown" but is usable
            }.getOrDefault(false)
            val addr = runCatching {
                java.net.NetworkInterface.getByName(name)?.inetAddresses?.toList()
                    ?.firstOrNull { !it.isLinkLocalAddress }?.hostAddress.orEmpty()
            }.getOrDefault("")
            emit("I\t$name\t$index\t${if (up) 1 else 0}\t$addr")
        }
    }

    // ---------------------------------------------------------------- capture

    private fun capture(target: String, iface: String, snaplen: Int, dirPath: String, fileName: String) {
        emit("S\t${Os.getpid()}")
        val pid = if (target == "ALL") -1 else target.toInt()

        val dir = makeDir(dirPath)
        val file = File(dir, fileName)
        pcapFile = file
        emit("O\t$dirPath/$fileName")  // the path the user knows (/sdcard/...), even if written via /data/media/0
        val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
        pcap = out
        // Flush and hand the file to the app's user even if the helper is killed with a signal.
        Runtime.getRuntime().addShutdownHook(Thread { closePcap() })
        writeGlobalHeader(out, snaplen)

        val fd: FileDescriptor = Os.socket(AF_PACKET, SOCK_RAW, htons(ETH_P_ALL))
        try {
            val bind = bindToInterface(fd, iface)
            emit("F\t$bind")
            // Wake the read loop ~twice a second so we can refresh the filter and report progress.
            Os.setsockoptTimeval(fd, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(400))

            var filter = if (pid < 0) null else Filter.of(socketInodesOf(pid))
            var lastRefresh = System.currentTimeMillis()
            val frame = ByteArray(65536)
            var written = 0L
            var bytes = 0L
            var seen = 0L

            while (true) {
                val n = try {
                    Os.read(fd, frame, 0, frame.size)
                } catch (e: ErrnoException) {
                    when (e.errno) {
                        OsConstants.EAGAIN, OsConstants.EINTR -> -1  // timeout / interrupted: fall through to the tick
                        else -> throw e
                    }
                }
                if (n > 0) {
                    seen++
                    if (filter == null || filter.matches(frame, n)) {
                        val caplen = minOf(n, snaplen)
                        writeRecord(out, frame, caplen, n)
                        written++
                        bytes += caplen
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastRefresh >= 500) {
                    lastRefresh = now
                    if (pid >= 0) {
                        if (!File("/proc/$pid").exists()) { emit("E\tThe process has ended"); break }
                        filter = Filter.of(socketInodesOf(pid))
                    }
                    out.flush()
                    emit("B\t$written\t$bytes\t$seen")
                    if (System.out.checkError()) break  // the app closed the pipe: stop
                    if (file.usableSpace < (32L shl 20)) { emit("E\tStopping: less than 32 MB of free space left"); break }
                }
            }
            emit("D\t$written\t$bytes\t$seen")
        } finally {
            runCatching { Os.close(fd) }
            closePcap()
        }
    }

    @Synchronized
    private fun closePcap() {
        val out = pcap ?: return
        pcap = null
        runCatching { out.flush() }
        runCatching { out.close() }
        pcapFile?.let(::fixOwner)
    }

    /** Best effort: bind the packet socket to one interface. Needs PacketSocketAddress (API 31+). */
    private fun bindToInterface(fd: FileDescriptor, iface: String): String {
        if (iface == "ALL") return "all interfaces"
        val index = runCatching { java.net.NetworkInterface.getByName(iface)?.index ?: -1 }.getOrDefault(-1)
        if (index <= 0) return "all interfaces (interface $iface not found)"
        return try {
            // API 31: PacketSocketAddress(int sllProtocol, int sllIfindex, byte[] sllAddr)
            val cls = Class.forName("android.system.PacketSocketAddress")
            val ctor = cls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, ByteArray::class.java)
            val addr = ctor.newInstance(htons(ETH_P_ALL), index, ByteArray(6)) as java.net.SocketAddress
            Os.bind(fd, addr)
            iface
        } catch (e: Throwable) {
            "all interfaces (cannot bind to $iface on this Android version)"
        }
    }

    private fun htons(v: Int): Int = ((v and 0xff) shl 8) or ((v shr 8) and 0xff)

    // ---------------------------------------------------------------- libpcap writer

    private fun writeGlobalHeader(out: BufferedOutputStream, snaplen: Int) {
        le32(out, 0xa1b2c3d4.toInt())  // magic
        le16(out, 2); le16(out, 4)     // version 2.4
        le32(out, 0)                   // thiszone
        le32(out, 0)                   // sigfigs
        le32(out, snaplen)             // snaplen
        le32(out, LINKTYPE_ETHERNET)   // network
    }

    private fun writeRecord(out: BufferedOutputStream, frame: ByteArray, caplen: Int, origLen: Int) {
        val t = System.currentTimeMillis()
        le32(out, (t / 1000).toInt())
        le32(out, ((t % 1000) * 1000).toInt())
        le32(out, caplen)
        le32(out, origLen)
        out.write(frame, 0, caplen)
    }

    private fun le16(out: BufferedOutputStream, v: Int) {
        out.write(v and 0xff); out.write((v shr 8) and 0xff)
    }

    private fun le32(out: BufferedOutputStream, v: Int) {
        out.write(v and 0xff); out.write((v shr 8) and 0xff)
        out.write((v shr 16) and 0xff); out.write((v shr 24) and 0xff)
    }

    // ---------------------------------------------------------------- output folder (as in MemDump)

    private var ownerUid = -1
    private var ownerGid = -1
    private var dirMode = 0
    private var fileMode = 0

    private fun makeDir(path: String): File {
        val candidates = mutableListOf<String>()
        for (prefix in listOf("/sdcard/", "/storage/emulated/0/", "/storage/self/primary/")) {
            if (path.startsWith(prefix) && File("/data/media/0").isDirectory) {
                candidates += "/data/media/0/" + path.removePrefix(prefix)
            }
        }
        candidates += path
        for (c in candidates) {
            val dir = File(c)
            var existing = dir.parentFile
            while (existing != null && !existing.isDirectory) existing = existing.parentFile
            if (existing == null || !(dir.mkdirs() || dir.isDirectory)) continue
            runCatching {
                val st = Os.stat(existing.path)
                ownerUid = st.st_uid
                ownerGid = st.st_gid
                dirMode = st.st_mode and 0x1ff
                fileMode = dirMode and 0x1b6
            }
            var d: File? = dir
            while (d != null && d.path != existing.path) { fixOwner(d); d = d.parentFile }
            return dir
        }
        throw IOException("Cannot create the folder $path")
    }

    private fun fixOwner(f: File) {
        if (ownerUid < 0) return
        runCatching {
            Os.chown(f.path, ownerUid, ownerGid)
            Os.chmod(f.path, if (f.isDirectory) dirMode else fileMode)
        }
    }
}
