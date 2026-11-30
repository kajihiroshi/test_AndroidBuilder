package com.example.deviceinfo

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

data class EmulatorResult(
    val isEmulator: Boolean,
    /** Name of the emulator product when it can be identified, e.g. "LDPlayer". */
    val product: String?,
    /** Human-readable list of the checks that matched. */
    val signals: List<String>,
)

/**
 * Detects emulators, including ones that disguise themselves as real phones
 * (LDPlayer, BlueStacks, Nox, MEmu report a real brand/model in Build.*).
 * Each check is a heuristic; together they are hard to fake completely.
 */
object EmulatorDetector {

    private class Marker(
        val product: String,
        val files: List<String> = emptyList(),
        val packages: List<String> = emptyList(),
    )

    private val markers = listOf(
        Marker(
            "LDPlayer",
            files = listOf(
                "/system/bin/ldinit", "/system/bin/ldmountsf",
                "/system/lib/libldutils.so", "/system/lib64/libldutils.so",
            ),
            packages = listOf("com.android.flysilkworm", "com.ldmnq.launcher3"),
        ),
        Marker(
            "BlueStacks",
            files = listOf("/data/.bluestacks.prop"),
            packages = listOf("com.bluestacks.home", "com.bluestacks.appmart", "com.bluestacks.settings"),
        ),
        Marker(
            "Nox",
            files = listOf(
                "/system/bin/nox-prop", "/system/bin/nox-vbox-sf",
                "/system/lib/libnoxspeedup.so", "/system/lib/libnoxd.so",
            ),
            packages = listOf("com.bignox.app"),
        ),
        Marker(
            "MEmu",
            files = listOf("/system/bin/microvirt-prop", "/system/bin/microvirtd", "/system/lib/libmicrovirt.so"),
            packages = listOf("com.microvirt.launcher", "com.microvirt.tools"),
        ),
        Marker("Genymotion", files = listOf("/dev/socket/genyd", "/dev/socket/baseband_genyd")),
        Marker(
            "Android Emulator (AVD)",
            files = listOf("/dev/qemu_pipe", "/dev/goldfish_pipe", "/system/lib/libc_malloc_debug_qemu.so", "/sys/qemu_trace"),
        ),
        Marker(
            "VirtualBox-based emulator",
            files = listOf("/dev/vboxguest", "/dev/vboxuser", "/system/lib/vboxguest.ko", "/system/lib/vboxsf.ko", "/fstab.vbox86", "/init.vbox86.rc"),
        ),
    )

    /** Package names checked above; also declared in <queries> in AndroidManifest.xml. */
    val knownPackages: List<String> get() = markers.flatMap { it.packages }

    fun detect(ctx: Context): EmulatorResult {
        val signals = mutableListOf<String>()
        var product: String? = null
        val pm = ctx.packageManager

        // 1. Emulator-specific files and apps (also names the product).
        for (m in markers) {
            val files = m.files.filter { File(it).exists() }
            val pkgs = m.packages.filter { isInstalled(pm, it) }
            if (files.isNotEmpty() || pkgs.isNotEmpty()) {
                if (product == null) product = m.product
                files.forEach { signals += "${m.product} file: $it" }
                pkgs.forEach { signals += "${m.product} app: $it" }
            }
        }

        // 2. System properties set by emulators.
        if (prop("ro.kernel.qemu") == "1" || prop("ro.boot.qemu") == "1") {
            signals += "QEMU property set (ro.kernel.qemu / ro.boot.qemu)"
            if (product == null) product = "Android Emulator (AVD)"
        }
        val hw = (prop("ro.hardware") + " " + Build.HARDWARE).lowercase()
        listOf("goldfish", "ranchu", "vbox86", "ttvm", "nox", "android_x86").firstOrNull { it in hw }
            ?.let { signals += "Emulator hardware name: ${hw.trim()}" }

        // 3. PC processor underneath. Phones use ARM; x86 means a PC (except ChromeOS).
        val isChromeOs = pm.hasSystemFeature("org.chromium.arc") ||
            pm.hasSystemFeature("org.chromium.arc.device_management")
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        if (primaryAbi.startsWith("x86") && !isChromeOs) {
            signals += "x86 processor ($primaryAbi); real phones use ARM"
        }
        val bridge = prop("ro.dalvik.vm.native.bridge")
        if (bridge.isNotEmpty() && bridge != "0") {
            signals += "ARM translation layer present ($bridge)"
        }
        if (cpuInfoHasHypervisorFlag()) {
            signals += "CPU reports it is running under a hypervisor"
        }

        // 4. Classic Build.* fingerprints (stock AVD, Genymotion, generic images).
        if (buildLooksLikeEmulator()) {
            signals += "Build properties match an emulator image"
            if (product == null && Build.MANUFACTURER.contains("Genymotion")) product = "Genymotion"
        }

        return EmulatorResult(signals.isNotEmpty(), product, signals)
    }

    private fun buildLooksLikeEmulator(): Boolean =
        Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.FINGERPRINT.contains("emulator") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            Build.PRODUCT.contains("sdk") ||
            Build.PRODUCT.contains("emulator") ||
            (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic"))

    private fun cpuInfoHasHypervisorFlag(): Boolean = try {
        File("/proc/cpuinfo").useLines { lines ->
            lines.any { it.startsWith("flags") && " hypervisor" in it }
        }
    } catch (e: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun isInstalled(pm: PackageManager, pkg: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            pm.getPackageInfo(pkg, 0)
        }
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Reads a system property through the getprop tool (works without hidden APIs). */
    private fun prop(name: String): String = try {
        val p = ProcessBuilder("getprop", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText().trim() }
        p.waitFor()
        out
    } catch (e: Exception) {
        ""
    }
}
