package com.example.sendsms

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SendSmsTheme { Screen() } }
    }
}

@Composable
fun SendSmsTheme(content: @Composable () -> Unit) {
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
    val scope = rememberCoroutineScope()

    var smsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val perms = remember {
        buildList {
            add(Manifest.permission.SEND_SMS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    val permLauncher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { result ->
        smsGranted = result[Manifest.permission.SEND_SMS] == true
    }

    fun startGateway() {
        val intent = Intent(context, GatewayService::class.java)
        ContextCompat.startForegroundService(context, intent)
    }
    fun stopGateway() {
        context.stopService(Intent(context, GatewayService::class.java))
    }

    Scaffold(topBar = { TopAppBar(title = { Text("SendSms") }) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Send SMS from the PC", style = MaterialTheme.typography.headlineSmall)
            Text(
                "This phone sends the text message from its own SIM. Type the number and message on the PC " +
                    "and press Send; it comes to this phone over the USB cable.",
                style = MaterialTheme.typography.bodyLarge,
            )

            if (!smsGranted) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("SMS permission needed", style = MaterialTheme.typography.titleMedium)
                        Text("Sending SMS needs your permission. Messages are sent from this SIM and may be charged by your carrier.")
                        Button(onClick = { permLauncher.launch(perms) }) { Text("Grant SMS permission") }
                    }
                }
            }

            // Gateway control.
            HorizontalDivider()
            Text("Gateway", style = MaterialTheme.typography.titleMedium)
            Text(if (GatewayState.running) "Running on 127.0.0.1:${GatewayService.PORT}" else "Stopped",
                color = if (GatewayState.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { startGateway() }, enabled = smsGranted && !GatewayState.running) { Text("Start gateway") }
                OutlinedButton(onClick = { stopGateway() }, enabled = GatewayState.running) { Text("Stop") }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("On the PC (adb is in D:\\AndroidTools\\Sdk\\platform-tools)", style = MaterialTheme.typography.titleSmall)
                    Text("adb forward tcp:${GatewayService.PORT} tcp:${GatewayService.PORT}\npython sendsms.py",
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    Text("The window has Number and Message fields and a Send button.", style = MaterialTheme.typography.bodySmall)
                }
            }

            HorizontalDivider()
            ManualSend(context = context, enabled = smsGranted, onSend = { to, text, done ->
                scope.launch {
                    val r = Sms.send(context, to, text)
                    GatewayState.addLog(if (r.ok) "Manual OK: ${r.info}" else "Manual FAILED: ${r.info}")
                    done(r.ok, r.info)
                }
            })

            HorizontalDivider()
            Text("Activity", style = MaterialTheme.typography.titleMedium)
            if (GatewayState.log.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
            GatewayState.log.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualSend(context: Context, enabled: Boolean, onSend: (String, String, (Boolean, String) -> Unit) -> Unit) {
    var to by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }

    Text("Send from the phone (test)", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = to, onValueChange = { to = it }, label = { Text("Phone number") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
    )
    OutlinedTextField(
        value = text, onValueChange = { text = it }, label = { Text("Message") },
        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
    )
    Button(
        onClick = {
            sending = true; status = null
            onSend(to, text) { ok, info -> sending = false; status = (if (ok) "\u2713 " else "\u2717 ") + info }
        },
        enabled = enabled && !sending && to.isNotBlank() && text.isNotEmpty(),
    ) { Text(if (sending) "Sending\u2026" else "Send") }
    status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}
