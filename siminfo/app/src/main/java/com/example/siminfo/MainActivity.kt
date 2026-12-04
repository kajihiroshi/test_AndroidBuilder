package com.example.siminfo

import android.Manifest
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

object AppState {
    var granted by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var info by mutableStateOf<PhoneInfo?>(null)
    var error by mutableStateOf<String?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SimTheme { Screen() } }
    }
}

@Composable
fun SimTheme(content: @Composable () -> Unit) {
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

    val perms = remember {
        buildList {
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) add(Manifest.permission.READ_PHONE_NUMBERS)
        }.toTypedArray()
    }

    fun load() {
        scope.launch {
            AppState.loading = true
            AppState.error = null
            try {
                AppState.info = SimInfo.read(context)
            } catch (e: Exception) {
                AppState.error = e.message ?: e.toString()
            } finally {
                AppState.loading = false
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { result ->
        AppState.granted = result[Manifest.permission.READ_PHONE_STATE] == true
        if (AppState.granted) load()
    }

    LaunchedEffect(Unit) {
        AppState.granted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        if (AppState.granted) { if (AppState.info == null) load() } else launcher.launch(perms)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SimInfo") },
                actions = {
                    if (AppState.granted) TextButton(onClick = { load() }, enabled = !AppState.loading) { Text("Refresh") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!AppState.granted) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Phone permission needed", style = MaterialTheme.typography.titleMedium)
                        Text("SimInfo needs the Phone permission to read the SIM and IMEI.")
                        Button(onClick = { launcher.launch(perms) }) { Text("Grant permission") }
                    }
                }
                return@Column
            }

            if (AppState.loading) CircularProgressIndicator(Modifier.height(24.dp), strokeWidth = 2.dp)
            AppState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            AppState.info?.let { info ->
                if (!info.hasTelephony) {
                    Card { Text(info.note, Modifier.padding(16.dp)) }
                    return@let
                }

                Text("IMEI", style = MaterialTheme.typography.titleLarge)
                Text("${info.slotCount} radio slot(s)", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                info.imeis.forEach { e ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Slot ${e.slot + 1}", style = MaterialTheme.typography.labelMedium)
                            Text(
                                e.imei ?: "Not available",
                                style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace,
                                color = if (e.imei != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                            )
                            Text(
                                when (e.source) {
                                    "api" -> "Read with the standard API"
                                    "root" -> "Read with root (Android 10+ blocks the API)"
                                    "restricted" -> "Blocked: system apps only on Android 10+"
                                    else -> "Not reported by this device"
                                },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (info.note.isNotEmpty()) {
                    Text(info.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                HorizontalDivider()
                Text("SIM cards", style = MaterialTheme.typography.titleLarge)
                info.sims.forEach { sim -> SimCard(sim) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun SimCard(sim: SimEntry) {
    val color = if (sim.present) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
    Card(colors = CardDefaults.cardColors(containerColor = color), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Slot ${sim.slot + 1}: " + if (sim.present) "SIM present" else "No SIM (${sim.state})",
                style = MaterialTheme.typography.titleMedium,
            )
            if (sim.present) {
                Field("State", sim.state)
                if (sim.carrier.isNotBlank()) Field("Carrier", sim.carrier)
                if (sim.displayName.isNotBlank() && sim.displayName != sim.carrier) Field("Name", sim.displayName)
                Field("Number", sim.number.ifBlank { "(not stored on this SIM)" })
                if (sim.mccMnc.isNotBlank()) Field("MCC/MNC", sim.mccMnc)
                if (sim.country.isNotBlank()) Field("Country", sim.country)
                Field("Roaming data", if (sim.roaming) "On" else "Off")
                if (sim.subId >= 0) Field("Subscription id", sim.subId.toString())
            }
        }
    }
}

@Composable
fun Field(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(130.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}

