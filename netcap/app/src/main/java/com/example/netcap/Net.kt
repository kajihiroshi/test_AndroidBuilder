package com.example.netcap

import android.content.Context

/** Loads the device's network interfaces (via the root helper, which reads /sys/class/net). */
suspend fun loadIfaces(context: Context): List<IfaceInfo> =
    Root.helperLines(context, "ifaces").mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 5 || f[0] != "I") return@mapNotNull null
        IfaceInfo(name = f[1], index = f[2].toIntOrNull() ?: -1, up = f[3] == "1", address = f[4])
    }.sortedWith(
        // Interfaces with an address first, loopback last.
        compareByDescending<IfaceInfo> { it.address.isNotEmpty() && it.name != "lo" }.thenBy { it.name },
    )

/** A network interface the capture can be bound to. */
data class IfaceInfo(
    val name: String,
    val index: Int,
    val up: Boolean,
    val address: String,  // first IPv4/IPv6 address, or "" if none
) {
    val label: String get() = buildString {
        append(name)
        if (address.isNotEmpty()) append("  $address")
        if (!up) append("  (down)")
    }
}

fun formatBytes(n: Long): String {
    if (n < 1024) return "$n B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = n.toDouble() / 1024
    var i = 0
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    return "%.1f %s".format(v, units[i])
}

fun formatCount(n: Long): String = when {
    n < 1000 -> n.toString()
    n < 1_000_000 -> "%.1fk".format(n / 1000.0)
    else -> "%.1fM".format(n / 1_000_000.0)
}
