package com.example.screenmirror

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MirrorTheme { Screen() } }
    }
}

@Composable
fun MirrorTheme(content: @Composable () -> Unit) {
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
    val context = LocalContext.current
    var root by remember { mutableStateOf<Boolean?>(null) }
    var checking by remember { mutableStateOf(false) }

    suspend fun checkRoot() {
        checking = true
        root = withContext(Dispatchers.IO) { Root.available() }
        checking = false
    }
    LaunchedEffect(Unit) { checkRoot() }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Scaffold(topBar = { TopAppBar(title = { Text("ScreenMirror") }) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Mirror this screen to a USB-connected PC", style = MaterialTheme.typography.headlineSmall)

            if (root == false) {
                InfoCard(
                    "Root access is needed",
                    "Capturing the screen (screencap) and injecting input (input) need root.\n\n" +
                        "LDPlayer: Settings > Other settings > Root permission: Enable, then restart.\n" +
                        "BlueStacks 5: enable root in bluestacks.conf or use Magisk.\n\n" +
                        "Allow ScreenMirror when the root prompt appears.",
                    error = true,
                ) { Button(onClick = { }, enabled = false) { Text(if (checking) "Checking…" else "No root") } }
            }

            val svc = Intent(context, MirrorService::class.java)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val status = when {
                        !MirrorState.running -> "Stopped"
                        MirrorState.connected -> "Connected · ${MirrorState.fps} fps"
                        else -> "Waiting for the PC to connect…"
                    }
                    Text("Status: $status", style = MaterialTheme.typography.titleMedium)
                    MirrorState.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                    if (!MirrorState.running) {
                        Button(
                            onClick = { ContextCompat.startForegroundService(context, svc) },
                            enabled = root == true,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start mirroring") }
                    } else {
                        Button(
                            onClick = { context.startService(svc.apply { action = MirrorService.ACTION_STOP }) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Stop mirroring") }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("On the PC", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "adb forward tcp:${MirrorService.PORT} tcp:${MirrorService.PORT}\nmirrorview.exe",
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Then click Connect in mirrorview. The phone screen appears in the window; " +
                            "click and drag to control it, and type to send text.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
fun InfoCard(title: String, text: String, error: Boolean = false, actions: @Composable () -> Unit = {}) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            actions()
        }
    }
}
