package com.example.deviceinfo

import android.app.Activity
import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.text.format.Formatter
import android.util.DisplayMetrics
import java.io.File
import kotlin.math.sqrt

data class InfoSection(val title: String, val items: List<Pair<String, String>>)

/** Gathers information about the device this APK is running on. No permissions required. */
object DeviceInfoCollector {

    fun collect(activity: Activity): List<InfoSection> = listOf(
        deviceSection(activity),
        osSection(),
        cpuSection(),
        memorySection(activity),
        displaySection(activity),
        batterySection(activity),
        environmentSection(activity),
    )

    fun asText(sections: List<InfoSection>): String = sections.joinToString("\n\n") { s ->
        "== ${s.title} ==\n" + s.items.joinToString("\n") { (k, v) -> "$k: $v" }
    }

    // ---------------------------------------------------------------- Device

    private fun deviceSection(ctx: Context): InfoSection {
        val items = mutableListOf(
            "Manufacturer" to Build.MANUFACTURER,
            "Brand" to Build.BRAND,
            "Model" to Build.MODEL,
            "Device" to Build.DEVICE,
            "Product" to Build.PRODUCT,
            "Board" to Build.BOARD,
            "Hardware" to Build.HARDWARE,
            "Device type" to deviceType(ctx),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)
                ?.let { items.add(1, "Device name" to it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            items += "SoC manufacturer" to Build.SOC_MANUFACTURER
            items += "SoC model" to Build.SOC_MODEL
        }
        return InfoSection("Device", items)
    }

    private fun deviceType(ctx: Context): String {
        val pm = ctx.packageManager
        val uiMode = (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType
        return when {
            uiMode == Configuration.UI_MODE_TYPE_TELEVISION -> "TV"
            uiMode == Configuration.UI_MODE_TYPE_WATCH -> "Watch"
            uiMode == Configuration.UI_MODE_TYPE_CAR -> "Car"
            pm.hasSystemFeature("android.hardware.type.automotive") -> "Car"
            ctx.resources.configuration.smallestScreenWidthDp >= 600 -> "Tablet"
            else -> "Phone"
        }
    }

    // -------------------------------------------------------------------- OS

    private fun osSection(): InfoSection {
        val items = mutableListOf(
            "Android version" to Build.VERSION.RELEASE,
            "API level" to Build.VERSION.SDK_INT.toString(),
            "Build ID" to Build.ID,
            "Display build" to Build.DISPLAY,
            "Build type" to Build.TYPE,
            "Build tags" to Build.TAGS,
            "Fingerprint" to Build.FINGERPRINT,
            "Bootloader" to Build.BOOTLOADER,
            "Kernel" to (System.getProperty("os.version") ?: "unknown"),
            "Java VM" to "${System.getProperty("java.vm.name")} ${System.getProperty("java.vm.version")}",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            items.add(2, "Security patch" to Build.VERSION.SECURITY_PATCH)
        }
        return InfoSection("Operating system", items)
    }

    // ------------------------------------------------------------------- CPU

    private fun cpuSection(): InfoSection = InfoSection(
        "CPU",
        listOf(
            "Cores" to Runtime.getRuntime().availableProcessors().toString(),
            "Supported ABIs" to Build.SUPPORTED_ABIS.joinToString(", "),
            "64-bit" to if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) "Yes" else "No",
            "Max frequency" to maxCpuFreq(),
        )
    )

    private fun maxCpuFreq(): String = try {
        val khz = File("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
        "%.2f GHz".format(khz / 1_000_000.0)
    } catch (e: Exception) {
        "unavailable"
    }

    // ---------------------------------------------------------------- Memory

    private fun memorySection(ctx: Context): InfoSection {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val stat = StatFs(Environment.getDataDirectory().path)
        fun size(b: Long) = Formatter.formatFileSize(ctx, b)
        return InfoSection(
            "Memory & storage",
            listOf(
                "Total RAM" to size(mem.totalMem),
                "Available RAM" to size(mem.availMem),
                "Low memory" to if (mem.lowMemory) "Yes" else "No",
                "Internal storage" to size(stat.totalBytes),
                "Free storage" to size(stat.availableBytes),
            )
        )
    }

    // --------------------------------------------------------------- Display

    @Suppress("DEPRECATION")
    private fun displaySection(activity: Activity): InfoSection {
        val dm = activity.resources.displayMetrics
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = activity.windowManager.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val real = DisplayMetrics()
            activity.windowManager.defaultDisplay.getRealMetrics(real)
            real.widthPixels to real.heightPixels
        }
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display
        else activity.windowManager.defaultDisplay
        val inches = sqrt((w / dm.xdpi).let { it * it } + (h / dm.ydpi).let { it * it })

        return InfoSection(
            "Display",
            listOf(
                "Resolution" to "$w x $h px",
                "Density" to "${dm.densityDpi} dpi (${densityBucket(dm.densityDpi)})",
                "Scale factor" to "%.2fx".format(dm.density),
                "Approx. size" to "%.1f\"".format(inches),
                "Refresh rate" to (display?.let { "%.0f Hz".format(it.refreshRate) } ?: "unknown"),
            )
        )
    }

    private fun densityBucket(dpi: Int) = when {
        dpi <= DisplayMetrics.DENSITY_LOW -> "ldpi"
        dpi <= DisplayMetrics.DENSITY_MEDIUM -> "mdpi"
        dpi <= DisplayMetrics.DENSITY_HIGH -> "hdpi"
        dpi <= DisplayMetrics.DENSITY_XHIGH -> "xhdpi"
        dpi <= DisplayMetrics.DENSITY_XXHIGH -> "xxhdpi"
        else -> "xxxhdpi"
    }

    // --------------------------------------------------------------- Battery

    private fun batterySection(ctx: Context): InfoSection {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return InfoSection("Battery", listOf("Status" to "unavailable"))

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val pct = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "unknown"

        val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> "Unknown"
        }
        val plugged = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            0 -> "Unplugged"
            else -> "Other"
        }
        val health = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }
        val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)

        return InfoSection(
            "Battery",
            listOf(
                "Level" to pct,
                "Status" to status,
                "Power source" to plugged,
                "Health" to health,
                "Technology" to (intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: "unknown"),
                "Temperature" to if (temp != Int.MIN_VALUE) "%.1f °C".format(temp / 10.0) else "unknown",
                "Voltage" to if (voltage > 0) "$voltage mV" else "unknown",
            )
        )
    }

    // ----------------------------------------------------------- Environment

    private fun environmentSection(ctx: Context): InfoSection {
        val pm = ctx.packageManager
        fun has(feature: String) = if (pm.hasSystemFeature(feature)) "Yes" else "No"
        return InfoSection(
            "Environment & features",
            listOf(
                "Emulator" to if (isEmulator()) "Likely emulator" else "Real device",
                "Rooted" to if (isRooted()) "Likely rooted" else "No signs of root",
                "Camera" to has(PackageManager.FEATURE_CAMERA_ANY),
                "NFC" to has(PackageManager.FEATURE_NFC),
                "Bluetooth" to has(PackageManager.FEATURE_BLUETOOTH),
                "Fingerprint" to has(PackageManager.FEATURE_FINGERPRINT),
                "GPS" to has(PackageManager.FEATURE_LOCATION_GPS),
                "Telephony" to has(PackageManager.FEATURE_TELEPHONY),
            )
        )
    }

    /** Heuristic: checks build properties that stock emulators (AVD, Genymotion, etc.) expose. */
    fun isEmulator(): Boolean =
        Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.FINGERPRINT.contains("emulator") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.PRODUCT.contains("sdk") ||
            Build.PRODUCT.contains("emulator") ||
            (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic"))

    /** Heuristic: test-keys build or an `su` binary on common paths. Not tamper-proof. */
    fun isRooted(): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
            "/system/app/Superuser.apk", "/data/local/bin/su", "/data/local/xbin/su",
        )
        return paths.any { File(it).exists() }
    }
}
