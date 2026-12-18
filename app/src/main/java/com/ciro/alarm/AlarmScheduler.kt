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

    /** Trigger pengingat task, atau null kalau tidak perlu / sudah lewat. */
    fun triggerMillis(task: TaskItem, now: Long = System.currentTimeMillis()): Long? {
        if (task.isDone || task.wontDo) return null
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
        val tasks = TaskRepository(context).getTasks()
            .filter { it.id != excludeId }
            .toMutableList()
        if (include != null && include.id != excludeId) {
            tasks.removeAll { it.id == include.id }
            tasks.add(include)
        }
        val nextAlarm = tasks.mapNotNull { triggerMillis(it) }.minOrNull() ?: 0L

        context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .edit().putLong("next_alarm", nextAlarm).apply()

        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, 1001, Intent(context, AlarmReceiver::class.java),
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

    /** Dipanggil setelah simpan/update task: hitung ulang yang terdekat. */
    fun schedule(context: Context, task: TaskItem) =
        rescheduleNearest(context, include = task)

    /** Dipanggil saat hapus/selesai/wont-do: hitung ulang tanpa task ini. */
    fun cancel(context: Context, task: TaskItem) =
        rescheduleNearest(context, excludeId = task.id)

    /** Snooze: next_alarm digeser N menit dari sekarang, pola sama. */
    fun snooze(context: Context, task: TaskItem, minutes: Int) {
        val nextAlarm = System.currentTimeMillis() + minutes * 60_000L
        context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .edit().putLong("next_alarm", nextAlarm).apply()
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, 1001, Intent(context, AlarmReceiver::class.java),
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
