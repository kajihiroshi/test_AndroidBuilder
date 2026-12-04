package com.example.netcap

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A running process. App processes also carry the app's name and icon. [conns] is its open TCP/UDP socket count. */
data class ProcInfo(
    val pid: Int,
    val uid: Int,
    val oomAdj: Int,
    val conns: Int,
    val name: String,
    val packageName: String?,
    val label: String,
    val icon: ImageBitmap?,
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
    private class AppEntry(val label: String, val icon: ImageBitmap?)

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
                    pid = f[1].toInt(), uid = f[2].toInt(), oomAdj = f[3].toInt(), conns = f[4].toInt(),
                    name = name,
                    packageName = if (app != null) pkg else null,
                    label = app?.label ?: name.substringAfterLast('/'),
                    icon = app?.icon,
                )
            }.sortedWith(
                // Processes with network activity first, then apps, then most important.
                compareByDescending<ProcInfo> { it.conns > 0 }
                    .thenByDescending { it.isApp }
                    .thenBy { it.oomAdj }
                    .thenByDescending { it.conns },
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun appEntry(pm: PackageManager, pkg: String): AppEntry? = try {
        val ai: ApplicationInfo = pm.getApplicationInfo(pkg, 0)
        AppEntry(
            label = pm.getApplicationLabel(ai).toString(),
            icon = runCatching { pm.getApplicationIcon(ai).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
        )
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }
}
