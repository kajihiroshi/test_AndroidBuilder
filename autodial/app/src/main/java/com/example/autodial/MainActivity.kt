package com.example.autodial

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ScheduleStore.load(this)
        setContent { AutoDialTheme { App() } }
    }
}

@Composable
fun AutoDialTheme(content: @Composable () -> Unit) {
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

private val dateTimeFmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())

fun formatWhen(ms: Long): String = dateTimeFmt.format(Date(ms))

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    var tab by rememberSaveable { mutableStateOf(0) }
    var showAdd by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("AutoDial") }) },
        floatingActionButton = {
            if (tab == 0) {
                FloatingActionButton(onClick = { showAdd = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add task")
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Schedule") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Recordings") })
            }
            if (tab == 0) ScheduleTab() else RecordingsTab()
        }
    }

    if (showAdd) AddTaskDialog(onDismiss = { showAdd = false })
}

// ------------------------------------------------------------------ schedule tab

@Composable
fun ScheduleTab() {
    val context = LocalContext.current

    val permissions = remember {
        buildList {
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(Manifest.permission.ANSWER_PHONE_CALLS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    var missing by remember { mutableStateOf(missingPermissions(context, permissions)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        missing = missingPermissions(context, permissions)
    }
    var canExact by remember { mutableStateOf(Alarms.canScheduleExact(context)) }
    LaunchedEffect(Unit) { canExact = Alarms.canScheduleExact(context) }

    LazyColumn(Modifier.fillMaxSize()) {
        if (missing.isNotEmpty()) {
            item {
                InfoCard("Permissions needed", "AutoDial needs permission to place calls, send SMS and record audio.", error = true) {
                    Button(onClick = { permLauncher.launch(permissions) }) { Text("Grant permissions") }
                }
            }
        }
        if (!canExact) {
            item {
                InfoCard(
                    "Allow exact alarms",
                    "To fire tasks at the exact minute, allow \"Alarms & reminders\" for AutoDial. Without it, tasks may run a little late.",
                ) {
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)),
                            )
                        }
                    }) { Text("Open setting") }
                }
            }
        }

        if (ScheduleStore.tasks.isEmpty()) {
            item { Text("No tasks yet. Tap + to schedule a call or a message.", Modifier.padding(16.dp)) }
        }
        items(ScheduleStore.tasks, key = { it.id }) { task -> TaskRow(task) }
        item { Spacer(Modifier.navigationBarsPadding().heightIn(min = 72.dp)) }
    }
}

@Composable
fun TaskRow(task: Task) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (task.type == TaskType.CALL) Icons.Default.Call else Icons.Default.Email,
                contentDescription = null,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(formatWhen(task.timeMillis), style = MaterialTheme.typography.titleSmall)
                Text(
                    task.number + if (task.type == TaskType.CALL) " · ${task.audioFile}" else " · \"${task.text.take(40)}\"",
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    statusText(task),
                    style = MaterialTheme.typography.bodySmall,
                    color = when (task.state) {
                        TaskState.FAILED, TaskState.MISSED -> MaterialTheme.colorScheme.error
                        TaskState.DONE -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            IconButton(onClick = { Alarms.cancel(context, task.id); ScheduleStore.remove(context, task.id) }) {
                Icon(Icons.Default.Delete, contentDescription = "Delete")
            }
        }
    }
}

fun statusText(task: Task): String {
    val label = when (task.state) {
        TaskState.PENDING -> "Scheduled"
        TaskState.RUNNING -> "Running…"
        TaskState.DONE -> "Done"
        TaskState.FAILED -> "Failed"
        TaskState.MISSED -> "Missed"
    }
    return if (task.result.isBlank()) label else "$label · ${task.result}"
}

// ------------------------------------------------------------------ add-task dialog

