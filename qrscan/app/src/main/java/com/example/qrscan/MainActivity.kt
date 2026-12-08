package com.example.qrscan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { QrScanTheme { Screen() } }
    }
}

@Composable
fun QrScanTheme(content: @Composable () -> Unit) {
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
    val results = remember { mutableStateListOf<ScanResult>() }
    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var imageError by remember { mutableStateOf<String?>(null) }

    fun add(r: ScanResult) {
        if (results.none { it.format == r.format && it.text == r.text }) results.add(0, r)
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCamera = it
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        imageError = null
        if (uri == null) return@rememberLauncherForActivityResult
        val found = decodeImage(context, uri)
        if (found.isEmpty()) imageError = "No barcode or QR code found in that image."
        else found.forEach(::add)
    }

    Scaffold(topBar = { TopAppBar(title = { Text("QrScan") }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (hasCamera) {
                Box(Modifier.fillMaxWidth().height(260.dp)) {
                    CameraScanner(onResult = { add(Decoder.toScanResult(it)) }, modifier = Modifier.fillMaxSize())
                }
            } else {
                Card(Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Camera is off", style = MaterialTheme.typography.titleMedium)
                        Text("Grant the camera permission to scan live, or decode a saved image below.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Grant camera")
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickImage.launch("image/*") }) { Text("Decode image") }
                if (results.isNotEmpty()) {
                    OutlinedButton(onClick = { results.clear() }) { Text("Clear") }
                }
            }

            imageError?.let {
                Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }

            if (results.isEmpty()) {
                Text("Point the camera at a barcode or QR code, or decode an image. " +
                    "Both 1D barcodes and 2D QR codes are recognised.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("${results.size} code(s)", Modifier.padding(start = 16.dp, top = 4.dp),
                    style = MaterialTheme.typography.labelMedium)
                LazyColumn(Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(results) { ResultCard(it) }
                }
            }
        }
    }
}

@Composable
private fun ResultCard(r: ScanResult) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (r.is2D) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.secondaryContainer,
        )) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(r.format, style = MaterialTheme.typography.titleMedium)
                Text(r.kind, style = MaterialTheme.typography.labelMedium)
            }
            Text(r.text, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
            HorizontalDivider()
            Field("Type", r.type)
            if (r.display.isNotBlank() && r.display != r.text) Field("Parsed", r.display)
            Field("Raw bytes", r.rawBytes.toString())
            r.metadata.forEach { Text(it, style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace) }

            if (r.type == "URI") {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, r.text.toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text("Open link") }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$label:", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Decode every code in a picked image. Large images are downscaled first for speed/memory. */
private fun decodeImage(context: android.content.Context, uri: Uri): List<ScanResult> {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / sample > 2000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return emptyList()
        Decoder.decodeAll(bitmap).map(Decoder::toScanResult)
    }.getOrDefault(emptyList())
}
