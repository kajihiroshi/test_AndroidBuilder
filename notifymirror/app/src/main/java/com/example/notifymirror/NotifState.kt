package com.example.notifymirror

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One notification forwarded to the PC. */
data class NotifItem(
    val time: Long,
    val app: String,
    val title: String,
    val text: String,
)

/** Shared, observable state shown in the app UI. Changed on the main thread. */
object NotifState {
    var clients by mutableStateOf(0)
    val recent = mutableStateListOf<NotifItem>()

    fun add(item: NotifItem) {
        recent.add(0, item)
        while (recent.size > 100) recent.removeAt(recent.size - 1)
    }
}