@Composable
fun AddTaskDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var type by rememberSaveable { mutableStateOf(TaskType.CALL) }
    var number by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    var delay by rememberSaveable { mutableStateOf("6") }
    var whenMs by rememberSaveable {
        mutableStateOf(Calendar.getInstance().apply { add(Calendar.MINUTE, 2); set(Calendar.SECOND, 0) }.timeInMillis)
    }
    val clips = remember { Audio.list(context) }
    var clipName by rememberSaveable { mutableStateOf(clips.firstOrNull()?.name ?: "") }

    val valid = number.isNotBlank() && whenMs > System.currentTimeMillis() &&
        (if (type == TaskType.CALL) clipName.isNotBlank() else text.isNotBlank())

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val task = Task(
                        id = System.currentTimeMillis(),
                        type = type,
                        timeMillis = whenMs,
                        number = number.trim(),
                        audioFile = if (type == TaskType.CALL) clipName else "",
                        text = if (type == TaskType.MESSAGE) text else "",
                        answerDelaySec = delay.toIntOrNull()?.coerceIn(0, 60) ?: 6,
                    )
                    ScheduleStore.add(context, task)
                    Alarms.schedule(context, task)
                    onDismiss()
                },
            ) { Text("Schedule") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("New task") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(type == TaskType.CALL, { type = TaskType.CALL }, { Text("Call + play clip") })
                    FilterChip(type == TaskType.MESSAGE, { type = TaskType.MESSAGE }, { Text("Send message") })
                }

                Text("When", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickDate(context, whenMs) { whenMs = it } }) {
                        Text(SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(whenMs)))
                    }
                    OutlinedButton(onClick = { pickTime(context, whenMs) { whenMs = it } }) {
                        Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(whenMs)))
                    }
                }
                if (whenMs <= System.currentTimeMillis()) {
                    Text("Pick a time in the future.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                OutlinedTextField(
                    value = number, onValueChange = { number = it },
                    label = { Text("Phone number") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )

                if (type == TaskType.CALL) {
                    Text("Recording to play", style = MaterialTheme.typography.labelLarge)
                    if (clips.isEmpty()) {
                        Text("No recordings yet. Record or import one in the Recordings tab first.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    clips.forEach { c ->
                        Row(
                            Modifier.fillMaxWidth().selectable(clipName == c.name, role = Role.RadioButton) { clipName = c.name },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = clipName == c.name, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text("${c.name}  (${formatDuration(c.durationMs)})", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    OutlinedTextField(
                        value = delay, onValueChange = { delay = it.filter(Char::isDigit).take(2) },
                        label = { Text("Wait before playing (seconds)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Note: on stock Android an app can't tell when the other side answers, so the clip plays " +
                            "after this delay and is played on the device (it is not injected into the call audio).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        label = { Text("Message text") }, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
    )
}

private fun pickDate(context: android.content.Context, cur: Long, onSet: (Long) -> Unit) {
    val c = Calendar.getInstance().apply { timeInMillis = cur }
    DatePickerDialog(
        context,
        { _, y, m, d -> c.set(Calendar.YEAR, y); c.set(Calendar.MONTH, m); c.set(Calendar.DAY_OF_MONTH, d); onSet(c.timeInMillis) },
        c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH),
    ).show()
}

private fun pickTime(context: android.content.Context, cur: Long, onSet: (Long) -> Unit) {
    val c = Calendar.getInstance().apply { timeInMillis = cur }
    TimePickerDialog(
        context,
        { _, h, min -> c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, min); c.set(Calendar.SECOND, 0); onSet(c.timeInMillis) },
        c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true,
    ).show()
}

// ------------------------------------------------------------------ recordings tab

@Composable
fun RecordingsTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clips by remember { mutableStateOf(Audio.list(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    fun refresh() { clips = Audio.list(context) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching { Audio.startRecording(context) }.onFailure { error = it.message }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            error = null
            runCatching { withContext(Dispatchers.IO) { Audio.import(context, uri) } }
                .onSuccess { refresh() }
                .onFailure { error = it.message ?: it.toString() }
        }
    }

    DisposableEffect(Unit) { onDispose { Preview.stop() } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (Audio.recording) {
                Button(onClick = { Audio.stopRecording(); refresh() }) {
                    Icon(Icons.Default.Close, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Stop")
                }
            } else {
                Button(onClick = {
                    if (hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
                        runCatching { Audio.startRecording(context) }.onFailure { error = it.message }
                    } else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text("Record") }
            }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("audio/*")) }) { Text("Import audio") }
        }
        if (Audio.recording) {
            Text("Recording ${Audio.recordingName}…", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary)
        }
        error?.let { Text("Error: $it", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        HorizontalDivider()

        if (clips.isEmpty() && !Audio.recording) {
            Text("No recordings. Record with the mic, or import an audio file.", Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(clips, key = { it.name }) { clip ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { Preview.toggle(clip) }) {
                        Icon(
                            if (Preview.playing == clip.name) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = "Play",
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(clip.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontFamily = FontFamily.Monospace)
                        Text("${formatDuration(clip.durationMs)} · ${clip.sizeBytes / 1024} KB", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { Preview.stop(); Audio.delete(context, clip); refresh() }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

/** A tiny shared player for previewing clips in the Recordings tab. */
object Preview {
    private var mp: MediaPlayer? = null
    var playing by mutableStateOf<String?>(null)
        private set

    fun toggle(clip: Clip) {
        if (playing == clip.name) { stop(); return }
        stop()
        runCatching {
            mp = MediaPlayer().apply {
                setDataSource(clip.file.absolutePath)
                setOnCompletionListener { stop() }
                prepare()
                start()
            }
            playing = clip.name
        }.onFailure { stop() }
    }

    fun stop() {
        runCatching { mp?.release() }
        mp = null
        playing = null
    }
}

// ------------------------------------------------------------------ shared bits

@Composable
fun InfoCard(title: String, text: String, error: Boolean = false, actions: @Composable () -> Unit = {}) {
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

fun hasPermission(context: android.content.Context, perm: String) =
    androidx.core.content.ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

fun missingPermissions(context: android.content.Context, perms: Array<String>) =
    perms.filterNot { hasPermission(context, it) }
