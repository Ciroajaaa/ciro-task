package com.ciro.alarm.data

import android.content.Context
import android.graphics.Color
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
            val defaults = normalizeCategories(listOf(
                Category("DEF", "Default"),
                Category("FAM", "Keluarga"),
                Category("EDU", "Belajar"),
                Category("PET", "Peliharaan"),
                Category("MED", "Kesehatan")
            ))
            saveCategories(defaults)
            return defaults
        }
        val arr = JSONArray(raw)
        val parsed = (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Category(
                o.getString("code"), o.getString("name"),
                Category.normalizeHex(o.optString("colorHex", "")),
                o.optString("colorMode", Category.COLOR_AUTO)
            )
        }
        // Migrasi data lama (belum punya warna) + betulkan auto yang
        // nabrak: hasil normalisasi disimpan supaya warnanya tetap,
        // tidak berubah hanya karena urutan kategori berubah.
        val normalized = normalizeCategories(parsed)
        if (normalized != parsed) saveCategories(normalized)
        return normalized
    }

    /**
     * Satu-satunya aturan warna kategori:
     * - MANUAL valid dipertahankan apa adanya (boleh sama, user yang pilih).
     * - AUTO valid yang belum dipakai dipertahankan (stabil).
     * - AUTO kosong/nabrak manual/auto lain diganti warna bebas pertama.
     */
    fun normalizeCategories(categories: List<Category>): List<Category> {
        val used = categories
            .filter {
                it.colorMode.equals(Category.COLOR_MANUAL, true) &&
                    Category.normalizeHex(it.colorHex).isNotEmpty()
            }
            .map { Category.normalizeHex(it.colorHex) }
            .toMutableSet()
        return categories.map { c ->
            val manual = c.colorMode.equals(Category.COLOR_MANUAL, true)
            val hex = Category.normalizeHex(c.colorHex)
            if (manual && hex.isNotEmpty()) {
                c.copy(colorHex = hex, colorMode = Category.COLOR_MANUAL)
            } else {
                val picked = when {
                    hex.isNotEmpty() && hex !in used -> hex
                    Category.KNOWN_COLORS[c.code]?.takeIf { it !in used } != null ->
                        Category.KNOWN_COLORS.getValue(c.code)
                    else -> Category.AUTO_PALETTE.firstOrNull { it !in used }
                        ?: generatedColor(used)
                }
                used.add(picked)
                c.copy(colorHex = picked, colorMode = Category.COLOR_AUTO)
            }
        }
    }

    private fun generatedColor(used: Set<String>): String {
        // Palet habis (>10 kategori): warna HSV sudut emas, tetap unik.
        var i = 0
        while (true) {
            val hue = (i * 137.508f) % 360f
            val color = Color.HSVToColor(floatArrayOf(hue, 0.72f, 1f))
            val hex = String.format("#%06X", color and 0xFFFFFF)
            if (hex !in used) return hex
            i++
        }
    }

    /** Warna bebas untuk kategori [excludeCode] (buat dialog AUTO). */
    fun freeCategoryColors(excludeCode: String?): List<String> {
        val used = getCategories()
            .filter { it.code != excludeCode }
            .map { Category.normalizeHex(it.colorHex) }
            .toSet()
        val free = Category.AUTO_PALETTE.filter { it !in used }
        return free.ifEmpty { listOf(generatedColor(used)) }
    }

    fun nextAutoCategoryColor(excludeCode: String?): String =
        freeCategoryColors(excludeCode).first()

    fun saveCategories(categories: List<Category>) {
        val arr = JSONArray()
        normalizeCategories(categories).forEach { c ->
            arr.put(JSONObject().apply {
                put("code", c.code)
                put("name", c.name)
                put("colorHex", c.colorHex)
                put("colorMode", c.colorMode)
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
            tags = listOf("contoh"),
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


    /** Hasil parse file backup, belum diterapkan (menunggu konfirmasi user). */
    data class ParsedBackup(
        val tasks: List<TaskItem>,
        val categories: List<Category>?, // null = file tidak membawa kategori
        val settings: JSONObject?,       // null = file tidak membawa pengaturan
        val exportedAtMillis: Long
    ) {
        val doneCount: Int get() = tasks.count { it.isDone }
        val notDoneCount: Int get() = tasks.size - doneCount
    }

    /**
     * Parse file backup format [exportBackupJson]
     * ({app, version, exportedAtMillis, tasks[], categories[], settings{}}).
     * Array task polos juga diterima (restore task saja).
     * Melempar IllegalArgumentException dengan pesan siap tampil kalau
     * file bukan backup CiroTask yang valid — tidak ada data yang diubah.
     */
    fun parseBackupJson(raw: String): ParsedBackup {
        val text = raw.trim().trim('\uFEFF')
        if (text.isEmpty()) throw IllegalArgumentException("file kosong")
        try {
            if (text.startsWith("[")) {
                return ParsedBackup(parseTasks(JSONArray(text)), null, null, 0L)
            }
            val root = JSONObject(text)
            val app = root.optString("app", "")
            if (app.isNotEmpty() && !app.equals("CiroTask", ignoreCase = true))
                throw IllegalArgumentException("ini backup $app, bukan CiroTask")
            val tasksArr = root.optJSONArray("tasks")
                ?: throw IllegalArgumentException("tidak ada daftar task di file ini")
            val categories = root.optJSONArray("categories")?.let { arr ->
                (0 until arr.length()).mapNotNull {
                    val o = arr.optJSONObject(it) ?: return@mapNotNull null
                    val code = o.optString("code").trim()
                    if (code.isEmpty()) null
                    else Category(
                        code, o.optString("name", code).ifBlank { code },
                        Category.normalizeHex(o.optString("colorHex", "")),
                        o.optString("colorMode", Category.COLOR_AUTO)
                    )
                }.distinctBy { it.code }
            }?.takeIf { it.isNotEmpty() }
            return ParsedBackup(
                tasks = parseTasks(tasksArr),
                categories = categories,
                settings = root.optJSONObject("settings"),
                exportedAtMillis = root.optLong("exportedAtMillis", 0L)
            )
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("format file tidak dikenal (${e.message ?: "bukan JSON backup"})")
        }
    }

    private fun parseTasks(arr: JSONArray): List<TaskItem> =
        (0 until arr.length()).map {
            val o = arr.optJSONObject(it)
                ?: throw IllegalArgumentException("task ke-${it + 1} rusak")
            try {
                TaskItem.fromJson(o)
            } catch (e: Exception) {
                throw IllegalArgumentException("task ke-${it + 1} rusak (${e.message ?: "field hilang"})")
            }
        }.distinctBy { it.id }

    /**
     * Terapkan restore: task, kategori, dan pengaturan sekarang DITIMPA
     * isi file backup. Status/log backup lokal dipertahankan (file backup
     * memang tidak membawanya). Alarm dijadwal ulang oleh pemanggil.
     */
    fun applyRestore(backup: ParsedBackup) {
        // Kategori: pakai dari file; pastikan DEF selalu ada dan semua
        // categoryCode task punya kategorinya (kalau tidak, tambahkan).
        val cats = (backup.categories ?: getCategories()).toMutableList()
        if (cats.none { it.code == "DEF" }) cats.add(0, Category("DEF", "Default"))
        backup.tasks.map { it.categoryCode }.distinct()
            .filter { code -> cats.none { it.code == code } }
            .forEach { cats.add(Category(it, it)) }
        saveCategories(cats)
        saveTasks(backup.tasks)
        // Cegah seed contoh muncul lagi kalau hasil restore <= 3 task.
        prefs.edit().putInt("seed_version", 2).apply()

        val settings = backup.settings ?: return
        val settingsPrefs =
            appContext.getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE)
        val keepLast = settingsPrefs.getString(BackupManager.PREF_LAST, null)
        val keepLog = settingsPrefs.getString(BackupManager.PREF_LOG, null)
        val keepRestore = settingsPrefs.getString(BackupManager.PREF_RESTORE_LAST, null)
        val editor = settingsPrefs.edit().clear()
        val dbEditor = prefs.edit()
        settings.keys().forEach { key ->
            if (key == BackupManager.PREF_LAST || key == BackupManager.PREF_LOG ||
                key == BackupManager.PREF_RESTORE_LAST) return@forEach
            // Tema + aksi geser lama tinggal di ciro_task_db, sisanya settings.
            val target = if (key in setOf("theme_mode", "swipe_right", "swipe_left"))
                dbEditor else editor
            when (val v = settings.get(key)) {
                is Boolean -> target.putBoolean(key, v)
                is Int -> target.putInt(key, v)
                is Long -> target.putLong(key, v)
                is Double -> target.putFloat(key, v.toFloat())
                is String -> target.putString(key, v)
                is JSONArray -> target.putStringSet(
                    key, (0 until v.length()).map { v.optString(it) }.toSet()
                )
                // JSONObject / null: bukan tipe SharedPreferences, lewati.
            }
        }
        if (keepLast != null) editor.putString(BackupManager.PREF_LAST, keepLast)
        if (keepLog != null) editor.putString(BackupManager.PREF_LOG, keepLog)
        if (keepRestore != null) editor.putString(BackupManager.PREF_RESTORE_LAST, keepRestore)
        editor.apply()
        dbEditor.apply()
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
                if (key == BackupManager.PREF_LAST || key == BackupManager.PREF_LOG ||
                    key == BackupManager.PREF_RESTORE_LAST) return@forEach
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
                    put(JSONObject().apply {
                    put("code", c.code); put("name", c.name)
                    put("colorHex", c.colorHex); put("colorMode", c.colorMode)
                })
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
