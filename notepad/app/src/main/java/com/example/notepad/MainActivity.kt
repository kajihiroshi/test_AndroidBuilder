package com.example.notepad

import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The open document. A single object (not saved in the Bundle, which is limited
 * to about 1 MB), so the text survives screen rotation.
 */
object Document {
    var text by mutableStateOf("")
    var uri by mutableStateOf<Uri?>(null)
    var name by mutableStateOf("Untitled.txt")
    var modified by mutableStateOf(false)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NotepadTheme { NotepadScreen() } }
    }
}

@Composable
fun NotepadTheme(content: @Composable () -> Unit) {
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
fun NotepadScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }
    // An action ("new" / "load") waiting for "discard unsaved changes?" confirmation.
    var confirm by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun message(text: String) = scope.launch { snackbar.showSnackbar(text) }

    fun saveTo(uri: Uri) = scope.launch {
        try {
            TextFiles.save(context, uri, Document.text)
            Document.uri = uri
            Document.name = TextFiles.displayName(context, uri)
            Document.modified = false
            message("Saved: ${Document.name}")
        } catch (e: Exception) {
            message("Save failed: ${e.message}")
        }
    }

    // "LoadText": the system Open dialog (Android's OpenFileDialog).
    val openDialog = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                Document.text = TextFiles.load(context, uri)
                TextFiles.keepAccess(context, uri)
                Document.uri = uri
                Document.name = TextFiles.displayName(context, uri)
                Document.modified = false
                message("Loaded: ${Document.name}")
            } catch (e: Exception) {
                message("Load failed: ${e.message}")
            }
        }
    }

    // "Save as": the system Save dialog (Android's SaveFileDialog).
    val saveDialog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            TextFiles.keepAccess(context, uri)
            saveTo(uri)
        }
    }

    fun load() = openDialog.launch(arrayOf("text/*", "application/json", "application/xml"))
    fun saveAs() = saveDialog.launch(Document.name)
    fun save() = Document.uri?.let { saveTo(it) } ?: saveAs()
    fun newDocument() {
        Document.text = ""
        Document.uri = null
        Document.name = "Untitled.txt"
        Document.modified = false
    }
    fun unlessUnsaved(action: () -> Unit) {
        if (Document.modified) confirm = action else action()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Notepad")
                        Text(
                            (if (Document.modified) "* " else "") + Document.name,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { unlessUnsaved(::load) }) { Text("Load") }
                    TextButton(onClick = { save() }) { Text("Save") }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("New") }, onClick = {
                            menuOpen = false
                            unlessUnsaved(::newDocument)
                        })
                        DropdownMenuItem(text = { Text("Save as...") }, onClick = {
                            menuOpen = false
                            saveAs()
                        })
                    }
                },
            )
        },
    ) { padding ->
        // The text box.
        OutlinedTextField(
            value = Document.text,
            onValueChange = {
                Document.text = it
                Document.modified = true
            },
            placeholder = { Text("Type your text here") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier
                .padding(padding)
                .windowInsetsPadding(WindowInsets.ime)
                .padding(8.dp)
                .fillMaxSize(),
        )
    }

    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Unsaved changes") },
            text = { Text("\"${Document.name}\" has unsaved changes. Discard them?") },
            confirmButton = { TextButton(onClick = { confirm = null; action() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
