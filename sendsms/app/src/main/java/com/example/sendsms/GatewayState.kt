package com.example.sendsms

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared, observable state of the gateway, shown in the UI. Changed on the main thread. */
object GatewayState {
    var running by mutableStateOf(false)
    val log = mutableStateListOf<String>()

    private val clock = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun addLog(line: String) {
        log.add(0, "${clock.format(Date())}  $line")
        while (log.size > 100) log.removeAt(log.size - 1)
    }
}
