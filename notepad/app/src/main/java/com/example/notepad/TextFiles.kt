package com.example.notepad

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Reading and writing text files picked with the system file dialog (Storage Access Framework). */
object TextFiles {
    /** Larger files would make the text box slow. */
    const val MAX_CHARS = 1_000_000

    suspend fun load(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
        input.use { stream ->
            val text = stream.reader(Charsets.UTF_8).readText()
            if (text.length > MAX_CHARS) throw IOException("File is too large (more than $MAX_CHARS characters)")
            text
        }
    }

    suspend fun save(context: Context, uri: Uri, text: String) = withContext(Dispatchers.IO) {
        // "wt" = write and truncate, so a shorter text does not leave old text at the end.
        val output = try {
            context.contentResolver.openOutputStream(uri, "wt")
        } catch (e: IllegalArgumentException) {
            context.contentResolver.openOutputStream(uri, "w")  // some providers don't know "wt"
        } ?: throw IOException("Cannot write the file")
        output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** The file name shown by the file picker, e.g. "note.txt". */
    fun displayName(context: Context, uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "file"

    /** Keeps access to the file after the app restarts, so "Save" still works later. */
    fun keepAccess(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }
}
