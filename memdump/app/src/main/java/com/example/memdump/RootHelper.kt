package com.example.memdump

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale

/**
 * Runs as root in its own process. Root.startHelper() starts it with
 * `su` + `app_process`, using this APK as the class path, so no native code is needed.
 *
 * Commands and their tab-separated output lines:
 *   list                                   P pid uid oomAdj rssKb name   (one line per process)
 *   maps <pid>                             M <line of /proc/pid/maps>
 *   dump <pid> <dir> <APP|ALL> <pause 0|1> [apk files to copy...]
 *       S helperPid | O outputDir | T regions totalBytes | R index path | B bytesDone
 *       D files bytes unreadablePages apksCopied
 * Any command can end with:                E message
 */
object RootHelper {
    private const val PAGE = 4096

    private class Cancelled : Exception()

    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            when (args.getOrNull(0)) {
                "list" -> list()
                "maps" -> File("/proc/${args[1].toInt()}/maps").forEachLine { emit("M\t$it") }
                "dump" -> dump(args[1].toInt(), args[2], DumpMode.valueOf(args[3]), args[4] == "1", args.drop(5))
                else -> emit("E\tUnknown command: ${args.joinToString(" ")}")
            }
            0
        } catch (e: Cancelled) {
            1
        } catch (e: Throwable) {
            emit("E\t${e.message ?: e.javaClass.simpleName}")
            1
        }
        System.out.flush()
        System.exit(code)
    }

    /** Prints one line; stops the work when the app has gone away (cancel). */
    private fun emit(line: String) {
        println(line)
        System.out.flush()
        if (System.out.checkError()) throw Cancelled()
    }

    private val spaces = Regex("\\s+")

    private fun list() {
        val dirs = File("/proc").listFiles() ?: throw IOException("Cannot read /proc")
        for (dir in dirs) {
            val pid = dir.name.toIntOrNull() ?: continue
            runCatching<String?> {
                // cmdline holds the process name: the package name for apps (e.g. "com.game" or "com.game:remote").
                val name = String(File(dir, "cmdline").readBytes()).substringBefore('\u0000').trim()
                if (name.isEmpty()) return@runCatching null  // kernel thread
                var uid = -1
                var rssKb = 0L
                File(dir, "status").forEachLine { l ->
                    if (l.startsWith("Uid:")) uid = l.substring(4).trim().split(spaces)[0].toInt()
                    if (l.startsWith("VmRSS:")) rssKb = l.substring(6).trim().split(spaces)[0].toLong()
                }
                val oom = File(dir, "oom_score_adj").readText().trim().toIntOrNull() ?: 0
                "P\t$pid\t$uid\t$oom\t$rssKb\t${name.replace('\t', ' ')}"
            }.getOrNull()?.let(::emit)  // a process that ended meanwhile is skipped
        }
    }

    private fun dump(pid: Int, requestedDir: String, mode: DumpMode, pause: Boolean, apks: List<String>) {
        emit("S\t${Os.getpid()}")
        val mapsText = File("/proc/$pid/maps").readText()
        val selected = mapsText.lineSequence().mapNotNull(Regions::parse).filter { Regions.include(it, mode) }.toList()
        val total = selected.sumOf { it.size }

        val out = makeDir(requestedDir)
        emit("O\t${out.path}")
        if (out.usableSpace < total + (64L shl 20)) {
            throw IOException("Not enough free space: the dump needs ${formatBytes(total)}, ${formatBytes(out.usableSpace)} is free")
        }
        emit("T\t${selected.size}\t$total")

        val processName = runCatching { String(File("/proc/$pid/cmdline").readBytes()).substringBefore('\u0000') }.getOrDefault("?")
        writeFile(File(out, "maps.txt"), mapsText)
        writeFile(
            File(out, "info.txt"),
            "Process: $processName\nPID: $pid\nMode: ${mode.title}\n" +
                "Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n" +
                "Regions: ${selected.size}\nBytes: $total\nPaused while dumping: $pause\n\n" +
                "Each region is saved as <index>_<start>-<end>_<perms>_<name>.bin.\n" +
                "regions.tsv lists them; maps.txt is the full memory map. Unreadable pages are saved as zeros.\n",
        )

        val index = StringBuilder("file\tstart\tend\tperms\toffset\tpath\tunreadable_pages\n")
        val buf = ByteArray(1 shl 20)
        var done = 0L
        var reported = 0L
        var badPages = 0L
        if (pause) Os.kill(pid, OsConstants.SIGSTOP)
        try {
            RandomAccessFile("/proc/$pid/mem", "r").use { mem ->
                selected.forEachIndexed { i, r ->
                    emit("R\t$i\t${r.path.ifEmpty { "[anonymous]" }}")
                    val file = File(out, Regions.fileName(i, r))
                    var regionBad = 0L
                    FileOutputStream(file).use { fos ->
                        var pos = r.start
                        while (pos < r.end) {
                            val n = minOf(buf.size.toLong(), r.end - pos).toInt()
                            if (!readAt(mem, pos, buf, 0, n)) {
                                if (!File("/proc/$pid").exists()) throw IOException("The process has ended")
                                // Some pages cannot be read (guard pages, swapped device memory):
                                // read page by page and save the unreadable ones as zeros.
                                var off = 0
                                while (off < n) {
                                    val m = minOf(PAGE, n - off)
                                    if (!readAt(mem, pos + off, buf, off, m)) {
                                        Arrays.fill(buf, off, off + m, 0)
                                        regionBad++
                                    }
                                    off += m
                                }
                            }
                            fos.write(buf, 0, n)
                            pos += n
                            done += n
                            if (done - reported >= 8L shl 20) {
                                reported = done
                                emit("B\t$done")
                            }
                        }
                    }
                    fixOwner(file)
                    badPages += regionBad
                    index.append(file.name).append('\t').append("%x".format(r.start)).append('\t')
                        .append("%x".format(r.end)).append('\t').append(r.perms).append('\t')
                        .append("%x".format(r.offset)).append('\t').append(r.path).append('\t')
                        .append(regionBad).append('\n')
                }
            }
        } finally {
            if (pause) runCatching { Os.kill(pid, OsConstants.SIGCONT) }
            writeFile(File(out, "regions.tsv"), index.toString())
        }

        var apkCount = 0
        if (apks.isNotEmpty()) {
            val apkDir = File(out, "apk").also { it.mkdirs(); fixOwner(it) }
            for (path in apks) {
                runCatching {
                    val dst = File(apkDir, File(path).name)
                    File(path).copyTo(dst, overwrite = true)
                    fixOwner(dst)
                    apkCount++
                }
            }
        }
        emit("D\t${selected.size}\t$done\t$badPages\t$apkCount")
    }

    private fun readAt(mem: RandomAccessFile, pos: Long, buf: ByteArray, off: Int, len: Int): Boolean =
        try {
            mem.seek(pos)
            mem.readFully(buf, off, len)
            true
        } catch (e: IOException) {
            false
        }

    // ---------------------------------------------------------------- output folder

    /** Owner and mode copied from the existing parent folder, so normal apps can see the files. */
    private var ownerUid = -1
    private var ownerGid = -1
    private var dirMode = 0
    private var fileMode = 0

    /**
     * Creates the output folder. "/sdcard/..." is written through /data/media/0, the real
     * storage behind /sdcard: in a root shell /sdcard may be a private, empty view.
     */
    private fun makeDir(path: String): File {
        val candidates = mutableListOf<String>()
        for (prefix in listOf("/sdcard/", "/storage/emulated/0/", "/storage/self/primary/")) {
            if (path.startsWith(prefix) && File("/data/media/0").isDirectory) candidates += "/data/media/0/" + path.removePrefix(prefix)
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
                dirMode = st.st_mode and 0x1ff  // rwxrwxrwx bits
                fileMode = dirMode and 0x1b6  // the same without x bits (0666)
            }
            // Fix every folder created between the existing parent and the output folder.
            var d: File? = dir
            while (d != null && d.path != existing.path) {
                fixOwner(d)
                d = d.parentFile
            }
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

    private fun writeFile(f: File, text: String) {
        f.writeText(text)
        fixOwner(f)
    }
}
