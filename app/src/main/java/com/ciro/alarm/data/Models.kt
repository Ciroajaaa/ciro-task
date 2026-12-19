package com.ciro.alarm.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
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
    val name: String,
    // Satu warna tersimpan dipakai semua layar. AUTO = app memilih warna
    // bebas (tidak sama dengan kategori lain), MANUAL = pilihan user.
    val colorHex: String = "",
    val colorMode: String = COLOR_AUTO
) {
    companion object {
        const val COLOR_AUTO = "AUTO"
        const val COLOR_MANUAL = "MANUAL"

        // Urutan palet manual persis mockup.
        val MANUAL_PALETTE = listOf(
            "#33FF66", "#FFB000", "#00D4FF", "#FF5555", "#B967FF",
            "#FF8C42", "#4DD0A6", "#E8E84A", "#EC407A", "#5C6BC0"
        )

        // Urutan auto: cyan/amber/ungu dulu supaya kategori lama seperti
        // PRI/COD/MAM bermigrasi ke cyan/amber/ungu (bukan nabrak/pink).
        val AUTO_PALETTE = listOf(
            "#00D4FF", "#FFB000", "#B967FF", "#FF5555", "#FF8C42",
            "#4DD0A6", "#E8E84A", "#EC407A", "#5C6BC0", "#33FF66"
        )

        val KNOWN_COLORS = mapOf(
            "DEF" to "#00D4FF", "FAM" to "#FFB000", "EDU" to "#FF5555",
            "PET" to "#33FF66", "MED" to "#B967FF"
        )

        /** "#rrggbb"/"rrggbb" -> "#RRGGBB"; tidak valid -> "". */
        fun normalizeHex(raw: String?): String {
            val v = raw?.trim()?.uppercase().orEmpty()
            val hex = if (v.startsWith("#")) v else "#$v"
            return if (Regex("^#[0-9A-F]{6}$").matches(hex)) hex else ""
        }
    }
}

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
    val repeatSkipWeekend: Boolean = false,
    val repeatMonthMode: String = "DATE", // DATE | WEEK | WORKDAY
    val repeatMonthDay: Int = 0, // 0 = ikut tanggal task, -1 = hari terakhir, 1..31
    val repeatWeekOrdinal: Int = 1, // 1..5 (Pertama..Kelima)
    val repeatWeekDay: Int = Calendar.MONDAY,
    val repeatWorkdayLast: Boolean = false,
    val repeatYearMonth: Int = -1, // 0..11, -1 = ikut tanggal task
    val repeatYearMode: String = "DATE", // DATE | WEEK
    val repeatSelectedDates: List<Long> = emptyList(), // awal hari, untuk SELECTED_DATE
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
        put("repeatSkipWeekend", repeatSkipWeekend)
        put("repeatMonthMode", repeatMonthMode)
        put("repeatMonthDay", repeatMonthDay)
        put("repeatWeekOrdinal", repeatWeekOrdinal)
        put("repeatWeekDay", repeatWeekDay)
        put("repeatWorkdayLast", repeatWorkdayLast)
        put("repeatYearMonth", repeatYearMonth)
        put("repeatYearMode", repeatYearMode)
        put("repeatSelectedDates", JSONArray(repeatSelectedDates))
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

    // ---------- Mesin pengulangan kustom ala TickTick ----------
    private fun dayCal(ms: Long): Calendar = Calendar.getInstance().apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    private fun skipWeekend(c: Calendar): Calendar {
        if (!repeatSkipWeekend) return c
        while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
            c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) c.add(Calendar.DAY_OF_YEAR, 1)
        return c
    }
    private fun monthDate(year: Int, month: Int, dayWanted: Int): Calendar {
        val c = dayCal(dateMillis)
        c.set(Calendar.YEAR, year); c.set(Calendar.MONTH, month); c.set(Calendar.DAY_OF_MONTH, 1)
        val max = c.getActualMaximum(Calendar.DAY_OF_MONTH)
        c.set(Calendar.DAY_OF_MONTH, if (dayWanted == -1) max else minOf(dayWanted, max))
        return c
    }
    private fun ordinalWeekday(year: Int, month: Int): Calendar? {
        val c = dayCal(dateMillis)
        c.set(Calendar.YEAR, year); c.set(Calendar.MONTH, month); c.set(Calendar.DAY_OF_MONTH, 1)
        while (c.get(Calendar.DAY_OF_WEEK) != repeatWeekDay) c.add(Calendar.DAY_OF_YEAR, 1)
        c.add(Calendar.DAY_OF_YEAR, (repeatWeekOrdinal - 1) * 7)
        return if (c.get(Calendar.MONTH) == month) c else null
    }
    private fun workdayOfMonth(year: Int, month: Int): Calendar {
        val c = dayCal(dateMillis)
        c.set(Calendar.YEAR, year); c.set(Calendar.MONTH, month)
        if (repeatWorkdayLast) {
            c.set(Calendar.DAY_OF_MONTH, c.getActualMaximum(Calendar.DAY_OF_MONTH))
            while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
                c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) c.add(Calendar.DAY_OF_YEAR, -1)
        } else {
            c.set(Calendar.DAY_OF_MONTH, 1)
            while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
                c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return c
    }

    /** Tanggal pengulangan berikutnya (awal hari), null = seri selesai. */
    fun nextRepeatMillis(now: Long = System.currentTimeMillis()): Long? {
        if (dateMillis <= 0) return null
        val due = dayCal(dateMillis)
        val n = repeatInterval.coerceAtLeast(1)
        return when (repeatBasis) {
            RepeatBasis.SELECTED_DATE ->
                repeatSelectedDates.map { dayCal(it).timeInMillis }
                    .filter { it > due.timeInMillis }.minOrNull()
            RepeatBasis.COMPLETION_DATE -> {
                if (repeatUnit == RepeatUnit.NONE) return null
                val c = dayCal(now)
                when (repeatUnit) {
                    RepeatUnit.DAY -> c.add(Calendar.DAY_OF_YEAR, n)
                    RepeatUnit.WEEK -> c.add(Calendar.DAY_OF_YEAR, n * 7)
                    RepeatUnit.MONTH -> {
                        val d = c.get(Calendar.DAY_OF_MONTH)
                        c.set(Calendar.DAY_OF_MONTH, 1); c.add(Calendar.MONTH, n)
                        c.set(Calendar.DAY_OF_MONTH, minOf(d, c.getActualMaximum(Calendar.DAY_OF_MONTH)))
                    }
                    else -> c.add(Calendar.YEAR, n)
                }
                skipWeekend(c).timeInMillis
            }
            RepeatBasis.DUE_DATE -> when (repeatUnit) {
                RepeatUnit.NONE -> null
                RepeatUnit.DAY -> {
                    val c = due.clone() as Calendar
                    if (repeatDays.isNotEmpty()) {
                        do c.add(Calendar.DAY_OF_YEAR, 1)
                        while (c.get(Calendar.DAY_OF_WEEK) !in repeatDays)
                        c.timeInMillis
                    } else {
                        c.add(Calendar.DAY_OF_YEAR, n)
                        skipWeekend(c).timeInMillis
                    }
                }
                RepeatUnit.WEEK -> {
                    if (repeatDays.isEmpty()) {
                        val c = due.clone() as Calendar
                        c.add(Calendar.DAY_OF_YEAR, n * 7); c.timeInMillis
                    } else {
                        val mondayDue = (due.clone() as Calendar).apply {
                            while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) add(Calendar.DAY_OF_YEAR, -1)
                        }
                        val c = due.clone() as Calendar
                        while (true) {
                            c.add(Calendar.DAY_OF_YEAR, 1)
                            if (c.get(Calendar.DAY_OF_WEEK) !in repeatDays) continue
                            val mondayC = (c.clone() as Calendar).apply {
                                while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) add(Calendar.DAY_OF_YEAR, -1)
                            }
                            val weeks = ((mondayC.timeInMillis - mondayDue.timeInMillis) / (7L * 86400000L)).toInt()
                            if (weeks % n == 0) break
                        }
                        c.timeInMillis
                    }
                }
                RepeatUnit.MONTH -> {
                    var y = due.get(Calendar.YEAR); var m = due.get(Calendar.MONTH)
                    var result: Calendar? = null
                    while (result == null) {
                        m += n; y += m / 12; m %= 12
                        result = when (repeatMonthMode) {
                            "WEEK" -> ordinalWeekday(y, m)
                            "WORKDAY" -> workdayOfMonth(y, m)
                            else -> skipWeekend(monthDate(y, m,
                                if (repeatMonthDay == 0) due.get(Calendar.DAY_OF_MONTH) else repeatMonthDay))
                        }
                    }
                    result.timeInMillis
                }
                RepeatUnit.YEAR -> {
                    var y = due.get(Calendar.YEAR)
                    val m = if (repeatYearMonth in 0..11) repeatYearMonth else due.get(Calendar.MONTH)
                    var result: Calendar? = null
                    while (result == null) {
                        y += n
                        result = if (repeatYearMode == "WEEK") ordinalWeekday(y, m)
                            else monthDate(y, m,
                                if (repeatMonthDay == 0) due.get(Calendar.DAY_OF_MONTH) else repeatMonthDay)
                    }
                    result.timeInMillis
                }
            }
        }
    }

    /** Punya pengulangan aktif (preset maupun kustom). */
    fun isRecurring(): Boolean =
        repeatBasis == RepeatBasis.SELECTED_DATE || repeatUnit != RepeatUnit.NONE

    /**
     * Semua kejadian (awal hari) di rentang [fromDay, toDay] buat Kalender
     * ala TickTick: kejadian saat ini + berikutnya tampil semua (harian
     * bertitik tiap tanggal, mingguan/bulanan/tahunan/hari kerja/kustom
     * jatuh tempo ikut polanya, tanggal tertentu semua tanggal terpilih
     * yang belum lewat dari kejadian saat ini). Kustom tanggal selesai
     * hanya kejadian saat ini — berikutnya baru ketahuan setelah dicentang.
     * Task selesai/SKIP/tanpa pengulangan hanya tanggalnya sendiri.
     */
    fun occurrencesBetween(fromDay: Long, toDay: Long): List<Long> {
        if (dateMillis <= 0) return emptyList()
        val start = dayCal(dateMillis).timeInMillis
        val from = dayCal(fromDay).timeInMillis
        val to = dayCal(toDay).timeInMillis
        if (isDone || wontDo || !isRecurring() ||
            repeatBasis == RepeatBasis.COMPLETION_DATE)
            return if (start in from..to) listOf(start) else emptyList()
        if (repeatBasis == RepeatBasis.SELECTED_DATE)
            return repeatSelectedDates.map { dayCal(it).timeInMillis }
                .filter { it >= start && it in from..to }.distinct().sorted()
        val out = mutableListOf<Long>()
        var cur = start
        var guard = 0
        while (cur <= to && guard++ < 500) {
            if (cur >= from) out.add(cur)
            val next = copy(dateMillis = cur).nextRepeatMillis() ?: break
            if (next <= cur) break
            cur = next
        }
        return out
    }

    /**
     * Centang selesai ala TickTick: kejadian ini masuk Selesai sebagai
     * salinan tanpa pengulangan, seri aslinya maju ke tanggal berikutnya.
     * Tanpa pengulangan berikutnya = cukup satu task selesai.
     */
    fun completeOccurrence(now: Long = System.currentTimeMillis()): List<TaskItem> {
        val next = if (repeatUnit == RepeatUnit.NONE &&
            repeatBasis != RepeatBasis.SELECTED_DATE) null else nextRepeatMillis(now)
        if (next == null) return listOf(copy(isDone = true, completedAtMillis = now, snoozeUntilMillis = 0L))
        val doneCopy = copy(
            id = UUID.randomUUID().toString(), isDone = true, completedAtMillis = now,
            repeatUnit = RepeatUnit.NONE, repeatSelectedDates = emptyList(), snoozeUntilMillis = 0L
        )
        val advanced = copy(
            dateMillis = next, isDone = false, completedAtMillis = 0L, snoozeUntilMillis = 0L,
            subtasks = subtasks.map { it.copy(isDone = false) }
        )
        return listOf(doneCopy, advanced)
    }

    fun repeatLabel(): String {
        val dayNames = mapOf(Calendar.MONDAY to "Sen", Calendar.TUESDAY to "Sel",
            Calendar.WEDNESDAY to "Rab", Calendar.THURSDAY to "Kam", Calendar.FRIDAY to "Jum",
            Calendar.SATURDAY to "Sab", Calendar.SUNDAY to "Min")
        val ordinals = listOf("", "Pertama", "Kedua", "Ketiga", "Keempat", "Kelima")
        val months = listOf("Januari","Februari","Maret","April","Mei","Juni","Juli",
            "Agustus","September","Oktober","November","Desember")
        val unit = when (repeatUnit) {
            RepeatUnit.DAY -> "hari"; RepeatUnit.WEEK -> "minggu"
            RepeatUnit.MONTH -> "bulan"; RepeatUnit.YEAR -> "tahun"; RepeatUnit.NONE -> ""
        }
        if (repeatBasis == RepeatBasis.SELECTED_DATE)
            return "tanggal tertentu (${repeatSelectedDates.size} tanggal)"
        if (repeatUnit == RepeatUnit.NONE) return ""
        val base = "tiap $repeatInterval $unit"
        val extra = when {
            repeatBasis == RepeatBasis.COMPLETION_DATE ->
                " setelah selesai" + if (repeatSkipWeekend) " · lewati akhir pekan" else ""
            repeatUnit == RepeatUnit.DAY && repeatDays.isNotEmpty() ->
                " · " + repeatDays.sorted().joinToString(",") { dayNames[it] ?: "" }
            repeatUnit == RepeatUnit.DAY && repeatSkipWeekend -> " · lewati akhir pekan"
            repeatUnit == RepeatUnit.WEEK && repeatDays.isNotEmpty() ->
                " pada " + repeatDays.sorted().joinToString(",") { dayNames[it] ?: "" }
            repeatUnit == RepeatUnit.MONTH && repeatMonthMode == "WEEK" ->
                " pada ${ordinals[repeatWeekOrdinal]} ${dayNames[repeatWeekDay]}"
            repeatUnit == RepeatUnit.MONTH && repeatMonthMode == "WORKDAY" ->
                if (repeatWorkdayLast) " pada hari kerja terakhir" else " pada hari kerja pertama"
            repeatUnit == RepeatUnit.MONTH ->
                (if (repeatMonthDay == -1) " pada hari terakhir"
                 else if (repeatMonthDay > 0) " pada tanggal $repeatMonthDay" else "") +
                if (repeatSkipWeekend) " · lewati akhir pekan" else ""
            repeatUnit == RepeatUnit.YEAR && repeatYearMode == "WEEK" ->
                " pada ${ordinals[repeatWeekOrdinal]} ${dayNames[repeatWeekDay]} dari " +
                    months.getOrElse(if (repeatYearMonth in 0..11) repeatYearMonth else 0) { "" }
            repeatUnit == RepeatUnit.YEAR && repeatMonthDay > 0 ->
                " pada $repeatMonthDay " +
                    months.getOrElse(if (repeatYearMonth in 0..11) repeatYearMonth else 0) { "" }
            else -> ""
        }
        return base + extra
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
            val selArr = obj.optJSONArray("repeatSelectedDates") ?: JSONArray()
            val selDates = (0 until selArr.length()).map { selArr.getLong(it) }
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
                repeatSkipWeekend = obj.optBoolean("repeatSkipWeekend", false),
                repeatMonthMode = obj.optString("repeatMonthMode", "DATE"),
                repeatMonthDay = obj.optInt("repeatMonthDay", 0),
                repeatWeekOrdinal = obj.optInt("repeatWeekOrdinal", 1).coerceIn(1, 5),
                repeatWeekDay = obj.optInt("repeatWeekDay", Calendar.MONDAY),
                repeatWorkdayLast = obj.optBoolean("repeatWorkdayLast", false),
                repeatYearMonth = obj.optInt("repeatYearMonth", -1),
                repeatYearMode = obj.optString("repeatYearMode", "DATE"),
                repeatSelectedDates = selDates,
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
