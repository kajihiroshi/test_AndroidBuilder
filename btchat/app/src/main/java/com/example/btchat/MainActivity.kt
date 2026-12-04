package com.example.btchat

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BtTheme {
                when (val s = BtChat.status) {
                    is BtStatus.Connected -> ChatScreen(s.peer)
                    is BtStatus.Listening -> WaitingScreen("Waiting for the other phone to join…", host = true)
                    is BtStatus.Connecting -> WaitingScreen("Connecting…", host = false)
                    is BtStatus.Idle -> HomeScreen()
                }
            }
        }
    }
}

@Composable
fun BtTheme(content: @Composable () -> Unit) {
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

// ------------------------------------------------------------------ Home / Join

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("btchat", Context.MODE_PRIVATE)
    var nick by rememberSaveable { mutableStateOf(prefs.getString("nick", "")!!) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    var showJoin by rememberSaveable { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<PairedDevice>>(emptyList()) }

    // Bluetooth needs runtime permission on Android 12+ (install-time before that).
    val requiredPerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        else arrayOf()
    }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    val enableLauncher = rememberLauncherForActivityResult(StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) pending?.invoke()
        else localError = "Bluetooth was not turned on."
    }
    fun afterPerms() {
        localError = null
        if (BtChat.isOn(context)) pending?.invoke()
        else enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }
    val permLauncher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) afterPerms()
        else localError = "Bluetooth permission is needed to chat."
    }
    fun ready(action: () -> Unit) {
        pending = action
        val missing = requiredPerms.any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing) permLauncher.launch(requiredPerms) else afterPerms()
    }

    fun saveNick() = prefs.edit().putString("nick", nick.trim()).apply()

    Scaffold(topBar = { TopAppBar(title = { Text(if (showJoin) "Join a chat" else "BtChat") }) }) { padding ->
        Column(
            Modifier.padding(padding).windowInsetsPadding(WindowInsets.ime).padding(24.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = nick,
                onValueChange = { nick = it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '-' }.take(16) },
                label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("1-16 letters, digits, _ or -") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
            val canGo = nick.isNotBlank()

            if (!showJoin) {
                Button(
                    onClick = { saveNick(); ready { BtChat.host(context, nick.trim()) } },
                    enabled = canGo, modifier = Modifier.fillMaxWidth(),
                ) { Text("Host a chat (wait for the other phone)") }
                OutlinedButton(
                    onClick = {
                        saveNick()
                        ready { devices = BtChat.pairedDevices(context); showJoin = true }
                    },
                    enabled = canGo, modifier = Modifier.fillMaxWidth(),
                ) { Text("Join a chat (connect to a host)") }

                localError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                BtChat.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Text(
                    "Needs two phones with real Bluetooth (not an emulator). " +
                        "Pair the two phones once in Android's Bluetooth settings, then one phone hosts and the other joins it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
                    Text("Open Bluetooth settings")
                }
            } else {
                Text("Paired devices", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Pick the phone that is hosting. It must have tapped \"Host a chat\" first.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (devices.isEmpty()) {
                    Text("No paired devices. Pair the two phones in Bluetooth settings first.")
                    TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
                        Text("Open Bluetooth settings")
                    }
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(devices, key = { it.address }) { d ->
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable { BtChat.join(context, d.address, nick.trim()) }
                                .padding(vertical = 12.dp),
                        ) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall)
                            Text(d.address, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { devices = BtChat.pairedDevices(context) }) { Text("Refresh") }
                    TextButton(onClick = { showJoin = false }) { Text("Back") }
                }
                localError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

// ------------------------------------------------------------------ Waiting (host / connecting)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WaitingScreen(message: String, host: Boolean) {
    val context = LocalContext.current
    val discoverable = rememberLauncherForActivityResult(StartActivityForResult()) {}

    Scaffold(topBar = { TopAppBar(title = { Text("BtChat") }) }) { padding ->
        Column(
            Modifier.padding(padding).padding(24.dp).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            CircularProgressIndicator()
            Text(message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (host) {
                Text(
                    "On the other phone, open BtChat, tap \"Join a chat\" and pick this phone.",
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = {
                    discoverable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE))
                }) { Text("Make this phone discoverable") }
            }
            Button(onClick = { BtChat.stop() }) { Text("Cancel") }
        }
    }
}

// --------------------------------------------------------------------- Chat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(peer: String) {
    val lines = BtChat.lines
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1)
    }

    fun send() {
        BtChat.send(input)
        input = ""
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("BtChat — $peer") },
                actions = { TextButton(onClick = { BtChat.stop() }) { Text("Leave") } },
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it.take(500) },
                    placeholder = { Text("Message") }, modifier = Modifier.weight(1f), maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
                IconButton(onClick = { send() }, enabled = input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(lines) { line -> ChatLineView(line) }
        }
    }
}

@Composable
fun ChatLineView(line: ChatLine) {
    if (line.kind == ChatLine.Kind.SYSTEM) {
        Text(
            line.text, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (line.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (line.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!line.mine) {
                    Text(line.nick, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary)
                }
                Text(line.text, style = MaterialTheme.typography.bodyLarge)
                Text(line.time, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.End))
            }
        }
    }
}
