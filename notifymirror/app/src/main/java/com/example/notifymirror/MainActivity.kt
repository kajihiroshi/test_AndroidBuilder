package com.example.notifymirror

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    var accessOn by remember { mutableStateOf(false) }

    // Re-check Notification access whenever the screen comes back to the front.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessOn = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val clock = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Scaffold(topBar = { TopAppBar(title = { Text("NotifyMirror") }) }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Mirror notifications to the PC", style = MaterialTheme.typography.headlineSmall)

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (accessOn) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (accessOn) "Notification access: ON" else "Notification access: OFF",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (accessOn) "PC connected: ${NotifState.clients}"
                        else "Turn on Notification access so NotifyMirror can read notifications.",
                    )
                    Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                        Text(if (accessOn) "Notification access settings" else "Turn on Notification access")
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("On the PC (adb is in D:\\AndroidTools\\Sdk\\platform-tools)", style = MaterialTheme.typography.titleSmall)
                    Text("adb forward tcp:${MirrorService.PORT} tcp:${MirrorService.PORT}\nnotifyview.exe",
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    Text("Notifications appear in a list on the PC.", style = MaterialTheme.typography.bodySmall)
                }
            }

            HorizontalDivider()
            Text("Recent on this phone", style = MaterialTheme.typography.titleMedium)
            if (NotifState.recent.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodySmall)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(NotifState.recent) { n ->
                    Column(Modifier.fillMaxWidth()) {
                        Text("${clock.format(Date(n.time))}  ${n.app}", style = MaterialTheme.typography.labelMedium)
                        if (n.title.isNotBlank()) Text(n.title, style = MaterialTheme.typography.bodyMedium)
                        if (n.text.isNotBlank()) Text(n.text, style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider(Modifier.padding(top = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
