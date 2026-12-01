package com.example.threadview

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Screen state kept outside the Activity, so it survives rotation. */
object UiState {
    var root by mutableStateOf<Boolean?>(null)
    var processes by mutableStateOf<List<ProcInfo>>(emptyList())
    var loading by mutableStateOf(false)
    var loadError by mutableStateOf<String?>(null)
    var selected by mutableStateOf<ProcInfo?>(null)  // the process whose threads are shown
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ThreadTheme { App() } }
    }
}

@Composable
fun ThreadTheme(content: @Composable () -> Unit) {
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
        ThreadScreen(selected, onBack = { UiState.selected = null })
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
            androidx.compose.material3.TopAppBar(
                title = { Text("Thread Viewer") },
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

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search name, package or PID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text("Show system processes") })
                Spacer(Modifier.width(12.dp))
                Text("${shown.size} shown · tap to see threads", style = MaterialTheme.typography.bodySmall)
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
            Text(if (p.oomAdj < 200) "Running app" else "Last app you used", style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(p, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.name} · PID ${p.pid}", style = MaterialTheme.typography.bodySmall)
                }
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
            if (p.name != p.label) Text(p.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "PID ${p.pid} · ${stateLabel(p.oomAdj)}" + if (isSelf) " · this app" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        Box(Modifier.size(size).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
            Text(p.label.firstOrNull()?.uppercase() ?: "?", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ------------------------------------------------------------------ thread list

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(p: ProcInfo, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var threads by remember(p.pid) { mutableStateOf<List<ThreadInfo>?>(null) }
    var error by remember(p.pid) { mutableStateOf<String?>(null) }
    var busy by remember(p.pid) { mutableStateOf(false) }
    var ended by remember(p.pid) { mutableStateOf(false) }
    val canControl = ProcControl.canControl(p, context.packageName)
    val system = ProcControl.isSystem(p)

    fun reload() {
        scope.launch {
            try {
                threads = Threads.load(context, p.pid)
                error = null
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
        }
    }
    LaunchedEffect(p.pid) { reload() }

    fun control(sig: Int) {
        scope.launch {
            busy = true
            val msg = try {
                ProcControl.signal(context, p, sig)
            } catch (e: Exception) {
                "Failed: ${e.message ?: e}"
            } finally {
                busy = false
            }
            if (sig == ProcControl.SIGKILL && msg.startsWith("Killed")) ended = true else reload()
            snackbar.showSnackbar(msg)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = {
                    Column {
                        Text(p.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("PID ${p.pid} · ${threads?.size ?: "…"} threads", style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { reload() }, enabled = !ended) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (canControl && !ended) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = { control(ProcControl.SIGSTOP) }, enabled = !busy) { Text("Pause") }
                    OutlinedButton(onClick = { control(ProcControl.SIGCONT) }, enabled = !busy) { Text("Resume") }
                    Button(
                        onClick = { control(ProcControl.SIGKILL) },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Text("Kill process") }
                }
                Text(
                    "Pause/Resume and Kill act on the whole process. A single thread can't be stopped on its own — " +
                        "ending one thread would leave its locks held and freeze the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                if (system) Text(
                    "This is a system process; pausing or killing it may crash or restart Android.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            error?.let {
                MessageCard(if (ended) "Process ended" else "Cannot read threads", it, error = true)
            }
            if (ended) {
                MessageCard("Killed", "${p.label} was killed. Go back to the list.", error = false) {
                    Button(onClick = onBack) { Text("Back to processes") }
                }
                return@Column
            }

            LazyColumn(Modifier.fillMaxSize()) {
                items(threads.orEmpty(), key = { it.tid }) { t -> ThreadRow(t) }
                item(key = "bottom") { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadRow(t: ThreadInfo) {
    val running = t.state.startsWith("R")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(t.name.ifEmpty { "(no name)" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "TID ${t.tid} · CPU ${formatCpu(t.cpuSeconds)} · prio ${t.priority} · CPU${t.processor}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AssistChip(
            onClick = {},
            enabled = false,
            label = { Text(threadState(t.state)) },
            colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
                disabledLabelColor = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
    }
}

// ------------------------------------------------------------------ shared

@Composable
fun NoRootCard(onRetry: () -> Unit) {
    MessageCard(
        "Root access is needed",
        "Listing another app's threads needs root.\n\n" +
            "LDPlayer: Settings > Other settings > Root permission: Enable, then restart LDPlayer.\n\n" +
            "BlueStacks 5: close BlueStacks, then in bluestacks.conf (C:\\ProgramData\\BlueStacks_nxt) set " +
            "bst.feature.rooting=\"1\" and bst.instance.<your instance>.enable_root_access=\"1\", " +
            "or use a rooting tool such as Magisk.\n\n" +
            "When a root prompt appears, allow Thread Viewer.",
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
            Text(text, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Default)
            actions()
        }
    }
}
