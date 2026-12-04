package com.example.autodial

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class TaskType { CALL, MESSAGE }

enum class TaskState { PENDING, DONE, FAILED, MISSED, RUNNING }

/**
 * One scheduled task: at [timeMillis], either call [number] and play [audioFile], or send [text]
 * to [number] as an SMS.
 */
data class Task(
    val id: Long,
    val type: TaskType,
    val timeMillis: Long,
    val number: String,
    val audioFile: String = "",   // CALL: a file name inside the recordings folder
    val text: String = "",        // MESSAGE: the SMS body
    val answerDelaySec: Int = 6,  // CALL: wait this long after dialing before playing the clip
    val state: TaskState = TaskState.PENDING,
    val result: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("type", type.name); put("time", timeMillis); put("number", number)
        put("audioFile", audioFile); put("text", text); put("answerDelaySec", answerDelaySec)
        put("state", state.name); put("result", result)
    }

    companion object {
        fun fromJson(o: JSONObject) = Task(
            id = o.getLong("id"),
            type = TaskType.valueOf(o.getString("type")),
            timeMillis = o.getLong("time"),
            number = o.optString("number"),
            audioFile = o.optString("audioFile"),
            text = o.optString("text"),
            answerDelaySec = o.optInt("answerDelaySec", 6),
            state = runCatching { TaskState.valueOf(o.optString("state")) }.getOrDefault(TaskState.PENDING),
            result = o.optString("result"),
        )
    }
}

/** The list of tasks, persisted to a JSON file. The in-memory list is observable by Compose. */
object ScheduleStore {
    val tasks: SnapshotStateList<Task> = mutableStateListOf()
    private var loaded = false

    private fun file(context: Context) = File(context.filesDir, "schedules.json")

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val f = file(context)
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            tasks.clear()
            for (i in 0 until arr.length()) tasks.add(Task.fromJson(arr.getJSONObject(i)))
        }
    }

    @Synchronized
    private fun save(context: Context) {
        val arr = JSONArray()
        tasks.forEach { arr.put(it.toJson()) }
        runCatching { file(context).writeText(arr.toString()) }
    }

    fun add(context: Context, task: Task) {
        load(context)
        tasks.add(task)
        tasks.sortBy { it.timeMillis }
        save(context)
    }

    fun remove(context: Context, id: Long) {
        load(context)
        tasks.removeAll { it.id == id }
        save(context)
    }

    fun get(context: Context, id: Long): Task? {
        load(context)
        return tasks.firstOrNull { it.id == id }
    }

    fun update(context: Context, id: Long, state: TaskState, result: String) {
        load(context)
        val i = tasks.indexOfFirst { it.id == id }
        if (i >= 0) tasks[i] = tasks[i].copy(state = state, result = result)
        save(context)
    }
}
