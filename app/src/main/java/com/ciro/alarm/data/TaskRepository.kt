package com.ciro.alarm.data

import android.content.Context
import com.ciro.alarm.sync.BackupManager
import org.json.JSONArray
import org.json.JSONObject

class TaskRepository(context: Context) {
    private val appContext = context.applicationContext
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
                Category("FAM", "Keluarga"),
                Category("EDU", "Belajar"),
                Category("PET", "Peliharaan"),
                Category("MED", "Kesehatan")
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
        val existing = if (raw == null) emptyList()
            else JSONArray(raw).let { arr -> (0 until arr.length()).map { TaskItem.fromJson(arr.getJSONObject(it)) } }
        // Seed v2: instalasi Tahap 1 hanya punya 3 contoh; ganti dengan contoh
        // mockup (TODAY 4, NEXT_7D 4, task selesai) sekali saja.
        if (prefs.getInt("seed_version", 0) < 2 && existing.size <= 3) {
            val seed = seedTasks()
            saveTasks(seed)
            prefs.edit().putInt("seed_version", 2).apply()
            return seed
        }
        return existing
    }

    private fun at(dayOffset: Int, hour: Int, minute: Int): Long =
        java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, dayOffset)
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, minute)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun seedTasks(): List<TaskItem> = listOf(
        TaskItem(title = "Task hari ini tampil di sini", categoryCode = "FAM",
            dateMillis = at(0, 11, 48), timeHour = 11, timeMinute = 48),
        TaskItem(title = "Contoh task yang simpel", categoryCode = "DEF",
            dateMillis = at(0, 12, 48), timeHour = 12, timeMinute = 48),
        TaskItem(title = "Bisa tambah banyak subtask ke satu task", categoryCode = "FAM",
            dateMillis = at(0, 13, 48), timeHour = 13, timeMinute = 48,
            notes = "detailnya ditulis di catatan",
            subtasks = listOf(
                SubTask(title = "Subtask ini buat detail lebih lanjut."),
                SubTask(title = "Kamu bisa tambah subtask lain.")
            )),
        TaskItem(title = "Atur prioritas task", categoryCode = "EDU", priority = 3,
            dateMillis = at(0, 14, 48), timeHour = 14, timeMinute = 48,
            reminderEnabled = true, reminderMinutes = 30),
        TaskItem(title = "Task 7 hari ke depan tampil di sini", categoryCode = "FAM",
            dateMillis = at(2, 11, 48), timeHour = 11, timeMinute = 48),
        TaskItem(title = "Pakai tag biar task makin jelas", categoryCode = "PET",
            dateMillis = at(2, 11, 48), timeHour = 11, timeMinute = 48),
        TaskItem(title = "Contoh task dengan fitur lengkap", categoryCode = "EDU", priority = 3,
            dateMillis = at(3, 11, 48), timeHour = 11, timeMinute = 48,
            reminderEnabled = true, constantReminder = true, reminderMinutes = 0,
            repeatUnit = RepeatUnit.WEEK, repeatInterval = 1,
            repeatDays = listOf(java.util.Calendar.FRIDAY),
            notes = "ulangi tiap Jumat, pengingat konstan",
            subtasks = listOf(SubTask(title = "cek jadwal", isDone = true), SubTask(title = "siapkan materi"))),
        TaskItem(title = "Wall angel 10 menit", categoryCode = "MED", priority = 2,
            dateMillis = at(1, 6, 0), timeHour = 6, timeMinute = 0,
            reminderEnabled = true, reminderMinutes = 5,
            repeatUnit = RepeatUnit.DAY, repeatInterval = 1),
        // Task selesai contoh (buat Stats tidak kosong)
        TaskItem(title = "Absen Pagi", categoryCode = "DEF", dateMillis = at(0, 6, 30),
            timeHour = 6, timeMinute = 30, isDone = true, completedAtMillis = at(0, 6, 30),
            repeatUnit = RepeatUnit.DAY),
        TaskItem(title = "Ganti sarung bantal", categoryCode = "FAM", dateMillis = at(-3, 7, 1),
            isDone = true, completedAtMillis = at(-3, 7, 1), repeatUnit = RepeatUnit.WEEK),
        TaskItem(title = "Cek tekanan darah", categoryCode = "MED", dateMillis = at(-5, 7, 1),
            isDone = true, completedAtMillis = at(-5, 7, 1)),
        TaskItem(title = "Cuci motor", categoryCode = "DEF", dateMillis = at(-11, 7, 1),
            isDone = true, completedAtMillis = at(-11, 7, 1)),
        TaskItem(title = "Bersihkan filter AC", categoryCode = "FAM", dateMillis = at(-25, 7, 1),
            isDone = true, completedAtMillis = at(-25, 7, 1), repeatUnit = RepeatUnit.MONTH)
    )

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
        // Backup otomatis ke Telegram tiap task disimpan/diedit (pola
        // CiroDisiplin); mutasi beruntun digabung debounce di BackupManager.
        BackupManager.triggerAutoBackup(
            appContext, exportBackupJson(), task.title,
            if (idx >= 0) "edit" else "save"
        )
    }

    fun deleteTask(id: String) {
        val title = getTasks().firstOrNull { it.id == id }?.title ?: "Data Task"
        saveTasks(getTasks().filterNot { it.id == id })
        BackupManager.triggerAutoBackup(appContext, exportBackupJson(), title, "delete")
    }

    /** Backup otomatis untuk mutasi di luar task (mis. kategori diubah). */
    fun triggerBackup(action: String, title: String) {
        BackupManager.triggerAutoBackup(appContext, exportBackupJson(), title, action)
    }

    /**
     * JSON cadangan lengkap: semua task, kategori, dan pengaturan
     * (ciro_task_settings + tema/aksi geser dari ciro_task_db).
     * Kunci status/log backup sendiri tidak ikut diekspor.
     */
    fun exportBackupJson(): String {
        val settings = JSONObject()
        fun putAll(map: Map<String, *>) {
            map.forEach { (key, value) ->
                if (key == BackupManager.PREF_LAST || key == BackupManager.PREF_LOG) return@forEach
                when (value) {
                    is Boolean, is Int, is Long, is Float, is String -> settings.put(key, value)
                    is Set<*> -> settings.put(key, JSONArray(value.map { it.toString() }))
                }
            }
        }
        putAll(appContext.getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE).all)
        putAll(prefs.all.filterKeys { it in setOf("theme_mode", "swipe_right", "swipe_left") })
        return JSONObject().apply {
            put("app", "CiroTask")
            put("version", 1)
            put("exportedAtMillis", System.currentTimeMillis())
            put("tasks", JSONArray().apply { getTasks().forEach { put(it.toJson()) } })
            put("categories", JSONArray().apply {
                getCategories().forEach { c ->
                    put(JSONObject().apply { put("code", c.code); put("name", c.name) })
                }
            })
            put("settings", settings)
        }.toString(2)
    }
}

// helper kategori: hapus kategori, task-nya pindah ke DEF
fun TaskRepository.deleteCategory(code: String) {
    if (code == "DEF") return
    saveCategories(getCategories().filterNot { it.code == code })
    saveTasks(getTasks().map { if (it.categoryCode == code) it.copy(categoryCode = "DEF") else it })
    triggerBackup("edit", "Kategori $code")
}
