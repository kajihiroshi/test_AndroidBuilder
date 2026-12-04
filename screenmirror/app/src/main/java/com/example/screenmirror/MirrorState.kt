package com.example.screenmirror

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Live state the UI observes while the mirror service runs. */
object MirrorState {
    var running by mutableStateOf(false)
    var connected by mutableStateOf(false)
    var fps by mutableStateOf(0)
    var lastError by mutableStateOf<String?>(null)
}
