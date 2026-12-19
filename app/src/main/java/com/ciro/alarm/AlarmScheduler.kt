package com.ciro.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import java.util.Calendar

/**
 * Penjadwal alarm memakai pola mesin alarm asli (cadangan
 * Ciroajaaa/ciro-task 6772952, sama seperti BootReceiver asli):
 * satu alarm terdekat saja, disimpan di SharedPreferences
 * "ciro_alarm" kunci "next_alarm", PendingIntent broadcast
 * requestCode 1001 ke AlarmReceiver, showPi requestCode 1002 ke
 * MainActivity, dipasang dengan am.setAlarmClock(AlarmClockInfo).
 * Setiap simpan/hapus/selesai menghitung ulang alarm terdekat.
 */
object AlarmScheduler {

    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_TEST = "is_test_alarm"
    const val TEST_TASK_ID = "__test_alarm__"
    const val PREF_NEXT_TASK_ID = "next_alarm_task_id"
    // Bunyi kedua tepat waktu: hanya ada kalau pengingat SEBELUM
    // (reminderMinutes > 0) dijawab OKE, bukan SELESAI. Isi set
    // "taskId|dueMillis" biar beberapa task bisa antre sekaligus;
    // tetap satu next_alarm 1001/1002 yang dipasang, yang terdekat.
    const val PREF_SECOND_RINGS = "second_rings"

    /** Intent broadcast alarm yang membawa id task pemicunya. */
    fun receiverIntent(context: Context, taskId: String?): Intent =
        Intent(context, AlarmReceiver::class.java).apply {
            if (taskId != null) putExtra(EXTRA_TASK_ID, taskId)
            if (taskId == TEST_TASK_ID) putExtra(EXTRA_TEST, true)
        }

