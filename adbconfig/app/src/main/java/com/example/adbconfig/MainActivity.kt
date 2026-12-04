package com.example.adbconfig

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

object AppState {
    var state by mutableStateOf<AdbState?>(null)
    var loading by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AdbTheme { Screen() } }
    }
}

@Composable
fun AdbTheme(content: @Composable () -> Unit) {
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
    var port by rememberSaveable { mutableStateOf(Adb.DEFAULT_PORT.toString()) }
    var persistent by rememberSaveable { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            AppState.loading = true
            AppState.state = try {
                Adb.read().also { if (it.persistent) persistent = true }
            } catch (e: Exception) {
                AppState.message = e.message; null
            } finally {
                AppState.loading = false
            }
        }
    }

    fun act(block: suspend () -> String) {
        scope.launch {
            AppState.loading = true
            try {
                val out = block().trim()
                AppState.message = if (out.contains("done")) "Done." else out.ifBlank { "Done." }
                AppState.state = Adb.read()
            } catch (e: Exception) {
                AppState.message = "Failed: ${e.message}"
            } finally {
                AppState.loading = false
            }
        }
    }

    LaunchedEffect(Unit) { if (AppState.state == null) refresh() }

    val s = AppState.state
    val portNum = port.toIntOrNull()
    val portOk = portNum in 1024..65535

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AdbConfig") },
                actions = { TextButton(onClick = { refresh() }, enabled = !AppState.loading) { Text("Refresh") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).windowInsetsPadding(WindowInsets.ime)
                .verticalScroll(rememberScrollState()).padding(20.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (AppState.loading) CircularProgressIndicator(Modifier.height(24.dp), strokeWidth = 2.dp)

            if (s != null && !s.rootOk) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Root is needed", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Changing how adbd listens needs root (LDPlayer: Settings > Other settings > " +
                                "Root permission). Allow the root prompt, then Refresh.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = { refresh() }) { Text("Try again") }
                    }
                }
                return@Column
            }

            // Current status.
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Current status", style = MaterialTheme.typography.titleMedium)
                    Field("Mode", s?.mode ?: "…")
                    Field("USB debugging", if (s?.adbEnabled == true) "On" else "Off")
                    Field("Survives reboot", if (s?.persistent == true) "Yes" else "No")
                    Field("Device IP", s?.ips?.joinToString(", ")?.ifEmpty { "(no Wi-Fi/LAN address)" } ?: "…")
                    if (s?.remote == true) {
                        HorizontalDivider()
                        Text("Connect from the PC:", style = MaterialTheme.typography.labelMedium)
                        val ip = s.ips.firstOrNull() ?: "<device-ip>"
                        Text("adb connect $ip:${s.tcpPort}", fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            HorizontalDivider()
            Text("Connection mode", style = MaterialTheme.typography.titleMedium)

            // Local (USB) mode.
            ModeRow(
                selected = s?.remote == false,
                title = "Local (USB only)",
                description = "adbd accepts connections over USB only. This is the normal, safer default.",
                onClick = { act { Adb.setLocal() } },
                enabled = !AppState.loading,
            )

            // Remote (Wi-Fi / TCP) mode.
            ModeRow(
                selected = s?.remote == true,
                title = "Remote (Wi-Fi / TCP)",
                description = "adbd also listens on the network, so you can `adb connect` over Wi-Fi. " +
                    "Anyone on the same network who has an authorised key can connect — use on trusted networks.",
                onClick = { if (portOk) act { Adb.setRemote(portNum!!, persistent) } },
                enabled = !AppState.loading && portOk,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 32.dp)) {
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") }, singleLine = true, modifier = Modifier.width(140.dp),
                    isError = !portOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("Keep after reboot")
                    Switch(checked = persistent, onCheckedChange = { persistent = it }, enabled = !AppState.loading)
                }
            }
            if (!portOk) Text("Port must be 1024–65535.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 32.dp))

            HorizontalDivider()
            Text("Other", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { act { Adb.restart() } }, enabled = !AppState.loading) { Text("Restart adbd") }
                OutlinedButton(
                    onClick = { act { Adb.setAdbEnabled(s?.adbEnabled != true) } },
                    enabled = !AppState.loading,
                ) { Text(if (s?.adbEnabled == true) "Turn USB debugging off" else "Turn USB debugging on") }
            }

            AppState.message?.let {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(it, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(
                "Switching modes restarts adbd, which briefly drops any current ADB connection.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun ModeRow(selected: Boolean, title: String, description: String, onClick: () -> Unit, enabled: Boolean) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Field(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(140.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}
