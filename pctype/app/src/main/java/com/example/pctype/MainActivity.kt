package com.example.pctype

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PcTypeTheme { Screen() } }
    }
}

@Composable
fun PcTypeTheme(content: @Composable () -> Unit) {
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

    Scaffold(topBar = { TopAppBar(title = { Text("PcType") }) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(20.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Type from your PC into any app", style = MaterialTheme.typography.headlineSmall)
            Text(
                "PcType is a keyboard. When it is the active keyboard, text you type on the PC (over the USB " +
                    "cable) appears at the cursor in whatever app is in front.",
                style = MaterialTheme.typography.bodyLarge,
            )

            Steps(
                "Set-up (once)",
                listOf(
                    "1. Tap \"Enable keyboards\" and turn PcType on. Android warns that a keyboard can read what " +
                        "you type \u2014 that is the standard warning for every keyboard.",
                    "2. Open the app you want to type into, tap a text field, then tap \"Choose keyboard\" and pick PcType.",
                ),
            )
            Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }, modifier = Modifier.fillMaxWidth()) { Text("Enable keyboards") }
            Button(onClick = {
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            }, modifier = Modifier.fillMaxWidth()) { Text("Choose keyboard") }

            HorizontalDivider()
            Steps(
                "On the PC (adb is in D:\\AndroidTools\\Sdk\\platform-tools)",
                listOf(
                    "1. Connect the USB cable with USB debugging on.",
                    "2. Forward the port:  adb forward tcp:${PcImeService.PORT} tcp:${PcImeService.PORT}",
                    "3. Run the helper and type:  python pctype.py",
                ),
            )
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(
                    "adb forward tcp:${PcImeService.PORT} tcp:${PcImeService.PORT}\npython pctype.py",
                    Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
                )
            }

            HorizontalDivider()
            Text("Try it", style = MaterialTheme.typography.titleMedium)
            Text("Pick PcType as the keyboard, tap the box below, and type from the PC.",
                style = MaterialTheme.typography.bodySmall)
            var sample by remember { mutableStateOf("") }
            OutlinedTextField(
                value = sample, onValueChange = { sample = it },
                label = { Text("Test field") }, modifier = Modifier.fillMaxWidth().height(120.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun Steps(title: String, steps: List<String>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            steps.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
