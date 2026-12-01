package com.example.threadview

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A running process. App processes also carry the app's name, icon and APK files. */
data class ProcInfo(
    val pid: Int,
    val uid: Int,
    val oomAdj: Int,
    val rssKb: Long,
    val name: String,
    val packageName: String?,
    val label: String,
    val icon: ImageBitmap?,
    val apks: List<String>,
) {
    val isApp: Boolean get() = packageName != null
}

/** What Android's oom_score_adj says about a process (lower = more important). */
fun stateLabel(adj: Int): String = when {
    adj < 0 -> "System"
    adj == 0 -> "Foreground"
    adj < 200 -> "Visible"
    adj < 300 -> "Perceptible"
    adj < 600 -> "Service"
    adj < 700 -> "Home"
    adj < 800 -> "Previous app"
    adj < 900 -> "Service"
    else -> "Cached (background)"
}

object Processes {
    private class AppEntry(val label: String, val icon: ImageBitmap?, val apks: List<String>)

    private val apps = HashMap<String, AppEntry?>()

    suspend fun load(context: Context): List<ProcInfo> {
        val lines = Root.helperLines(context, "list")
        return withContext(Dispatchers.Default) {
            val pm = context.packageManager
            lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 6 || f[0] != "P") return@mapNotNull null
                val name = f[5]
                val pkg = name.substringBefore(':')  // "com.game:remote" runs code of "com.game"
                val app = synchronized(apps) { apps.getOrPut(pkg) { appEntry(pm, pkg) } }
                ProcInfo(
                    pid = f[1].toInt(), uid = f[2].toInt(), oomAdj = f[3].toInt(), rssKb = f[4].toLong(),
                    name = name,
                    packageName = if (app != null) pkg else null,
                    label = app?.label ?: name.substringAfterLast('/'),
                    icon = app?.icon,
                    apks = app?.apks.orEmpty(),
                )
            }.sortedWith(
                compareByDescending<ProcInfo> { it.isApp }.thenBy { it.oomAdj }.thenByDescending { it.rssKb },
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun appEntry(pm: PackageManager, pkg: String): AppEntry? = try {
        val ai: ApplicationInfo = pm.getApplicationInfo(pkg, 0)
        AppEntry(
            label = pm.getApplicationLabel(ai).toString(),
            icon = runCatching { pm.getApplicationIcon(ai).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
            apks = listOfNotNull(ai.sourceDir) + ai.splitSourceDirs.orEmpty(),
        )
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * The app the user is running: a visible app other than MemDump, otherwise the
     * "previous app" (the one used just before switching to MemDump).
     */
    fun currentApp(list: List<ProcInfo>, ownPackage: String): ProcInfo? {
        val apps = list.filter { it.isApp && it.packageName != ownPackage && it.uid >= 10000 }
        return apps.filter { it.oomAdj in 0..199 }.minByOrNull { it.oomAdj }
            ?: apps.filter { it.oomAdj in 700..799 }.maxByOrNull { it.rssKb }
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