    /** Waktu jatuh tempo task: tanggal dateMillis + jam timeHour:timeMinute. */
    fun dueMillis(task: TaskItem): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = task.dateMillis }
        if (task.timeHour >= 0) {
            cal.set(Calendar.HOUR_OF_DAY, task.timeHour)
            cal.set(Calendar.MINUTE, task.timeMinute.coerceAtLeast(0))
        }
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun readSecondRings(context: Context): MutableMap<String, Long> {
        val raw = context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .getStringSet(PREF_SECOND_RINGS, emptySet()) ?: emptySet()
        val out = mutableMapOf<String, Long>()
        raw.forEach { e ->
            val at = e.substringAfterLast('|', "").toLongOrNull()
            val id = e.substringBeforeLast('|', "")
            if (id.isNotEmpty() && at != null) out[id] = at
        }
        return out
    }

    private fun writeSecondRings(context: Context, rings: Map<String, Long>) {
        context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE).edit()
            .putStringSet(PREF_SECOND_RINGS, rings.map { "${it.key}|${it.value}" }.toSet())
            .apply()
    }

    /** Buang bunyi kedua task ini (selesai / tunda / sudah bunyi). */
    fun clearSecondRing(context: Context, taskId: String) {
        val rings = readSecondRings(context)
        if (rings.remove(taskId) != null) writeSecondRings(context, rings)
    }

    /**
     * Jawaban OKE di notif/popup: diamkan bunyi, task tetap jalan.
     * Kalau yang bunyi pengingat sebelum (reminderMinutes > 0) dan
     * jam task-nya belum tiba, catat bunyi kedua tepat di jam task.
     * Pengingat tepat waktu (0) tidak dicatat: cukup bunyi 1x.
     * SELESAI tidak lewat sini (task tuntas, cukup 1x juga).
     */
    fun acknowledgeOke(context: Context, task: TaskItem?) {
        if (task != null) {
            val now = System.currentTimeMillis()
            val due = if (task.dateMillis > 0L) dueMillis(task) else 0L
            val early = !task.isDone && !task.wontDo && due > now &&
                task.reminderMinutes > 0 &&
                (task.reminderEnabled || task.constantReminder)
            val rings = readSecondRings(context)
            if (early) rings[task.id] = due else rings.remove(task.id)
            writeSecondRings(context, rings)
        }
        // Pasang yang terdekat: bunyi kedua ini, atau alarm task lain
        // yang lebih dulu. Pola asli 1001/1002 tidak berubah.
        rescheduleNearest(context)
    }

    /** Trigger pengingat task, atau null kalau tidak perlu / sudah lewat. */
    fun triggerMillis(task: TaskItem, now: Long = System.currentTimeMillis()): Long? {
        if (task.isDone || task.wontDo) return null
        if (task.dateMillis <= 0L) return null // tanpa tanggal: tidak ada alarm
        if (!task.reminderEnabled && !task.constantReminder) return null
        val beforeMin = if (task.reminderMinutes >= 0) task.reminderMinutes else 0
        val trigger = dueMillis(task) - beforeMin * 60_000L
        return if (trigger > now) trigger else null
    }

    /**
     * Hitung ulang alarm terdekat dari semua task tersimpan, tulis ke
     * next_alarm, dan pasang persis pola asli. Kalau tidak ada task
     * pengingat mendatang, next_alarm dikosongkan dan alarm dibatalkan.
     * [excludeId] untuk task yang sedang dihapus (belum terhapus dari repo).
     * [include] untuk task yang baru disimpan (jaga-jaga belum terbaca repo).
     */
    fun rescheduleNearest(context: Context, excludeId: String? = null, include: TaskItem? = null) {
        val repo = TaskRepository(context)
        val now = System.currentTimeMillis()
        // Bersihkan tunda yang sudah lewat / task-nya selesai: label
        // "tunda hingga" hanya untuk snooze yang masih mendatang.
        val stored = repo.getTasks()
        val pruned = stored.map { t ->
            if (t.snoozeUntilMillis in 1..now || (t.snoozeUntilMillis > 0 && (t.isDone || t.wontDo)))
                t.copy(snoozeUntilMillis = 0L) else t
        }
        if (pruned != stored) repo.saveTasks(pruned)
        val tasks = pruned
            .filter { it.id != excludeId }
            .toMutableList()
        if (include != null && include.id != excludeId) {
            tasks.removeAll { it.id == include.id }
            tasks.add(include)
        }
        // Bunyi kedua (hasil OKE di pengingat sebelum) ikut jadi
        // kandidat, biar hitung ulang (mis. app dibuka) tidak
        // menimpanya. Entri gugur kalau task-nya selesai/dihapus,
        // jamnya diubah, pengingatnya bukan lagi sebelum, atau
        // waktunya sudah lewat.
        val rings = readSecondRings(context)
        val validRings = rings.filter { (id, at) ->
            val t = tasks.firstOrNull { it.id == id }
            t != null && at > now && !t.isDone && !t.wontDo &&
                t.reminderMinutes > 0 && dueMillis(t) == at
        }
        if (validRings != rings) writeSecondRings(context, validRings)
        // Snooze mendatang ikut jadi kandidat trigger, biar hitung ulang
        // (mis. app dibuka) tidak menimpa alarm tunda yang sedang jalan.
        val next = tasks.mapNotNull { t ->
            val snooze = t.snoozeUntilMillis.takeIf { it > now && !t.isDone && !t.wontDo }
            val trigger = listOfNotNull(triggerMillis(t, now), snooze, validRings[t.id])
                .minOrNull()
            trigger?.let { t to it }
        }.minByOrNull { it.second }
        val nextAlarm = next?.second ?: 0L
        val nextTaskId = next?.first?.id

        context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .edit().putLong("next_alarm", nextAlarm)
            .apply {
                if (nextTaskId != null) putString(PREF_NEXT_TASK_ID, nextTaskId)
                else remove(PREF_NEXT_TASK_ID)
            }.apply()

        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, 1001, receiverIntent(context, nextTaskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (nextAlarm > System.currentTimeMillis()) {
            val showPi = PendingIntent.getActivity(
                context, 1002, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(nextAlarm, showPi), pi)
        } else {
            am.cancel(pi)
        }
    }

    /** Hapus label tunda task ini (selesai / dijadwal ulang / dihapus). */
    fun clearSnooze(context: Context, taskId: String) {
        val repo = TaskRepository(context)
        val fresh = repo.getTasks().firstOrNull { it.id == taskId } ?: return
        if (fresh.snoozeUntilMillis != 0L)
            repo.upsertTask(fresh.copy(snoozeUntilMillis = 0L))
    }

    /** Dipanggil setelah simpan/update task: tunda lama gugur, hitung ulang. */
    fun schedule(context: Context, task: TaskItem) {
        clearSnooze(context, task.id)
        rescheduleNearest(context, include = task.copy(snoozeUntilMillis = 0L))
    }

    /** Dipanggil saat hapus/selesai/wont-do: tunda gugur, hitung ulang tanpa task ini. */
    fun cancel(context: Context, task: TaskItem) {
        clearSnooze(context, task.id)
        rescheduleNearest(context, excludeId = task.id)
    }

    /**
     * Snooze: next_alarm digeser N menit dari sekarang, pola sama.
     * snoozeUntilMillis disimpan ke task (ambil versi segar dari repo
     * biar tidak menimpa edit lain) supaya daftar bisa menampilkan
     * label amber "tunda hingga HH:mm" seperti TickTick.
     */
    fun snooze(context: Context, task: TaskItem, minutes: Int) {
        val nextAlarm = System.currentTimeMillis() + minutes * 60_000L
        val repo = TaskRepository(context)
        val fresh = repo.getTasks().firstOrNull { it.id == task.id } ?: task
        repo.upsertTask(fresh.copy(snoozeUntilMillis = nextAlarm))
        // Tunda menggantikan bunyi yang sedang jalan, termasuk bunyi
        // kedua tepat waktu kalau yang ditunda itu bunyi keduanya.
        // (Kalau yang ditunda pengingat sebelum, OKE sesudah tunda
        // tetap mencatat bunyi kedua seperti biasa.)
        clearSecondRing(context, task.id)
        // Hitung ulang yang terdekat (tunda ini, bunyi kedua task
        // lain, atau pengingat lain) dengan pola asli 1001/1002,
        // biar tunda tidak menimpa alarm yang lebih dulu.
        rescheduleNearest(context)
    }

    /** Test alarm pola asli, ditandai TEST biar layarnya tidak menebak task. */
    fun scheduleTest(context: Context, delayMs: Long = 5_000L) {
        val nextAlarm = System.currentTimeMillis() + delayMs
        context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .edit().putLong("next_alarm", nextAlarm)
            .putString(PREF_NEXT_TASK_ID, TEST_TASK_ID).apply()
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, 1001, receiverIntent(context, TEST_TASK_ID),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showPi = PendingIntent.getActivity(
            context, 1002, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.setAlarmClock(AlarmManager.AlarmClockInfo(nextAlarm, showPi), pi)
    }

    /** Jadwalkan ulang alarm terdekat (app dibuka). */
    fun rescheduleAll(context: Context) = rescheduleNearest(context)
}
