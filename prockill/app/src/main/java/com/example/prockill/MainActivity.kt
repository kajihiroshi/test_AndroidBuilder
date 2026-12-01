package com.example.prockill

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Screen state kept outside the Activity, so it survives rotation. */
object UiState {
    var root by mutableStateOf<Boolean?>(null)  // null = not checked yet
    var processes by mutableStateOf<List<ProcInfo>>(emptyList())
    var loading by mutableStateOf(false)
    var busy by mutableStateOf(false)  // a kill is running
    var loadError by mutableStateOf<String?>(null)
    var selection by mutableStateOf<Set<Int>>(emptySet())  // PIDs chosen with long-press
    var details by mutableStateOf<ProcInfo?>(null)  // the process whose actions dialog is open
    var confirmMany by mutableStateOf(false)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { KillerTheme { App() } }
    }
}

@Composable
fun KillerTheme(content: @Composable () -> Unit) {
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
    val snackbar = remember { SnackbarHostState() }
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }

    fun refresh(recheckRoot: Boolean = false) {
        if (UiState.loading) return
        scope.launch {
            UiState.loading = true
            UiState.loadError = null
            try {
                if (recheckRoot || UiState.root != true) UiState.root = Root.available()
                if (UiState.root == true) {
                    val list = Processes.load(context)
                    UiState.processes = list
                    val alive = list.map { it.pid }.toSet()
                    UiState.selection = UiState.selection.filterTo(HashSet()) { it in alive }
                }
            } catch (e: Exception) {
                UiState.loadError = e.message ?: e.toString()
            } finally {
                UiState.loading = false
            }
        }
    }

    /** Runs a kill action, shows its result, and refreshes the list. */
    fun act(action: suspend () -> String) {
        UiState.details = null
        UiState.confirmMany = false
        scope.launch {
            UiState.busy = true
            val message = try {
                action()
            } catch (e: Exception) {
                "Failed: ${e.message ?: e}"
            } finally {
                UiState.busy = false
            }
            UiState.selection = emptySet()
            delay(400)  // give Android a moment to clean up before listing again
            refresh()
            snackbar.showSnackbar(message)
        }
    }

    LaunchedEffect(Unit) { if (UiState.processes.isEmpty()) refresh() }

    val list = UiState.processes
    val own = context.packageName
    val current = remember(list) { Processes.currentApp(list, own) }
    val shown = remember(list, query, showSystem) {
        val q = query.trim()
        list.filter { p ->
            (showSystem || p.isApp) &&
                (q.isEmpty() || p.label.contains(q, true) || p.name.contains(q, true) || p.pid.toString() == q)
        }
    }
    val selecting = UiState.selection.isNotEmpty()
    BackHandler(enabled = selecting) { UiState.selection = emptySet() }

    fun onTap(p: ProcInfo) {
        if (selecting) toggle(p, own) else UiState.details = p
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text("${UiState.selection.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = { UiState.selection = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        TextButton(onClick = { UiState.confirmMany = true }, enabled = !UiState.busy) { Text("Kill") }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("Process Killer") },
                    actions = {
                        IconButton(onClick = { refresh() }, enabled = !UiState.loading) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                        }
                    },
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (UiState.loading || UiState.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (UiState.root == false) {
                NoRootCard { refresh(recheckRoot = true) }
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
                FilterChip(
                    selected = showSystem,
                    onClick = { showSystem = !showSystem },
                    label = { Text("Show system processes") },
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    if (selecting) "Tap to select more" else "${shown.size} shown · long-press to select",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            LazyColumn(Modifier.fillMaxSize()) {
                if (current != null && query.isBlank() && !selecting) {
                    item(key = "current") { CurrentAppCard(current) { UiState.details = current } }
                }
                items(shown, key = { it.pid }) { p ->
                    ProcessRow(
                        p,
                        isSelf = p.packageName == own,
                        selecting = selecting,
                        selected = p.pid in UiState.selection,
                        onClick = { onTap(p) },
                        onLongClick = { toggle(p, own) },
                    )
                }
                item(key = "bottom") { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
    }

    UiState.details?.let { p ->
        ActionsDialog(
            p,
            own,
            onDismiss = { UiState.details = null },
            onForceStop = { pkg -> act { Killer.forceStop(listOf(pkg), mapOf(pkg to p.label)) } },
            onSignal = { sig -> act { Killer.signal(context, listOf(p), sig) } },
        )
    }

    if (UiState.confirmMany) {
        val chosen = list.filter { it.pid in UiState.selection }
        KillManyDialog(
            chosen,
            onDismiss = { UiState.confirmMany = false },
            onKill = { forceStopApps ->
                act {
                    if (forceStopApps) {
                        val apps = chosen.filter { it.isApp }
                        val pkgs = apps.mapNotNull { it.packageName }.toSet()
                        val labels = apps.associate { it.packageName!! to it.label }
                        val others = chosen.filter { !it.isApp }
                        listOfNotNull(
                            if (pkgs.isNotEmpty()) Killer.forceStop(pkgs, labels) else null,
                            if (others.isNotEmpty()) Killer.signal(context, others, Killer.SIGKILL) else null,
                        ).joinToString(" ")
                    } else {
                        Killer.signal(context, chosen, Killer.SIGKILL)
                    }
                }
            },
        )
    }
}

private fun toggle(p: ProcInfo, own: String) {
    if (!Killer.canKill(p, own)) return
    val s = UiState.selection
    UiState.selection = if (p.pid in s) s - p.pid else s + p.pid
}

// ------------------------------------------------------------------ list items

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
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProcessRow(
    p: ProcInfo,
    isSelf: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Checkbox(checked = selected, onCheckedChange = null)
            Spacer(Modifier.width(8.dp))
        }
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
                color = if (Killer.isSystem(p)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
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

// ------------------------------------------------------------------ dialogs

/** Details of one process and the ways to stop it. System processes need a second tap. */
@Composable
fun ActionsDialog(
    p: ProcInfo,
    ownPackage: String,
    onDismiss: () -> Unit,
    onForceStop: (String) -> Unit,
    onSignal: (Int) -> Unit,
) {
    val system = Killer.isSystem(p)
    val allowed = Killer.canKill(p, ownPackage)
    var armed by remember(p.pid) { mutableStateOf<String?>(null) }  // the action waiting for a second tap

    fun confirmThen(key: String, action: () -> Unit) {
        if (!system || armed == key) action() else armed = key
    }

    @Composable
    fun ActionButton(key: String, title: String, danger: Boolean, action: () -> Unit) {
        val waiting = armed == key
        Button(
            onClick = { confirmThen(key, action) },
            enabled = allowed,
            colors = if (danger || waiting) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                )
            } else ButtonDefaults.buttonColors(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (waiting) "Tap again to confirm" else title) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AppIcon(p, 40.dp) },
        title = { Text(p.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(p.name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                InfoLine("PID", p.pid.toString())
                InfoLine("UID", p.uid.toString())
                InfoLine("Memory (RSS)", formatBytes(p.rssKb * 1024))
                InfoLine("State", "${stateLabel(p.oomAdj)} (${p.oomAdj})")
                p.apks.firstOrNull()?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                when {
                    p.pid <= 1 -> Warning("This is init, the first process. It cannot be killed.")
                    p.packageName == ownPackage -> Warning("This is Process Killer itself.")
                    p.name == "system_server" -> Warning("Killing system_server restarts Android (all apps close).")
                    system -> Warning("System process: Android may crash, freeze or restart it.")
                }
                if (p.isApp && allowed) {
                    Spacer(Modifier.size(4.dp))
                    ActionButton("force", "Force stop app", danger = false) { onForceStop(p.packageName!!) }
                    Text(
                        "Ends every process of the app and keeps its services from restarting (like Settings > Apps > Force stop).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (allowed) {
                    ActionButton("kill", "Kill process (SIGKILL)", danger = true) { onSignal(Killer.SIGKILL) }
                    Text("Ends this process at once. Android may start it again.", style = MaterialTheme.typography.bodySmall)
                    ActionButton("term", "End process (SIGTERM)", danger = false) { onSignal(Killer.SIGTERM) }
                    Text("Asks the process to exit; it can ignore this.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
fun KillManyDialog(chosen: List<ProcInfo>, onDismiss: () -> Unit, onKill: (forceStopApps: Boolean) -> Unit) {
    var forceStopApps by rememberSaveable { mutableStateOf(true) }
    val systemCount = chosen.count { Killer.isSystem(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kill ${chosen.size} process(es)?") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                chosen.forEach {
                    Text(
                        "${it.label} (PID ${it.pid})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (Killer.isSystem(it)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (systemCount > 0) Warning("$systemCount system process(es): Android may crash, freeze or restart them.")
                if (chosen.any { it.isApp }) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = forceStopApps, role = Role.Checkbox, onValueChange = { forceStopApps = it },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = forceStopApps, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Force stop apps instead (they won't restart by themselves)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onKill(forceStopApps) },
                enabled = chosen.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text("Kill") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun Warning(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun InfoLine(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun NoRootCard(onRetry: () -> Unit) {
    MessageCard(
        "Root access is needed",
        "Listing and killing other apps' processes needs root.\n\n" +
            "LDPlayer: Settings > Other settings > Root permission: Enable, then restart LDPlayer.\n\n" +
            "BlueStacks 5: close BlueStacks, then in bluestacks.conf (C:\\ProgramData\\BlueStacks_nxt) set " +
            "bst.feature.rooting=\"1\" and bst.instance.<your instance>.enable_root_access=\"1\", " +
            "or use a rooting tool such as Magisk.\n\n" +
            "When a root prompt appears, allow Process Killer.",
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
