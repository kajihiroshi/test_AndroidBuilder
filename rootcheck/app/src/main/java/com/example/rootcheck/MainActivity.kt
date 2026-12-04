package com.example.rootcheck

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** App state kept outside the Activity, so it survives rotation. */
object AppState {
    var busy by mutableStateOf(false)
    var result by mutableStateOf<RootResult?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RootCheckTheme { Screen() } }
    }
}

@Composable
fun RootCheckTheme(content: @Composable () -> Unit) {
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
fun Screen() {
    val scope = rememberCoroutineScope()
    val result = AppState.result

    fun requestRoot() {
        if (AppState.busy) return
        scope.launch {
            AppState.busy = true
            AppState.result = try {
                Root.request()
            } catch (e: Exception) {
                RootResult(false, "Error", "", "", "unknown", e.message ?: e.toString())
            } finally {
                AppState.busy = false
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("RootCheck") }) }) { padding ->
        Column(
            Modifier.padding(padding).windowInsetsPadding(WindowInsets.ime)
                .verticalScroll(rememberScrollState()).padding(24.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (result == null) {
                ConsentContent(busy = AppState.busy, onAccept = { requestRoot() })
            } else {
                ResultContent(result, busy = AppState.busy, onRetry = { requestRoot() })
            }
        }
    }
}

@Composable
fun ConsentContent(busy: Boolean, onAccept: () -> Unit) {
    Text("Set up root access", style = MaterialTheme.typography.headlineSmall)
    Text(
        "This app checks whether this device already has root, and asks your root manager " +
            "for permission so the other tools can use it.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("When you tap Accept, the app will:", style = MaterialTheme.typography.titleSmall)
            Text("1. Run the `su` command.")
            Text("2. Your root manager (Magisk, SuperSU, or the emulator's root) may show a prompt — allow it.")
            Text("3. The app runs `id` as root and reports the result.")
            Spacer(Modifier.height(4.dp))
            Text(
                "It does NOT install or force root. If the device isn't rooted, it simply reports that. " +
                    "Rooting is something you set up yourself (an emulator's root toggle, or Magisk on a device you own).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Button(onClick = onAccept, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        if (busy) CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp)
        else Text("Accept and request root")
    }
}

@Composable
fun ResultContent(r: RootResult, busy: Boolean, onRetry: () -> Unit) {
    val good = r.granted
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (good) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(r.summary, style = MaterialTheme.typography.headlineSmall)
            if (r.id.isNotEmpty()) Field("id", r.id)
            if (r.suPath.isNotEmpty()) Field("su", r.suPath)
            Field("Root manager", r.manager)
            if (r.details.isNotEmpty()) {
                HorizontalDivider()
                Text(r.details, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onRetry, enabled = !busy) {
            if (busy) CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp) else Text("Check again")
        }
    }

    if (good) {
        HorizontalDivider()
        CommandTester()
    }
}

/** Optional: run a shell command as root to confirm the other tools will work. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandTester() {
    val scope = rememberCoroutineScope()
    var command by rememberSaveable { mutableStateOf("id") }
    var output by rememberSaveable { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }

    fun run() {
        if (running || command.isBlank()) return
        scope.launch {
            running = true
            output = try {
                Root.runAsRoot(command.trim()).ifBlank { "(no output)" }
            } catch (e: Exception) {
                "Error: ${e.message}"
            } finally {
                running = false
            }
        }
    }

    Text("Try a root command", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = command, onValueChange = { command = it }, label = { Text("Command") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { run() }),
    )
    OutlinedButton(onClick = { run() }, enabled = !running) { Text("Run as root") }
    if (output.isNotEmpty()) {
        Card(Modifier.fillMaxWidth()) {
            Text(
                output, modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            )
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
fun Field(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}
