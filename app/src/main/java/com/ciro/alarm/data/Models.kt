package com.ciro.alarm.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class TerminalThemeMode {
    DARK_GREEN,
    DARK_AMBER,
    LIGHT
}

enum class RepeatBasis {
    DUE_DATE,
    COMPLETION_DATE,
    SELECTED_DATE
}

enum class RepeatUnit {
    NONE,
    DAY,
    WEEK,
    MONTH,
    YEAR
}

data class SubTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val isDone: Boolean = false
)

data class Category(
    val code: String,
    val name: String
)

data class TaskItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val categoryCode: String = "DEF",
    val tags: List<String> = emptyList(), // tagar bebas, terpisah dari kategori; tanpa '#', mis. ["mama","belanja"]
    val dateMillis: Long = System.currentTimeMillis(),
    val durationMinutes: Int = 0,
    val timeHour: Int = -1,
    val timeMinute: Int = -1,
    val reminderEnabled: Boolean = false,
    val constantReminder: Boolean = false,
    val repeatUnit: RepeatUnit = RepeatUnit.NONE,
    val repeatInterval: Int = 1,
    val repeatBasis: RepeatBasis = RepeatBasis.DUE_DATE,
    val repeatDays: List<Int> = emptyList(), // Calendar.MONDAY..SUNDAY
    val notes: String = "",
    val subtasks: List<SubTask> = emptyList(),
    val priority: Int = 0, // 0 tanpa, 1 rendah, 2 sedang, 3 tinggi
    val quadrant: Int = 0, // Matriks Eisenhower: 0 otomatis, 1..4 kuadran I..IV
    val pinned: Boolean = false,
    val wontDo: Boolean = false,
    val reminderMinutes: Int = -1, // -1 tidak ada, 0 tepat waktu, >0 menit sebelum
    val isDone: Boolean = false,
    val snoozeUntilMillis: Long = 0L, // >0 & mendatang = alarm ditunda s/d waktu ini
    val completedAtMillis: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("categoryCode", categoryCode)
        put("tags", JSONArray(tags))
        put("dateMillis", dateMillis)
        put("durationMinutes", durationMinutes)
        put("timeHour", timeHour)
        put("timeMinute", timeMinute)
        put("reminderEnabled", reminderEnabled)
        put("constantReminder", constantReminder)
        put("repeatUnit", repeatUnit.name)
        put("repeatInterval", repeatInterval)
        put("repeatBasis", repeatBasis.name)
        put("repeatDays", JSONArray(repeatDays))
        put("notes", notes)
        put("subtasks", JSONArray().apply {
            subtasks.forEach { st ->
                put(JSONObject().apply {
                    put("id", st.id)
                    put("title", st.title)
                    put("isDone", st.isDone)
                })
            }
        })
        put("priority", priority)
        put("quadrant", quadrant)
        put("pinned", pinned)
        put("wontDo", wontDo)
        put("reminderMinutes", reminderMinutes)
        put("isDone", isDone)
        put("snoozeUntilMillis", snoozeUntilMillis)
        put("completedAtMillis", completedAtMillis)
        put("createdAtMillis", createdAtMillis)
    }

    companion object {
        /** Bersihkan daftar tag: buang '#' di depan, trim, buang kosong & dobel. */
        fun normalizeTags(raw: List<String>): List<String> {
            val seen = mutableSetOf<String>()
            return raw.map { it.trim().trimStart('#').trim() }
                .filter { it.isNotEmpty() && seen.add(it.lowercase()) }
        }

        /** Parse input form: pisah koma/spasi, '#' di depan dibersihkan. */
        fun parseTags(raw: String): List<String> =
            normalizeTags(raw.split(Regex("[,\\s]+")))

        fun fromJson(obj: JSONObject): TaskItem {
            val daysArr = obj.optJSONArray("repeatDays") ?: JSONArray()
            val days = (0 until daysArr.length()).map { daysArr.getInt(it) }
            val subArr = obj.optJSONArray("subtasks") ?: JSONArray()
            val subs = (0 until subArr.length()).map {
                val s = subArr.getJSONObject(it)
                SubTask(s.getString("id"), s.getString("title"), s.optBoolean("isDone", false))
            }
            // tags: array (backup sekarang) atau string "mama, belanja" /
            // "#mama #belanja" (backup lama/mockup); tidak ada = kosong.
            val tags = when (val rawTags = obj.opt("tags")) {
                is JSONArray -> normalizeTags(
                    (0 until rawTags.length()).map { rawTags.optString(it) }
                )
                is String -> parseTags(rawTags)
                else -> emptyList()
            }
            return TaskItem(
                id = obj.getString("id"),
                title = obj.getString("title"),
                categoryCode = obj.optString("categoryCode", "DEF"),
                tags = tags,
                dateMillis = obj.optLong("dateMillis", System.currentTimeMillis()),
                durationMinutes = obj.optInt("durationMinutes", 0),
                timeHour = obj.optInt("timeHour", -1),
                timeMinute = obj.optInt("timeMinute", -1),
                reminderEnabled = obj.optBoolean("reminderEnabled", false),
                constantReminder = obj.optBoolean("constantReminder", false),
                repeatUnit = RepeatUnit.valueOf(obj.optString("repeatUnit", RepeatUnit.NONE.name)),
                repeatInterval = obj.optInt("repeatInterval", 1),
                repeatBasis = RepeatBasis.valueOf(obj.optString("repeatBasis", RepeatBasis.DUE_DATE.name)),
                repeatDays = days,
                notes = obj.optString("notes", ""),
                subtasks = subs,
                priority = obj.optInt("priority", 0),
                quadrant = obj.optInt("quadrant", 0).coerceIn(0, 4),
                pinned = obj.optBoolean("pinned", false),
                wontDo = obj.optBoolean("wontDo", false),
                reminderMinutes = obj.optInt("reminderMinutes", -1),
                isDone = obj.optBoolean("isDone", false),
                snoozeUntilMillis = obj.optLong("snoozeUntilMillis", 0L),
                completedAtMillis = obj.optLong("completedAtMillis", 0L),
                createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
            )
        }
    }
}
