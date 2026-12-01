package com.example.memdump

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Screen state kept outside the Activity, so it survives rotation. */
object UiState {
    var root by mutableStateOf<Boolean?>(null)  // null = not checked yet
    var processes by mutableStateOf<List<ProcInfo>>(emptyList())
    var loading by mutableStateOf(false)
    var loadError by mutableStateOf<String?>(null)
    var selected by mutableStateOf<ProcInfo?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MemDumpTheme { App() } }
    }
}

@Composable
fun MemDumpTheme(content: @Composable () -> Unit) {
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
                if (UiState.root == true) UiState.processes = Processes.load(context)
            } catch (e: Exception) {
                UiState.loadError = e.message ?: e.toString()
            } finally {
                UiState.loading = false
            }
        }
    }

    LaunchedEffect(Unit) { if (UiState.processes.isEmpty()) refresh() }

    val selected = UiState.selected
    if (selected == null) {
        ProcessListScreen(onRefresh = { refresh() }, onRetryRoot = { refresh(recheckRoot = true) })
    } else {
        BackHandler { UiState.selected = null }
        DetailScreen(selected, onBack = { UiState.selected = null })
    }
}

// ------------------------------------------------------------------ process list

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcessListScreen(onRefresh: () -> Unit, onRetryRoot: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    val list = UiState.processes
    val current = remember(list) { Processes.currentApp(list, context.packageName) }
    val shown = remember(list, query, showSystem) {
        val q = query.trim()
        list.filter { p ->
            (showSystem || p.isApp) &&
                (q.isEmpty() || p.label.contains(q, true) || p.name.contains(q, true) || p.pid.toString() == q)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MemDump") },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !UiState.loading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (UiState.loading) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (UiState.root == false) {
                NoRootCard(onRetryRoot)
                return@Column
            }
            UiState.loadError?.let { MessageCard("Cannot list processes", it, error = true) }

            Dumper.target?.takeIf { Dumper.running }?.let { t ->
                Card(
                    onClick = { UiState.selected = t },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        "Dumping ${t.label}: ${formatBytes(Dumper.done)} of ${formatBytes(Dumper.total)}. Tap to view.",
                        Modifier.padding(12.dp),
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search name, package or PID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = showSystem,
                    onClick = { showSystem = !showSystem },
                    label = { Text("Show system processes") },
                )
                Spacer(Modifier.width(12.dp))
                Text("${shown.size} shown", style = MaterialTheme.typography.bodySmall)
            }

            LazyColumn(Modifier.fillMaxSize()) {
                if (current != null && query.isBlank()) {
                    item(key = "current") { CurrentAppCard(current) { UiState.selected = current } }
                }
                items(shown, key = { it.pid }) { p ->
                    ProcessRow(p, isSelf = p.packageName == context.packageName) { UiState.selected = p }
                }
                item(key = "bottom") { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
    }
}

@Composable
fun CurrentAppCard(p: ProcInfo, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                if (p.oomAdj < 200) "Running app" else "Last app you used",
                style = MaterialTheme.typography.labelMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(p, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.name} · PID ${p.pid} · ${formatBytes(p.rssKb * 1024)}", style = MaterialTheme.typography.bodySmall)
                }
            }
            p.apks.firstOrNull()?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ProcessRow(p: ProcInfo, isSelf: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(p, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.name != p.label) {
                Text(p.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                "PID ${p.pid} · ${formatBytes(p.rssKb * 1024)} · ${stateLabel(p.oomAdj)}" + if (isSelf) " · this app" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun AppIcon(p: ProcInfo, size: Dp) {
    val icon = p.icon
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(size))
    } else {
        Box(
            Modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(p.label.firstOrNull()?.uppercase() ?: "?", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun NoRootCard(onRetry: () -> Unit) {
    MessageCard(
        "Root access is needed",
        "Reading other apps' memory needs root.\n\n" +
            "LDPlayer: Settings > Other settings > Root permission: Enable, then restart LDPlayer.\n\n" +
            "BlueStacks 5: close BlueStacks, then in bluestacks.conf (C:\\ProgramData\\BlueStacks_nxt) set " +
            "bst.feature.rooting=\"1\" and bst.instance.<your instance>.enable_root_access=\"1\", " +
            "or use a rooting tool such as Magisk.\n\n" +
            "When a root prompt appears, allow MemDump.",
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

// ------------------------------------------------------------------ process details and dump

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(p: ProcInfo, onBack: () -> Unit) {
    val context = LocalContext.current
    var regions by remember(p.pid) { mutableStateOf<List<Region>?>(null) }
    var mapsError by remember(p.pid) { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf(DumpMode.APP) }
    var pause by rememberSaveable { mutableStateOf(false) }
    var copyApk by rememberSaveable { mutableStateOf(true) }
    val busy = Dumper.running
    val isTarget = Dumper.target?.pid == p.pid
    val canPause = p.isApp && p.oomAdj >= 0  // never freeze system processes

    LaunchedEffect(p.pid) {
        try {
            regions = Root.helperLines(context, "maps", p.pid.toString())
                .mapNotNull { if (it.startsWith("M\t")) Regions.parse(it.substring(2)) else null }
        } catch (e: Exception) {
            mapsError = e.message ?: e.toString()
        }
    }

    // Keep the screen on while dumping, so the emulator doesn't sleep mid-dump.
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(p.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(p, 48.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(p.label, style = MaterialTheme.typography.titleLarge)
                    Text(p.name, style = MaterialTheme.typography.bodySmall)
                }
            }
            InfoLine("PID", p.pid.toString())
            InfoLine("UID", p.uid.toString())
            InfoLine("Memory in use (RSS)", formatBytes(p.rssKb * 1024))
            InfoLine("State", stateLabel(p.oomAdj) + " (oom_score_adj ${p.oomAdj})")
            if (p.apks.isNotEmpty()) {
                Text("APK files", style = MaterialTheme.typography.labelLarge)
                p.apks.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }

            HorizontalDivider()
            Text("What to dump", style = MaterialTheme.typography.titleMedium)
            mapsError?.let { Text("Cannot read the memory map: $it", color = MaterialTheme.colorScheme.error) }
            if (regions == null && mapsError == null) Text("Reading the memory map...", style = MaterialTheme.typography.bodySmall)
            DumpMode.entries.forEach { m ->
                val r = regions?.filter { Regions.include(it, m) }
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = mode == m, enabled = !busy, role = Role.RadioButton, onClick = { mode = m }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = mode == m, onClick = null, enabled = !busy)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(m.title + if (r != null) ": ${r.size} regions, ${formatBytes(r.sumOf { it.size })}" else "")
                        Text(m.description, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            CheckRow(
                "Pause the app while dumping",
                if (canPause) "Gives a consistent snapshot. The app freezes until the dump ends."
                else "Only available for apps (pausing a system process can freeze Android).",
                checked = pause && canPause,
                enabled = !busy && canPause,
            ) { pause = it }
            if (p.apks.isNotEmpty()) {
                CheckRow("Also copy the APK files", "Saved in the apk folder of the dump.", copyApk, !busy) { copyApk = it }
            }

            if (isTarget && (busy || Dumper.result != null || Dumper.error != null)) DumpStatus()

            Button(
                onClick = { Dumper.start(context, p, mode, pause && canPause, copyApk) },
                enabled = !busy && regions != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Dump memory to files") }
            if (busy && !isTarget) {
                Text("Another dump is running (${Dumper.target?.label}).", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

@Composable
fun DumpStatus() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (Dumper.running) {
                val total = Dumper.total
                Text("Dumping... ${formatBytes(Dumper.done)} of ${formatBytes(total)}")
                LinearProgressIndicator(
                    progress = { if (total > 0) (Dumper.done.toFloat() / total).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (Dumper.regionCount > 0) {
                    Text(
                        "Region ${Dumper.regionIndex + 1} of ${Dumper.regionCount}: ${Dumper.regionName}",
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(onClick = Dumper::cancel) { Text("Cancel") }
            } else {
                Dumper.result?.let { Text("Done: $it", color = MaterialTheme.colorScheme.primary) }
                Dumper.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            Text("Folder", style = MaterialTheme.typography.labelLarge)
            Text(Dumper.outDir, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            if (!Dumper.running) {
                Text(
                    "Copy it to the PC with:\nadb pull ${Dumper.outDir}",
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
fun InfoLine(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun CheckRow(title: String, description: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
}
