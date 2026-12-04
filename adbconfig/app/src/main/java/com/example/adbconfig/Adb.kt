package com.example.adbconfig

import java.net.Inet4Address
import java.net.NetworkInterface

/** The device's current ADB settings. */
data class AdbState(
    val rootOk: Boolean,
    val adbEnabled: Boolean,     // Developer options "USB debugging"
    val tcpPort: Int,            // service.adb.tcp.port: >0 = listening on TCP, else USB only
    val persistent: Boolean,     // survives reboot (persist.adb.tcp.port set)
    val ips: List<String>,       // this device's non-loopback IPv4 addresses
) {
    val remote: Boolean get() = tcpPort > 0
    val mode: String get() = if (remote) "Remote (Wi-Fi / TCP, port $tcpPort)" else "Local (USB only)"
}

/**
 * Reads and changes how adbd (the on-device ADB daemon) accepts connections.
 * Switching modes restarts adbd, which briefly drops any current ADB session.
 */
object Adb {
    const val DEFAULT_PORT = 5555

    suspend fun read(): AdbState {
        val root = Root.available()
        val enabled = Root.runAsRoot("settings get global adb_enabled").trim().startsWith("1")
        val port = Root.runAsRoot("getprop service.adb.tcp.port").trim().toIntOrNull() ?: -1
        val persist = Root.runAsRoot("getprop persist.adb.tcp.port").trim().toIntOrNull()?.let { it > 0 } ?: false
        return AdbState(root, enabled, port, persist, localIps())
    }

    /** Local mode: adbd listens on USB only (clears the TCP port), then restarts adbd. */
    suspend fun setLocal(): String =
        Root.runAsRoot(
            "setprop persist.adb.tcp.port ''; setprop service.adb.tcp.port -1; stop adbd; start adbd; echo done",
        )

    /** Remote mode: adbd listens on [port] over TCP, then restarts adbd. */
    suspend fun setRemote(port: Int, persistent: Boolean): String {
        val persistLine = if (persistent) "setprop persist.adb.tcp.port $port; " else "setprop persist.adb.tcp.port ''; "
        return Root.runAsRoot(
            persistLine + "setprop service.adb.tcp.port $port; stop adbd; start adbd; echo done",
        )
    }

    /** Turns USB debugging on or off (Developer options). */
    suspend fun setAdbEnabled(on: Boolean): String =
        Root.runAsRoot("settings put global adb_enabled ${if (on) 1 else 0}; echo done")

    /** Restarts adbd without changing the mode. */
    suspend fun restart(): String = Root.runAsRoot("stop adbd; start adbd; echo done")

    private fun localIps(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress ?: "" }
            .filter { it.isNotEmpty() }
            .toList()
    } catch (e: Exception) {
        emptyList()
    }
}
