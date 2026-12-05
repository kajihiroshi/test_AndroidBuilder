package com.example.contactxls

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.CircularProgressIndicator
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

object AppState {
    var granted by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var phone by mutableStateOf<List<Contacts.Entry>>(emptyList())
    var sim by mutableStateOf<List<Contacts.Entry>>(emptyList())
    var simNote by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { Screen() } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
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
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.WRITE_CONTACTS)
            add(Manifest.permission.READ_PHONE_STATE)
        }.toTypedArray()
    }

    fun load() {
        scope.launch {
            AppState.loading = true
            AppState.error = null
            try {
                val phone = withContext(Dispatchers.IO) { Contacts.readPhone(context) }
                val sim = withContext(Dispatchers.IO) { Contacts.readSim(context) }
                AppState.phone = phone
                AppState.sim = sim.entries
                AppState.simNote = sim.error
            } catch (e: Exception) {
                AppState.error = e.message ?: e.toString()
            } finally {
                AppState.loading = false
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        AppState.granted = result[Manifest.permission.READ_CONTACTS] == true
        if (AppState.granted) load()
    }

    // Export: let the user pick where to save the .xlsx, then write both sheets.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(XLSX_MIME)
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            AppState.busy = true; AppState.status = null; AppState.error = null
            try {
                val count = withContext(Dispatchers.IO) { exportTo(context, uri) }
                AppState.status = "Exported $count contact(s): " +
                    "${AppState.phone.size} phone, ${AppState.sim.size} SIM."
            } catch (e: Exception) {
                AppState.error = "Export failed: ${e.message ?: e}"
            } finally {
                AppState.busy = false
            }
        }
    }

    // Import: pick an .xlsx and merge its sheets into phone / SIM storage.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            AppState.busy = true; AppState.status = null; AppState.error = null
            try {
                val r = withContext(Dispatchers.IO) { importFrom(context, uri) }
                AppState.status = r
                load()
            } catch (e: Exception) {
                AppState.error = "Import failed: ${e.message ?: e}"
            } finally {
                AppState.busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        AppState.granted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (AppState.granted) { if (AppState.phone.isEmpty() && AppState.sim.isEmpty()) load() }
        else permLauncher.launch(perms)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ContactXLS") },
                actions = {
                    if (AppState.granted) TextButton(onClick = { load() }, enabled = !AppState.loading && !AppState.busy) {
                        Text("Refresh")
                    }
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
                        Text("Contacts permission needed", style = MaterialTheme.typography.titleMedium)
                        Text("ContactXLS needs the Contacts permission to read and write your address book.")
                        Button(onClick = { permLauncher.launch(perms) }) { Text("Grant permission") }
                    }
                }
                return@Column
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { exportLauncher.launch("contacts.xlsx") },
                    enabled = !AppState.busy && !AppState.loading,
                    modifier = Modifier.height(48.dp),
                ) { Text("Export to Excel") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf(XLSX_MIME, "application/octet-stream", "*/*")) },
                    enabled = !AppState.busy && !AppState.loading,
                    modifier = Modifier.height(48.dp),
                ) { Text("Import from Excel") }
            }

            if (AppState.loading || AppState.busy) CircularProgressIndicator(Modifier.height(24.dp), strokeWidth = 2.dp)
            AppState.status?.let {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(it, Modifier.padding(16.dp))
                }
            }
            AppState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            HorizontalDivider()
            Section("Phone contacts", AppState.phone, note = null)
            HorizontalDivider()
            Section("SIM contacts", AppState.sim, note = AppState.simNote)

            Spacer(Modifier.height(24.dp))
            Text(
                "Export writes two sheets — \"Phone\" and \"SIM\" — into one .xlsx. " +
                    "Import reads the same two sheets back, adding phone rows to the phone address book " +
                    "and SIM rows to the SIM card.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun Section(title: String, entries: List<Contacts.Entry>, note: String?) {
    Text("$title (${entries.size})", style = MaterialTheme.typography.titleLarge)
    if (note != null) {
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    entries.take(50).forEach { e ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(e.name.ifBlank { "(no name)" }, style = MaterialTheme.typography.bodyLarge)
                Text(
                    e.number.ifBlank { "(no number)" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (entries.size > 50) {
        Text(
            "…and ${entries.size - 50} more (all are exported)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// --------------------------------------------------------------- export / import glue

private val HEADER = listOf("Name", "Number")

private fun toSheet(name: String, entries: List<Contacts.Entry>): Xlsx.Sheet {
    val rows = ArrayList<List<String>>(entries.size + 1)
    rows.add(HEADER)
    entries.forEach { rows.add(listOf(it.name, it.number)) }
    return Xlsx.Sheet(name, rows)
}

private fun exportTo(ctx: Context, uri: Uri): Int {
    val sheets = listOf(
        toSheet("Phone", AppState.phone),
        toSheet("SIM", AppState.sim),
    )
    ctx.contentResolver.openOutputStream(uri, "wt")?.use { Xlsx.write(it, sheets) }
        ?: throw IllegalStateException("Could not open the destination file.")
    return AppState.phone.size + AppState.sim.size
}

private fun rowsToEntries(rows: List<List<String>>): List<Contacts.Entry> {
    if (rows.isEmpty()) return emptyList()
    var start = 0
    val first = rows[0]
    if (first.size >= 1 && first[0].trim().equals("Name", true)) start = 1 // skip header
    val out = ArrayList<Contacts.Entry>()
    for (i in start until rows.size) {
        val r = rows[i]
        val name = r.getOrElse(0) { "" }.trim()
        val number = r.getOrElse(1) { "" }.trim()
        if (name.isNotBlank() || number.isNotBlank()) out.add(Contacts.Entry(name, number))
    }
    return out
}

private fun importFrom(ctx: Context, uri: Uri): String {
    val sheets = ctx.contentResolver.openInputStream(uri)?.use { Xlsx.read(it) }
        ?: throw IllegalStateException("Could not open the file.")
    if (sheets.isEmpty()) throw IllegalStateException("No sheets found in the file.")

    // Classify sheets: anything whose name mentions "sim" is SIM; otherwise phone.
    // If there is exactly one sheet, treat it as phone.
    val phoneEntries = ArrayList<Contacts.Entry>()
    val simEntries = ArrayList<Contacts.Entry>()
    if (sheets.size == 1) {
        phoneEntries.addAll(rowsToEntries(sheets[0].rows))
    } else {
        for (s in sheets) {
            val entries = rowsToEntries(s.rows)
            if (s.name.contains("sim", true)) simEntries.addAll(entries) else phoneEntries.addAll(entries)
        }
    }

    val sb = StringBuilder()
    val phoneAdded = Contacts.writePhone(ctx, phoneEntries)
    sb.append("Imported $phoneAdded of ${phoneEntries.size} phone contact(s).")
    if (simEntries.isNotEmpty()) {
        val r = Contacts.writeSim(ctx, simEntries)
        sb.append(" SIM: added ${r.added} of ${simEntries.size}.")
        if (r.error != null) sb.append(" (${r.error})")
    }
    return sb.toString()
}
