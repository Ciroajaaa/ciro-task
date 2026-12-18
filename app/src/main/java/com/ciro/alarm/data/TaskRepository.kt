package com.ciro.alarm.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class TaskRepository(context: Context) {
    private val prefs = context.getSharedPreferences("ciro_task_db", Context.MODE_PRIVATE)

    fun getThemeMode(): TerminalThemeMode {
        val raw = prefs.getString("theme_mode", TerminalThemeMode.DARK_GREEN.name)
        return runCatching { TerminalThemeMode.valueOf(raw!!) }.getOrDefault(TerminalThemeMode.DARK_GREEN)
    }

    fun setThemeMode(mode: TerminalThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun getSwipeRightAction(): String = prefs.getString("swipe_right", "DONE") ?: "DONE"
    fun getSwipeLeftAction(): String = prefs.getString("swipe_left", "DELETE") ?: "DELETE"

    fun getCategories(): List<Category> {
        val raw = prefs.getString("categories", null)
        if (raw == null) {
            val defaults = listOf(
                Category("DEF", "Default"),
                Category("FAM", "Family"),
                Category("EDU", "Education"),
                Category("PET", "Pet"),
                Category("MED", "Medical")
            )
            saveCategories(defaults)
            return defaults
        }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Category(o.getString("code"), o.getString("name"))
        }
    }

    fun saveCategories(categories: List<Category>) {
        val arr = JSONArray()
        categories.forEach { c ->
            arr.put(JSONObject().apply {
                put("code", c.code)
                put("name", c.name)
            })
        }
        prefs.edit().putString("categories", arr.toString()).apply()
    }

    fun getTasks(): List<TaskItem> {
        val raw = prefs.getString("tasks", null)
        if (raw == null) {
            val now = System.currentTimeMillis()
            val sample = listOf(
                TaskItem(
                    title = "Audit server & backup VPS",
                    categoryCode = "DEF",
                    dateMillis = now,
                    timeHour = 9,
                    timeMinute = 0,
                    reminderEnabled = true,
                    constantReminder = true,
                    notes = "Cek disk D:\\ dan log daemon",
                    subtasks = listOf(
                        SubTask(title = "Cek disk usage", isDone = true),
                        SubTask(title = "Sync repo cadangan", isDone = false)
                    )
                ),
                TaskItem(
                    title = "Beli pakan kucing",
                    categoryCode = "PET",
                    dateMillis = now + 86_400_000L,
                    timeHour = 17,
                    timeMinute = 30,
                    reminderEnabled = true
                ),
                TaskItem(
                    title = "Review materi Kotlin Coroutines",
                    categoryCode = "EDU",
                    dateMillis = now + 2 * 86_400_000L,
                    repeatUnit = RepeatUnit.WEEK,
                    repeatInterval = 1
                )
            )
            saveTasks(sample)
            return sample
        }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { TaskItem.fromJson(arr.getJSONObject(it)) }
    }

    fun saveTasks(tasks: List<TaskItem>) {
        val arr = JSONArray()
        tasks.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("tasks", arr.toString()).apply()
    }

    fun upsertTask(task: TaskItem) {
        val list = getTasks().toMutableList()
        val idx = list.indexOfFirst { it.id == task.id }
        if (idx >= 0) list[idx] = task else list.add(0, task)
        saveTasks(list)
    }

    fun deleteTask(id: String) {
        saveTasks(getTasks().filterNot { it.id == id })
    }
}
