package com.example.memdump

/** One line of /proc/<pid>/maps, e.g. "7f12a000-7f12c000 rw-p 00000000 00:00 0   [anon:libc_malloc]". */
data class Region(
    val start: Long,
    val end: Long,
    val perms: String,
    val offset: Long,
    val path: String,
) {
    val size: Long get() = end - start
    val readable: Boolean get() = perms.startsWith("r")
}

enum class DumpMode(val title: String, val description: String) {
    APP("App memory", "Heap, stack, anonymous memory and the app's own files. Skips Android system libraries."),
    ALL("All readable memory", "Every readable region, including system libraries (much larger)."),
}

/** Parsing /proc/<pid>/maps and choosing which regions to dump. Used by the app and by RootHelper. */
object Regions {
    /** File-backed mappings that belong to Android itself, not to the app. */
    private val systemPrefixes = listOf(
        "/system/", "/apex/", "/vendor/", "/product/", "/system_ext/", "/odm/",
        "/data/dalvik-cache/", "/data/misc/",
    )

    /** Kernel pages that cannot (or must not) be read through /proc/<pid>/mem. */
    private val specialNames = setOf("[vvar]", "[vsyscall]", "[vectors]", "[vvar_vclock]")

    private val spaces = Regex("\\s+")

    fun parse(line: String): Region? {
        val f = line.trim().split(spaces, limit = 6)
        if (f.size < 5) return null
        val range = f[0].split('-')
        if (range.size != 2) return null
        return runCatching {
            Region(
                start = java.lang.Long.parseUnsignedLong(range[0], 16),
                end = java.lang.Long.parseUnsignedLong(range[1], 16),
                perms = f[1],
                offset = java.lang.Long.parseUnsignedLong(f[2], 16),
                path = f.getOrElse(5) { "" }.trim(),
            )
        }.getOrNull()
    }

    fun include(r: Region, mode: DumpMode): Boolean {
        if (!r.readable || r.start < 0 || r.end <= r.start) return false  // start < 0: top-of-address-space kernel page
        if (r.path in specialNames) return false
        // Device memory (GPU buffers etc.) can hang or fail when read; ashmem/zero are ordinary memory.
        if (r.path.startsWith("/dev/") && !r.path.startsWith("/dev/ashmem") && !r.path.startsWith("/dev/zero")) return false
        return when (mode) {
            DumpMode.ALL -> true
            DumpMode.APP -> systemPrefixes.none { r.path.startsWith(it) }
        }
    }

    /** e.g. "00042_7f12a000-7f12c000_rw-p_libil2cpp.so.bin" (sorted like the address space). */
    fun fileName(index: Int, r: Region): String {
        val name = r.path.substringAfterLast('/').ifEmpty { r.path }.ifEmpty { "anon" }
            .replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').take(60).ifEmpty { "anon" }
        return "%05d_%x-%x_%s_%s.bin".format(index, r.start, r.end, r.perms, name)
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
