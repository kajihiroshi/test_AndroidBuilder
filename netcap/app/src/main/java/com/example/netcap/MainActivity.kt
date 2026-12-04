package com.example.netcap

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Screen state kept outside the Activity, so it survives rotation. */
object UiState {
    var root by mutableStateOf<Boolean?>(null)  // null = not checked yet
    var processes by mutableStateOf<List<ProcInfo>>(emptyList())
    var ifaces by mutableStateOf<List<IfaceInfo>>(emptyList())
    var loading by mutableStateOf(false)
    var loadError by mutableStateOf<String?>(null)

    var scopeAll by mutableStateOf(true)            // true = all processes
    var selectedPid by mutableStateOf<Int?>(null)   // the process to capture, when scopeAll is false
    var ifaceName by mutableStateOf<String?>(null)  // null = all interfaces
    var fullPackets by mutableStateOf(true)         // false = headers only (96 bytes)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NetCapTheme { App() } }
    }
}

@Composable
fun NetCapTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun refresh(recheckRoot: Boolean = false) {
        if (UiState.loading) return
        scope.launch {
            UiState.loading = true
            UiState.loadError = null
            try {
                if (recheckRoot || UiState.root != true) UiState.root = Root.available()
                if (UiState.root == true) {
                    UiState.ifaces = loadIfaces(context)
                    UiState.processes = Processes.load(context)
                }
            } catch (e: Exception) {
                UiState.loadError = e.message ?: e.toString()
            } finally {
                UiState.loading = false
            }
        }
    }

    LaunchedEffect(Unit) { if (UiState.processes.isEmpty()) refresh() }

    // Keep the screen on while capturing so the emulator doesn't sleep.
    val view = LocalView.current
    LaunchedEffect(Capture.running) { view.keepScreenOn = Capture.running }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("NetCap") },
                actions = {
                    IconButton(onClick = { refresh() }, enabled = !UiState.loading && !Capture.running) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (UiState.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (UiState.root == false) {
                NoRootCard(onRetry = { refresh(recheckRoot = true) })
                return@Column
            }
            UiState.loadError?.let { MessageCard("Something went wrong", it, error = true) }

            CaptureControl(context)
            if (!Capture.running) Settings()

            HorizontalDivider(Modifier.padding(top = 8.dp))
            Text(
                "Capture from",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            val selectableNow = !Capture.running
            LazyColumn(Modifier.fillMaxSize()) {
                item(key = "all") {
                    ScopeRow(
                        selected = UiState.scopeAll,
                        enabled = selectableNow,
                        title = "All processes",
                        subtitle = "Every packet on the interface.",
                        icon = null,
                        onClick = { UiState.scopeAll = true },
                    )
                }
                items(UiState.processes, key = { it.pid }) { p ->
                    ScopeRow(
                        selected = !UiState.scopeAll && UiState.selectedPid == p.pid,
                        enabled = selectableNow,
                        title = p.label,
                        subtitle = "PID ${p.pid} · ${stateLabel(p.oomAdj)}" +
                            if (p.conns > 0) " · ${p.conns} connection(s)" else " · no sockets",
                        icon = p.icon,
                        onClick = { UiState.scopeAll = false; UiState.selectedPid = p.pid },
                    )
                }
                item(key = "bottom") { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
    }
}

@Composable
fun CaptureControl(context: android.content.Context) {
    val running = Capture.running
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val targetLabel = when {
                running -> Capture.target?.label ?: "All processes"
                UiState.scopeAll -> "All processes"
                else -> UiState.processes.firstOrNull { it.pid == UiState.selectedPid }?.label ?: "(choose a process below)"
            }
            Text("Target: $targetLabel", style = MaterialTheme.typography.titleMedium)

            if (running) {
                val secs = ((System.currentTimeMillis() - Capture.startedAt) / 1000).coerceAtLeast(1)
                Text("Capturing on ${Capture.bindInfo.ifEmpty { Capture.ifaceName }}")
                Text(
                    "${Capture.packets} packets · ${formatBytes(Capture.bytes)}" +
                        (if (Capture.target != null) " · ${formatCount(Capture.seen)} frames seen" else "") +
                        " · ${formatBytes(Capture.bytes / secs)}/s",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = Capture::stop) { Text("Stop capture") }
            } else {
                Capture.result?.let { Text("Saved: $it", color = MaterialTheme.colorScheme.primary) }
                Capture.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val canStart = UiState.scopeAll || UiState.selectedPid != null
                Button(
                    onClick = {
                        val proc = if (UiState.scopeAll) null
                        else UiState.processes.firstOrNull { it.pid == UiState.selectedPid }
                        val iface = UiState.ifaces.firstOrNull { it.name == UiState.ifaceName }
                        Capture.start(context, proc, iface, if (UiState.fullPackets) 65535 else 96)
                    },
                    enabled = canStart,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Start capture") }
            }

            if (Capture.outPath.isNotEmpty()) {
                Text("File", style = MaterialTheme.typography.labelLarge)
                Text(Capture.outPath, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                if (!running) {
                    Text(
                        "Copy it to the PC and open it in Wireshark:\nadb pull ${Capture.outPath}",
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@Composable
fun Settings() {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Interface", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = UiState.ifaceName == null,
                onClick = { UiState.ifaceName = null },
                label = { Text("All") },
            )
            UiState.ifaces.forEach { i ->
                FilterChip(
                    selected = UiState.ifaceName == i.name,
                    onClick = { UiState.ifaceName = i.name },
                    label = { Text(i.label) },
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Text("Packet size", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = UiState.fullPackets,
                onClick = { UiState.fullPackets = true },
                label = { Text("Full packets") },
            )
            FilterChip(
                selected = !UiState.fullPackets,
                onClick = { UiState.fullPackets = false },
                label = { Text("Headers only (96 B)") },
            )
        }
    }
}

@Composable
fun ScopeRow(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    subtitle: String,
    icon: ImageBitmap?,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        if (icon != null) {
            Image(icon, contentDescription = null, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(12.dp))
        } else {
            Box(
                Modifier.size(36.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(title.firstOrNull()?.uppercase() ?: "?", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun NoRootCard(onRetry: () -> Unit) {
    MessageCard(
        "Root access is needed",
        "Capturing packets needs root (a raw packet socket).\n\n" +
            "LDPlayer: Settings > Other settings > Root permission: Enable, then restart LDPlayer.\n\n" +
            "BlueStacks 5: close BlueStacks, then in bluestacks.conf (C:\\ProgramData\\BlueStacks_nxt) set " +
            "bst.feature.rooting=\"1\" and bst.instance.<your instance>.enable_root_access=\"1\", " +
            "or use a rooting tool such as Magisk.\n\n" +
            "When a root prompt appears, allow NetCap.",
        error = true,
    ) {
        Button(onClick = onRetry, enabled = !UiState.loading) { Text("Try again") }
    }
}

@Composable
fun MessageCard(title: String, text: String, error: Boolean = false, actions: @Composable () -> Unit = {}) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            actions()
        }
    }
}
